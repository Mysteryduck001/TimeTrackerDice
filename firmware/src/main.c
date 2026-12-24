/* Phase 1: IMU bring-up. Print the acceleration over USB serial. */
#include <zephyr/drivers/gpio.h>
#include <zephyr/drivers/sensor.h>
#include <zephyr/kernel.h>
#include <zephyr/sys/printk.h>

static const struct gpio_dt_spec led = GPIO_DT_SPEC_GET(DT_ALIAS(led0), gpios);
static const struct device *const imu = DEVICE_DT_GET_ONE(st_lsm6dsl);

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

int main(void)
{
	/* The driver leaves the accelerometer off until a data rate is set. */
	const struct sensor_value odr = { .val1 = 26 };
	int mg[3];
	int setup_err;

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

	while (1) {
		gpio_pin_toggle_dt(&led);
		/* Also gives the IMU time to take its first sample. */
		k_sleep(K_MSEC(500));

		/* Errors repeat so they are visible when the terminal is opened late. */
		int err = setup_err ? setup_err : read_accel_mg(mg);

		if (err == 0) {
			printk("x=%5d y=%5d z=%5d mg\n", mg[0], mg[1], mg[2]);
		} else {
			printk("IMU error %d\n", err);
		}
	}
}
