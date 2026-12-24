/* Phase 2: detect which face is up, with calibration over USB serial. */
#include <string.h>

#include <zephyr/drivers/gpio.h>
#include <zephyr/drivers/sensor.h>
#include <zephyr/drivers/uart.h>
#include <zephyr/kernel.h>
#include <zephyr/settings/settings.h>
#include <zephyr/sys/printk.h>

#include "bootloader.h"
#include "face.h"

#define SAMPLE_MS 100
/* How long the die must rest before its face counts. */
#define REPORT_SAMPLES (2000 / SAMPLE_MS)
#define CAPTURE_SAMPLES (1000 / SAMPLE_MS)
#define FACES_KEY "dice/faces"

static const struct gpio_dt_spec led = GPIO_DT_SPEC_GET(DT_ALIAS(led0), gpios);
static const struct device *const imu = DEVICE_DT_GET_ONE(st_lsm6dsl);
static const struct device *const console = DEVICE_DT_GET(DT_CHOSEN(zephyr_console));

static struct vec3 faces[FACE_COUNT];
static bool calibrated;
static struct vec3 new_faces[FACE_COUNT];
static int calibrating_face; /* 0 when not calibrating */
static int reported_face;
static struct still still;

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
	printk("Put face %d up and press Enter (q cancels)\n", calibrating_face);
}

static void capture_face(void)
{
	if (still.count < CAPTURE_SAMPLES) {
		printk("The die is not still yet, press Enter again\n");
		return;
	}

	struct vec3 up = still_direction(&still);
	int conflict = face_check(new_faces, calibrating_face, up);

	if (conflict > 0) {
		printk("That is the same side as face %d\n", conflict);
	} else if (conflict < 0) {
		printk("Face %d must be opposite face %d\n", calibrating_face, -conflict);
	} else {
		new_faces[calibrating_face - 1] = up;
		printk("Face %d stored\n", calibrating_face);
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
		printk("Calibration saved\n");
	} else {
		printk("Calibration works until restart, saving failed: %d\n", err);
	}
}

static void print_status(const int mg[3])
{
	int face = 0;

	if (calibrated && still.count > 0) {
		face = face_classify(faces, still_direction(&still));
	}

	printk("x=%5d y=%5d z=%5d mg, %s, %s, face %d (0 = none)\n",
	       mg[0], mg[1], mg[2], still.count > 0 ? "still" : "moving",
	       calibrated ? "calibrated" : "not calibrated", face);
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

	switch (key) {
	case 'c':
		calibrating_face = 1;
		prompt_face();
		break;
	case '\r':
	case '\n':
		if (calibrating_face > 0) {
			capture_face();
		}
		break;
	case 'q':
		calibrating_face = 0;
		printk("Calibration cancelled\n");
		break;
	case 'p':
		print_status(mg);
		break;
	case 'u':
		printk("Restarting into the bootloader\n");
		k_sleep(K_MSEC(200));
		reboot_to_bootloader();
		break;
	default:
		printk("Keys: c = calibrate, p = print status, u = bootloader (to flash)\n");
		break;
	}
}

int main(void)
{
	/* The driver leaves the accelerometer off until a data rate is set. */
	const struct sensor_value odr = { .val1 = 26 };
	int mg[3] = { 0 };
	int setup_err;
	unsigned int ticks = 0;
	unsigned char key;

	if (!gpio_is_ready_dt(&led) ||
	    gpio_pin_configure_dt(&led, GPIO_OUTPUT_INACTIVE) < 0) {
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
	}

	while (1) {
		/* Also gives the IMU time to take its first sample. */
		k_sleep(K_MSEC(SAMPLE_MS));
		ticks++;
		if (ticks % 5 == 0) {
			gpio_pin_toggle_dt(&led);
		}

		int err = setup_err ? setup_err : read_accel_mg(mg);

		if (err == 0) {
			still_update(&still, mg, REPORT_SAMPLES);
		} else {
			still.count = 0;
			if (ticks % 10 == 0) {
				printk("IMU error %d\n", err);
			}
		}

		while (uart_poll_in(console, &key) == 0) {
			handle_key(key, mg);
		}

		if (calibrating_face > 0) {
			continue;
		}

		if (!calibrated) {
			/* Repeated so it is visible when the terminal is opened late. */
			if (ticks % 50 == 0) {
				printk("Not calibrated, press c to start\n");
			}
		} else if (still.count == REPORT_SAMPLES) {
			int face = face_classify(faces, still_direction(&still));

			if (face != 0 && face != reported_face) {
				reported_face = face;
				printk("Face %d\n", face);
			}
		}
	}
}
