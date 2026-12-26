#include "ble_term.h"

#include <string.h>

#include <bluetooth/services/nus.h>
#include <zephyr/bluetooth/bluetooth.h>
#include <zephyr/bluetooth/conn.h>
#include <zephyr/bluetooth/gatt.h>
#include <zephyr/settings/settings.h>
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

static bool is_encrypted(struct bt_conn *conn)
{
	return bt_conn_get_security(conn) >= BT_SECURITY_L2;
}

static void greet(void)
{
	queue_key('?');
	queue_key('p');
}

static void count_bond(const struct bt_bond_info *info, void *user_data)
{
	int *bonds = user_data;

	(*bonds)++;
}

static void allow_bonded(const struct bt_bond_info *info, void *user_data)
{
	int *allowed = user_data;
	int err = bt_le_filter_accept_list_add(&info->addr);

	if (err) {
		printk("Adding the paired phone failed: %d\n", err);
	} else {
		(*allowed)++;
	}
}

static void advertise(struct k_work *work)
{
	struct bt_le_adv_param param = *BT_LE_ADV_CONN_FAST_2;
	int allowed = 0;
	int err;

	/* The list of allowed phones can only change while not advertising. */
	bt_le_adv_stop();
	bt_le_filter_accept_list_clear();
	bt_foreach_bond(BT_ID_DEFAULT, allow_bonded, &allowed);
	if (allowed > 0) {
		/* Others can still see the die, but not connect to it. */
		param.options |= BT_LE_ADV_OPT_FILTER_CONN;
	}

	err = bt_le_adv_start(&param, ad, ARRAY_SIZE(ad), sd, ARRAY_SIZE(sd));
	/* -ENOMEM: still connected, recycled() tries again. */
	if (err && err != -ENOMEM) {
		printk("Bluetooth advertising failed: %d\n", err);
	}
}

static K_WORK_DEFINE(advertise_work, advertise);

/* Advertising stops on connect; restart it once the connection is freed. */
static void recycled(void)
{
	k_work_submit(&advertise_work);
}

static void connected(struct bt_conn *conn, uint8_t conn_err)
{
	if (conn_err) {
		return;
	}

	/* Makes the phone encrypt the connection, pairing first if it is new. */
	int err = bt_conn_set_security(conn, BT_SECURITY_L2);

	if (err) {
		printk("Requesting encryption failed: %d\n", err);
	}
}

static void security_changed(struct bt_conn *conn, bt_security_t level,
			     enum bt_security_err err)
{
	if (err) {
		printk("Bluetooth security failed: %d\n", err);
	} else if (bt_gatt_is_subscribed(conn, bt_gatt_find_by_uuid(NULL, 0, BT_UUID_NUS_TX),
					 BT_GATT_CCC_NOTIFY)) {
		/* A terminal that subscribed before the connection was encrypted. */
		greet();
	}
}

BT_CONN_CB_DEFINE(conn_callbacks) = {
	.connected = connected,
	.security_changed = security_changed,
	.recycled = recycled,
};

/* The first phone owns the die until it is forgotten. */
static enum bt_security_err pairing_accept(struct bt_conn *conn,
					   const struct bt_conn_pairing_feat *const feat)
{
	int bonds = 0;

	bt_foreach_bond(BT_ID_DEFAULT, count_bond, &bonds);

	return bonds > 0 ? BT_SECURITY_ERR_PAIR_NOT_ALLOWED : BT_SECURITY_ERR_SUCCESS;
}

/* No passkey callbacks: the die has no screen, so the phone only asks to pair. */
static struct bt_conn_auth_cb auth_callbacks = {
	.pairing_accept = pairing_accept,
};

static void received(struct bt_conn *conn, const uint8_t *const data, uint16_t len)
{
	/* The terminal service itself is open to anyone, so check here. */
	if (!is_encrypted(conn)) {
		return;
	}

	/*
	 * One command per message. Phone apps add a line ending to each one, so
	 * only a message that starts with it counts as Enter.
	 */
	queue_key(len == 0 || data[0] == '\n' ? '\r' : data[0]);
}

static void send_enabled(enum bt_nus_send_status status)
{
	if (status == BT_NUS_SEND_STATUS_ENABLED) {
		greet();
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

	err = bt_conn_auth_cb_register(&auth_callbacks);
	if (err == 0) {
		err = bt_enable(NULL);
	}
	if (err == 0) {
		/* Loads the bond and the die's Bluetooth address. */
		err = settings_load();
	}
	if (err == 0) {
		err = bt_nus_init(&callbacks);
	}
	if (err == 0) {
		k_work_submit(&advertise_work);
	}

	return err;
}

int ble_term_forget_phone(void)
{
	/* Also disconnects the phone. */
	int err = bt_unpair(BT_ID_DEFAULT, BT_ADDR_LE_ANY);

	k_work_submit(&advertise_work);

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
		if (!is_encrypted(conn) || bt_nus_send(conn, text, len) != 0) {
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
