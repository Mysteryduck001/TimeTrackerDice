/*
 * Detect which face is up and report changes over Bluetooth, with a terminal
 * over USB serial and Bluetooth.
 */
#include <ctype.h>
#include <stdarg.h>
#include <string.h>

#include <zephyr/bluetooth/services/bas.h>
#include <zephyr/drivers/gpio.h>
#include <zephyr/drivers/sensor.h>
#include <zephyr/drivers/uart.h>
#include <zephyr/kernel.h>
#include <zephyr/settings/settings.h>
#include <zephyr/sys/printk.h>

#include "battery.h"
#include "ble_term.h"
#include "bootloader.h"
#include "dice_service.h"
#include "events.h"
#include "face.h"

#define SAMPLE_MS 100
/* How long the die must rest before its face counts. */
#define REPORT_SAMPLES (2000 / SAMPLE_MS)
#define CAPTURE_SAMPLES (1000 / SAMPLE_MS)
#define BATTERY_SAMPLES (60000 / SAMPLE_MS)
#define CONFIRM_SAMPLES (300 / SAMPLE_MS)
#define HEARTBEAT_SAMPLES (2000 / SAMPLE_MS)
/* Time the app gets to pick up a face change before the red LED warns. */
#define PICKUP_MS 5000
#define FACES_KEY "dice/faces"
/* Saved so that the app never sees a sequence number twice. */
#define SEQUENCE_KEY "dice/sequence"

static const struct gpio_dt_spec led = GPIO_DT_SPEC_GET(DT_ALIAS(led0), gpios);
static const struct gpio_dt_spec green = GPIO_DT_SPEC_GET(DT_ALIAS(led1), gpios);
static const struct device *const imu = DEVICE_DT_GET_ONE(st_lsm6dsl);
static const struct device *const console = DEVICE_DT_GET(DT_CHOSEN(zephyr_console));

static struct vec3 faces[FACE_COUNT];
static bool calibrated;
static struct vec3 new_faces[FACE_COUNT];
static int calibrating_face; /* 0 when not calibrating */
static int reported_face;
static struct still still;
static struct event_queue events;
K_MSGQ_DEFINE(ble_keys, sizeof(char), 8, 1);

/* Print to both the USB and the Bluetooth terminal. */
__printf_like(1, 2) static void say(const char *format, ...)
{
	char line[128];
	va_list args;

	va_start(args, format);
	vsnprintk(line, sizeof(line), format, args);
	va_end(args);

	printk("%s", line);
	ble_term_send(line);
}

static int read_accel_mg(int mg[3])
{
	struct sensor_value accel[3];
	int err = sensor_sample_fetch_chan(imu, SENSOR_CHAN_ACCEL_XYZ);

	if (err == 0) {
		err = sensor_channel_get(imu, SENSOR_CHAN_ACCEL_XYZ, accel);
	}
	if (err == 0) {
		for (int i = 0; i < 3; i++) {
			mg[i] = sensor_ms2_to_ug(&accel[i]) / 1000;
		}
	}

	return err;
}

static void prompt_face(void)
{
	say("Put face %d up, then send n or press Enter (q cancels)\n", calibrating_face);
}

static void capture_face(void)
{
	if (still.count < CAPTURE_SAMPLES) {
		say("The die is not still yet, try again\n");
		return;
	}

	struct vec3 up = still_direction(&still);
	int conflict = face_check(new_faces, calibrating_face, up);

	if (conflict > 0) {
		say("That is the same side as face %d\n", conflict);
	} else if (conflict < 0) {
		say("Face %d must be opposite face %d\n", calibrating_face, -conflict);
	} else {
		new_faces[calibrating_face - 1] = up;
		say("Face %d stored\n", calibrating_face);
		calibrating_face++;
	}

	if (calibrating_face <= FACE_COUNT) {
		prompt_face();
		return;
	}

	memcpy(faces, new_faces, sizeof(faces));
	calibrated = true;
	calibrating_face = 0;
	reported_face = 0;

	int err = settings_save_one(FACES_KEY, faces, sizeof(faces));

	if (err == 0) {
		say("Calibration saved\n");
	} else {
		say("Calibration works until restart, saving failed: %d\n", err);
	}
}

static void print_status(const int mg[3])
{
	int face = 0;

	if (calibrated && still.count > 0) {
		face = face_classify(faces, still_direction(&still));
	}

	say("x=%5d y=%5d z=%5d mg, %s, %s, face %d (0 = none)\n",
	    mg[0], mg[1], mg[2], still.count > 0 ? "still" : "moving",
	    calibrated ? "calibrated" : "not calibrated", face);

	int mv = battery_read_mv();

	if (mv >= 0) {
		say("battery %d%% (%d mV), %d events waiting\n", battery_percent(mv), mv,
		    events.count);
	} else {
		say("battery error %d, %d events waiting\n", mv, events.count);
	}
}

static void update_battery_level(void)
{
	int mv = battery_read_mv();

	if (mv >= 0) {
		bt_bas_set_battery_level(battery_percent(mv));
	}
}

static void report_face(int face)
{
	reported_face = face;
	events_add(&events, face, k_uptime_get());

	int err = settings_save_one(SEQUENCE_KEY, &events.last_sequence,
				    sizeof(events.last_sequence));

	say("Face %d\n", face);
	if (err) {
		say("Saving the sequence number failed: %d\n", err);
	}
}

static void handle_key(char key, const int mg[3])
{
	static char previous;
	/* Some terminals send CR LF for Enter. */
	bool second_half = key == '\n' && previous == '\r';

	previous = key;
	if (second_half) {
		return;
	}

	/* Phone keyboards like to capitalise. */
	switch (tolower((unsigned char)key)) {
	case 'c':
		calibrating_face = 1;
		prompt_face();
		break;
	case 'n':
	case '\r':
	case '\n':
		if (calibrating_face > 0) {
			capture_face();
		}
		break;
	case 'q':
		calibrating_face = 0;
		say("Calibration cancelled\n");
		break;
	case 'p':
		print_status(mg);
		break;
	case 'f': {
		say("Forgetting the paired phone\n");
		/* Gives a phone terminal time to receive that before it is disconnected. */
		k_sleep(K_MSEC(200));

		int err = ble_term_forget_phone();

		if (err) {
			say("Forgetting failed: %d\n", err);
		} else {
			say("Done, a phone can pair again\n");
		}
		break;
	}
	case 'u':
		/* Without USB the bootloader would only sit there and drain the battery. */
		if (!usb_is_plugged_in()) {
			say("Plug in the USB cable first\n");
			break;
		}
		say("Restarting into the bootloader\n");
		k_sleep(K_MSEC(200));
		reboot_to_bootloader();
		break;
	default:
		say("Keys: c = calibrate, n = next, p = status, f = forget phone, u = bootloader\n");
		break;
	}
}

int main(void)
{
	/* The driver leaves the accelerometer off until a data rate is set. */
	const struct sensor_value odr = { .val1 = 26 };
	int mg[3] = { 0 };
	int setup_err;
	int ble_err;
	unsigned int ticks = 0;
	unsigned int confirm_ticks = 0;
	unsigned char key;

	if (!gpio_is_ready_dt(&led) ||
	    gpio_pin_configure_dt(&led, GPIO_OUTPUT_INACTIVE) < 0 ||
	    gpio_pin_configure_dt(&green, GPIO_OUTPUT_INACTIVE) < 0) {
		return 0;
	}

	/* The IMU was only just powered; let it start before the driver uses it. */
	k_sleep(K_MSEC(35));
	setup_err = device_init(imu);
	if (setup_err == 0) {
		setup_err = sensor_attr_set(imu, SENSOR_CHAN_ACCEL_XYZ,
					    SENSOR_ATTR_SAMPLING_FREQUENCY, &odr);
	}

	if (settings_subsys_init() == 0) {
		calibrated = settings_load_one(FACES_KEY, faces, sizeof(faces)) ==
			     sizeof(faces);
		/* Leaves the number at 0 when nothing was saved yet. */
		settings_load_one(SEQUENCE_KEY, &events.last_sequence,
				  sizeof(events.last_sequence));
	}

	ble_err = ble_term_start(&ble_keys);
	update_battery_level();

	while (1) {
		/* Also gives the IMU time to take its first sample. */
		k_sleep(K_MSEC(SAMPLE_MS));
		ticks++;
		/* Red heartbeat (two short beats) while the app has not picked up a change. */
		const struct event *oldest = events_next(&events, 0);
		bool waiting = oldest != NULL && k_uptime_get() - oldest->time_ms >= PICKUP_MS;
		unsigned int beat = ticks % HEARTBEAT_SAMPLES;

		gpio_pin_set_dt(&led, waiting && (beat == 0 || beat == 2));
		/* Green confirms a newly registered face. */
		gpio_pin_set_dt(&green, confirm_ticks > 0);
		if (confirm_ticks > 0) {
			confirm_ticks--;
		}

		if (ticks % BATTERY_SAMPLES == 0) {
			update_battery_level();
		}

		if (ble_err && ticks % 50 == 0) {
			printk("Bluetooth error %d\n", ble_err);
		}

		int err = setup_err ? setup_err : read_accel_mg(mg);

		if (err == 0) {
			still_update(&still, mg, REPORT_SAMPLES);
		} else {
			still.count = 0;
			if (ticks % 10 == 0) {
				say("IMU error %d\n", err);
			}
		}

		while (uart_poll_in(console, &key) == 0) {
			handle_key(key, mg);
		}
		while (k_msgq_get(&ble_keys, &key, K_NO_WAIT) == 0) {
			handle_key(key, mg);
		}

		dice_service_poll(&events, k_uptime_get());

		if (calibrating_face > 0) {
			continue;
		}

		if (!calibrated) {
			/* Repeated so it is visible when the terminal is opened late. */
			if (ticks % 50 == 0) {
				say("Not calibrated, send c to start\n");
			}
		} else if (still.count == REPORT_SAMPLES) {
			int face = face_classify(faces, still_direction(&still));

			if (face != 0 && face != reported_face) {
				report_face(face);
				confirm_ticks = CONFIRM_SAMPLES;
			}
		}
	}
}
