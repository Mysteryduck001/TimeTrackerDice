#include "motion.h"

#include <zephyr/drivers/gpio.h>
#include <zephyr/drivers/i2c.h>
#include <zephyr/sys/atomic.h>

/* LSM6DS3TR-C user-bank registers and fields. */
#define WAKE_UP_SRC 0x1B
#define WAKE_UP_SRC_WU_IA BIT(3)
#define CTRL3_C 0x12
#define CTRL3_C_H_LACTIVE BIT(5)
#define CTRL3_C_PP_OD BIT(4)
#define TAP_CFG 0x58
#define TAP_CFG_INTERRUPTS_ENABLE BIT(7)
#define TAP_CFG_SLOPE_FDS BIT(4)
#define TAP_CFG_LIR BIT(0)
#define WAKE_UP_THS 0x5B
#define WAKE_UP_THS_MASK 0x3F
#define WAKE_UP_DUR 0x5C
#define WAKE_UP_DUR_MASK (BIT(6) | BIT(5))
#define MD1_CFG 0x5E
#define MD1_CFG_INT1_WU BIT(5)

/* With the driver's default +/-2 g range, 2 LSB is approximately 62.5 mg. */
#define MOTION_THRESHOLD 2

static const struct gpio_dt_spec int1 =
	GPIO_DT_SPEC_GET(DT_NODELABEL(lsm6ds3tr_c), irq_gpios);
static const struct i2c_dt_spec bus = I2C_DT_SPEC_GET(DT_NODELABEL(lsm6ds3tr_c));
static struct gpio_callback int1_callback;
static atomic_t pending;
static struct k_sem *main_wake;

static void motion_interrupt(const struct device *port, struct gpio_callback *cb,
			     gpio_port_pins_t pins)
{
	atomic_set(&pending, 1);
	k_sem_give(main_wake);
}

int motion_start(struct k_sem *wake)
{
	int err;
	uint8_t source;

	main_wake = wake;
	if (!gpio_is_ready_dt(&int1) || !i2c_is_ready_dt(&bus)) {
		return -ENODEV;
	}

	err = gpio_pin_configure_dt(&int1, GPIO_INPUT);
	if (err) {
		return err;
	}

	gpio_init_callback(&int1_callback, motion_interrupt, BIT(int1.pin));
	err = gpio_add_callback(int1.port, &int1_callback);
	if (err) {
		return err;
	}

	/* Configure a latched, active-high wake-up interrupt on INT1. */
	err = i2c_reg_update_byte_dt(&bus, CTRL3_C,
				     CTRL3_C_H_LACTIVE | CTRL3_C_PP_OD, 0);
	if (!err) {
		err = i2c_reg_update_byte_dt(&bus, WAKE_UP_THS, WAKE_UP_THS_MASK,
					     MOTION_THRESHOLD);
	}
	if (!err) {
		err = i2c_reg_update_byte_dt(&bus, WAKE_UP_DUR, WAKE_UP_DUR_MASK, 0);
	}
	if (!err) {
		err = i2c_reg_update_byte_dt(&bus, TAP_CFG,
					     TAP_CFG_INTERRUPTS_ENABLE | TAP_CFG_SLOPE_FDS |
					     TAP_CFG_LIR,
					     TAP_CFG_INTERRUPTS_ENABLE | TAP_CFG_SLOPE_FDS |
					     TAP_CFG_LIR);
	}
	if (!err) {
		err = i2c_reg_update_byte_dt(&bus, MD1_CFG, MD1_CFG_INT1_WU, MD1_CFG_INT1_WU);
	}
	if (!err) {
		err = i2c_reg_read_byte_dt(&bus, WAKE_UP_SRC, &source);
	}
	if (!err) {
		err = gpio_pin_interrupt_configure_dt(&int1, GPIO_INT_EDGE_TO_ACTIVE);
	}
	if (!err) {
		int active = gpio_pin_get_dt(&int1);

		if (active < 0) {
			err = active;
		} else if (active) {
			atomic_set(&pending, 1);
			k_sem_give(main_wake);
		}
	}

	if (err) {
		gpio_pin_interrupt_configure_dt(&int1, GPIO_INT_DISABLE);
		gpio_remove_callback(int1.port, &int1_callback);
	}
	return err;
}

int motion_poll(bool *moved)
{
	uint8_t source;
	int err;

	*moved = false;
	if (!atomic_clear(&pending)) {
		return 0;
	}

	/* Reading WAKE_UP_SRC releases the latched interrupt. */
	err = i2c_reg_read_byte_dt(&bus, WAKE_UP_SRC, &source);
	if (!err) {
		*moved = (source & WAKE_UP_SRC_WU_IA) != 0;
	}
	return err;
}
