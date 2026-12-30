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
#include <zephyr/sys/atomic.h>
#include <zephyr/sys/printk.h>
#include <zephyr/usb/usbd.h>
#include <zephyr/usb/usbd_msg.h>

#include "battery.h"
#include "ble_term.h"
#include "bootloader.h"
#include "dice_service.h"
#include "events.h"
#include "face.h"
#include "motion.h"
#include "power_policy.h"

#define SAMPLE_MS 100
/* How long the die must rest before its face counts. */
#define REPORT_SAMPLES (2000 / SAMPLE_MS)
#define CAPTURE_SAMPLES (1000 / SAMPLE_MS)
#define BATTERY_MS 60000
#define CONFIRM_MS 300
#define HEARTBEAT_MS 2000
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
static int motion_error;
static unsigned int motion_count;
static bool sampling = true;
static atomic_t usb_overflow;
K_MSGQ_DEFINE(ble_keys, sizeof(char), 8, 1);
K_MSGQ_DEFINE(usb_keys, sizeof(char), 32, 1);
K_SEM_DEFINE(main_wake, 0, 1);

static void usb_received(const struct device *dev, void *user_data)
{
	unsigned char key;

	if (!uart_irq_update(dev) || !uart_irq_rx_ready(dev)) {
		return;
	}

	while (uart_fifo_read(dev, &key, 1) == 1) {
		if (k_msgq_put(&usb_keys, &key, K_NO_WAIT) != 0) {
			atomic_set(&usb_overflow, 1);
		}
	}
	k_sem_give(&main_wake);
}

static void usb_state_changed(struct usbd_context *ctx, const struct usbd_msg *msg)
{
	if (msg->type == USBD_MSG_VBUS_READY || msg->type == USBD_MSG_VBUS_REMOVED) {
		k_sem_give(&main_wake);
	}
}

static int watch_usb_power(void)
{
	/* The board's CDC ACM console supplies the USB device context. */
	STRUCT_SECTION_FOREACH(usbd_context, ctx) {
		if (ctx->dev == DEVICE_DT_GET(DT_NODELABEL(zephyr_udc0))) {
			return usbd_msg_register_cb(ctx, usb_state_changed);
		}
	}
	return -ENODEV;
}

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

	if (motion_error) {
		say("Motion interrupt error %d\n", motion_error);
	} else {
		say("Motion interrupts: %u\n", motion_count);
	}
	say("Accelerometer sampling: %s\n", sampling ? "active" : "idle");

	int mv = battery_read_mv();

	if (mv >= 0) {
		say("battery %d%% (%d mV), %d events waiting\n", battery_percent(mv), mv,
		    events.count);
	} else {
		say("battery error %d, %d events waiting\n", mv, events.count);
	}

	if (!usb_is_plugged_in()) {
		say("Charging: USB not connected\n");
	} else {
		int charging = battery_charging();

		if (charging < 0) {
			say("Charging status error %d\n", charging);
		} else {
			say("Charging: %s\n", charging ? "yes" : "no (or full)");
		}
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
	int uart_err;
	int usb_watch_err;
	int64_t next_sample;
	int64_t next_battery;
	int64_t next_reminder;
	int64_t next_ble_error;
	int64_t next_imu_error = 0;
	int64_t confirm_until = 0;
	int64_t next_disconnect = 0;
	int last_notify_error = 0;
	int last_disconnect_error = 0;
	struct power_policy power;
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
	motion_error = setup_err ? setup_err : motion_start(&main_wake);
	if (motion_error) {
		printk("Motion interrupt setup failed: %d\n", motion_error);
	}

	uart_err = device_is_ready(console)
		? uart_irq_callback_user_data_set(console, usb_received, NULL) : -ENODEV;
	if (uart_err) {
		printk("USB terminal interrupt setup failed: %d\n", uart_err);
	} else {
		uart_irq_rx_enable(console);
	}
	usb_watch_err = watch_usb_power();
	if (usb_watch_err) {
		printk("USB power notification setup failed: %d\n", usb_watch_err);
	}

	if (settings_subsys_init() == 0) {
		calibrated = settings_load_one(FACES_KEY, faces, sizeof(faces)) ==
			     sizeof(faces);
		/* Leaves the number at 0 when nothing was saved yet. */
		settings_load_one(SEQUENCE_KEY, &events.last_sequence,
				  sizeof(events.last_sequence));
	}

	dice_service_set_wake(&main_wake);
	ble_err = ble_term_start(&ble_keys, &main_wake);
	update_battery_level();

	next_sample = k_uptime_get() + SAMPLE_MS;
	next_battery = k_uptime_get() + BATTERY_MS;
	next_reminder = k_uptime_get() + 5000;
	next_ble_error = k_uptime_get() + 5000;
	power_policy_init(&power, k_uptime_get());

	while (1) {
		int64_t now = k_uptime_get();
		bool moved = false;
		bool motion_started = false;

		if (!motion_error) {
			motion_error = motion_poll(&moved);
			if (motion_error) {
				say("Motion interrupt failed: %d\n", motion_error);
				sampling = true;
				next_sample = now;
			} else if (moved) {
				motion_count++;
				still.count = 0;
				if (!sampling) {
					motion_started = true;
					sampling = true;
					next_sample = now;
				}
			}
		}

		if (now >= next_battery) {
			update_battery_level();
			next_battery = now + BATTERY_MS;
		}
		if (ble_err && now >= next_ble_error) {
			printk("Bluetooth error %d\n", ble_err);
			next_ble_error = now + 5000;
		}

		if (sampling && now >= next_sample) {
			int err = setup_err ? setup_err : read_accel_mg(mg);

			if (err == 0) {
				still_update(&still, mg, REPORT_SAMPLES);
			} else {
				still.count = 0;
				if (now >= next_imu_error) {
					say("IMU error %d\n", err);
					next_imu_error = now + 1000;
				}
			}
			next_sample = now + SAMPLE_MS;

			if (calibrating_face == 0 && still.count == REPORT_SAMPLES) {
				if (calibrated) {
					int face = face_classify(faces, still_direction(&still));

					if (face != 0 && face != reported_face) {
						report_face(face);
						confirm_until = k_uptime_get() + CONFIRM_MS;
					}
				}
				if (!motion_error) {
					sampling = false;
				}
			}
		}

		if (uart_err) {
			while (uart_poll_in(console, &key) == 0) {
				handle_key(key, mg);
			}
		}
		while (k_msgq_get(&usb_keys, &key, K_NO_WAIT) == 0) {
			handle_key(key, mg);
		}
		while (k_msgq_get(&ble_keys, &key, K_NO_WAIT) == 0) {
			handle_key(key, mg);
		}
		if (atomic_clear(&usb_overflow)) {
			say("USB terminal input overflow\n");
		}

		now = k_uptime_get();
		if (calibrating_face > 0 && !sampling) {
			sampling = true;
			next_sample = now + SAMPLE_MS;
		}
		if (!calibrated && calibrating_face == 0 && now >= next_reminder) {
			say("Not calibrated, send c to start\n");
			next_reminder = now + 5000;
		}

		int64_t next_retry;
		int notify_err = dice_service_poll(&events, now, &next_retry);
		int64_t next = MIN(next_battery, next_retry);
		const struct event *oldest = events_next(&events, 0);
		struct power_inputs power_in = {
			.now = now,
			.moved = moved,
			.disconnected = ble_term_take_disconnected(),
			.connected = ble_term_connected(),
			.usb = usb_is_plugged_in(),
			.calibrated = calibrated,
			.calibrating = calibrating_face > 0,
			.bonded = !ble_err && ble_term_has_bond(),
			.can_wake = !motion_error,
			.face12_still = !sampling && still.count == REPORT_SAMPLES &&
					reported_face == FACE_COUNT,
			.events_waiting = oldest != NULL,
		};
		bool radio_was_active = power.radio == POWER_RADIO_ACTIVE;
		struct power_outputs power_out = power_policy_update(&power, &power_in);
		bool waiting = power_out.heartbeat && oldest &&
			       now - oldest->time_ms >= PICKUP_MS;
		int64_t beat = now % HEARTBEAT_MS;

		if (!ble_err) {
			ble_term_set_advertising(power_out.advertise);
			if (power_out.advertise && radio_was_active && motion_started &&
			    !power_in.connected) {
				ble_term_restart_advertising();
			}
			if (power_out.disconnect && now >= next_disconnect) {
				int err = ble_term_disconnect();

				if (err && err != -ENOTCONN && err != last_disconnect_error) {
					printk("Disconnecting on face 12 failed: %d\n", err);
				}
				last_disconnect_error = err;
				next_disconnect = now + 1000;
			}
		}
		if (notify_err != last_notify_error && notify_err && notify_err != -ENOTCONN) {
			printk("Face notification failed: %d\n", notify_err);
		}
		last_notify_error = notify_err;

		gpio_pin_set_dt(&led, waiting && (beat < 100 || (beat >= 200 && beat < 300)));
		gpio_pin_set_dt(&green, now < confirm_until);
		if (now < confirm_until) {
			next = MIN(next, confirm_until);
		}
		if (power_out.heartbeat && oldest) {
			if (!waiting) {
				next = MIN(next, oldest->time_ms + PICKUP_MS);
			} else if (beat < 100) {
				next = MIN(next, now + 100 - beat);
			} else if (beat < 200) {
				next = MIN(next, now + 200 - beat);
			} else if (beat < 300) {
				next = MIN(next, now + 300 - beat);
			} else {
				next = MIN(next, now + HEARTBEAT_MS - beat);
			}
		}
		if (sampling) {
			next = MIN(next, next_sample);
		}
		if (!calibrated && calibrating_face == 0) {
			next = MIN(next, next_reminder);
		}
		if (ble_err) {
			next = MIN(next, next_ble_error);
		}
		if (notify_err && ble_term_connected()) {
			next = MIN(next, now + 1000);
		}
		if (uart_err) {
			next = MIN(next, now + SAMPLE_MS);
		}
		if (usb_watch_err) {
			next = MIN(next, now + 1000);
		}
		if (!ble_err && power_out.disconnect) {
			next = MIN(next, next_disconnect);
		}
		next = MIN(next, power_out.deadline);

		now = k_uptime_get();
		k_sem_take(&main_wake, K_MSEC(MAX(0, next - now)));
	}
}
