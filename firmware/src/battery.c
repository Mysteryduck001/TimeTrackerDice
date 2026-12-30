#include "battery.h"

#include <zephyr/drivers/gpio.h>
#include <zephyr/drivers/sensor.h>
#include <zephyr/drivers/sensor/battery.h>

static const struct device *const divider = DEVICE_DT_GET(DT_NODELABEL(vbatt));
static const struct gpio_dt_spec charge_status =
	GPIO_DT_SPEC_GET(DT_PATH(zephyr_user), charge_status_gpios);

int battery_read_mv(void)
{
	struct sensor_value volts;
	int err;

	if (!device_is_ready(divider)) {
		return -ENODEV;
	}

	err = sensor_sample_fetch(divider);
	if (err == 0) {
		err = sensor_channel_get(divider, SENSOR_CHAN_VOLTAGE, &volts);
	}

	return err ? err : (int)sensor_value_to_milli(&volts);
}

int battery_charging(void)
{
	int status;
	int err;

	if (!gpio_is_ready_dt(&charge_status)) {
		return -ENODEV;
	}
	err = gpio_pin_configure_dt(&charge_status, GPIO_INPUT);
	if (err) {
		return err;
	}
	status = gpio_pin_get_dt(&charge_status);
	err = gpio_pin_configure_dt(&charge_status, GPIO_DISCONNECTED);
	return status < 0 ? status : (err ? err : status);
}

int battery_percent(int mv)
{
	/* Zephyr's default LiPo curve: microvolts at 0%, 10%, ... 100%. */
	static const int32_t curve[BATTERY_OCV_TABLE_LEN] = {
		2502000, 3146000, 3372000, 3449000, 3532000, 3602000,
		3680000, 3764000, 3842000, 3936000, 4032000,
	};

	/* The lookup returns thousandths of a percent. */
	return battery_soc_lookup(curve, mv * 1000) / 1000;
}
