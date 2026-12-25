#include "ble_term.h"

#include <string.h>

#include <bluetooth/services/nus.h>
#include <zephyr/bluetooth/bluetooth.h>
#include <zephyr/bluetooth/conn.h>
#include <zephyr/bluetooth/gatt.h>
#include <zephyr/sys/printk.h>

#include "dice_service.h"

static const struct bt_data ad[] = {
	BT_DATA_BYTES(BT_DATA_FLAGS, (BT_LE_AD_GENERAL | BT_LE_AD_NO_BREDR)),
	BT_DATA(BT_DATA_NAME_COMPLETE, CONFIG_BT_DEVICE_NAME,
		sizeof(CONFIG_BT_DEVICE_NAME) - 1),
};

/* Room for one 128-bit UUID: the app looks for this one. */
static const struct bt_data sd[] = {
	BT_DATA_BYTES(BT_DATA_UUID128_ALL, DICE_SERVICE_UUID_VAL),
};

static struct k_msgq *key_queue;

static void queue_key(char key)
{
	(void)k_msgq_put(key_queue, &key, K_NO_WAIT);
}

static void advertise(struct k_work *work)
{
	int err = bt_le_adv_start(BT_LE_ADV_CONN_FAST_2, ad, ARRAY_SIZE(ad),
				  sd, ARRAY_SIZE(sd));

	if (err) {
		printk("Bluetooth advertising failed: %d\n", err);
	}
}

static K_WORK_DEFINE(advertise_work, advertise);

/* Advertising stops on connect; restart it once the connection is freed. */
static void recycled(void)
{
	k_work_submit(&advertise_work);
}

BT_CONN_CB_DEFINE(conn_callbacks) = {
	.recycled = recycled,
};

static void received(struct bt_conn *conn, const uint8_t *const data, uint16_t len)
{
	/*
	 * One command per message. Phone apps add a line ending to each one, so
	 * only a message that starts with it counts as Enter.
	 */
	queue_key(len == 0 || data[0] == '\n' ? '\r' : data[0]);
}

static void send_enabled(enum bt_nus_send_status status)
{
	if (status == BT_NUS_SEND_STATUS_ENABLED) {
		queue_key('?');
		queue_key('p');
	}
}

static struct bt_nus_cb callbacks = {
	.received = received,
	.send_enabled = send_enabled,
};

int ble_term_start(struct k_msgq *keys)
{
	int err;

	key_queue = keys;

	err = bt_enable(NULL);
	if (err == 0) {
		err = bt_nus_init(&callbacks);
	}
	if (err == 0) {
		k_work_submit(&advertise_work);
	}

	return err;
}

static void send_to(struct bt_conn *conn, void *user_data)
{
	const char *text = user_data;
	size_t left = strlen(text);
	/* 3 bytes of each message are protocol overhead. */
	size_t max = bt_gatt_get_mtu(conn) - 3;

	while (left > 0) {
		size_t len = MIN(left, max);

		/* Fails when the terminal is not listening. */
		if (bt_nus_send(conn, text, len) != 0) {
			return;
		}
		text += len;
		left -= len;
	}
}

void ble_term_send(const char *text)
{
	bt_conn_foreach(BT_CONN_TYPE_LE, send_to, (void *)text);
}
