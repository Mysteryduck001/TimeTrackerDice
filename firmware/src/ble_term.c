#include "ble_term.h"

#include <string.h>

#include <bluetooth/services/nus.h>
#include <zephyr/bluetooth/bluetooth.h>
#include <zephyr/bluetooth/conn.h>
#include <zephyr/bluetooth/gatt.h>
#include <zephyr/settings/settings.h>
#include <zephyr/sys/atomic.h>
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
static struct k_sem *main_wake;
static atomic_t advertising;
static atomic_t refresh_advertising;
static atomic_t phone_connected;
static atomic_t phone_disconnected;
static atomic_t advertising_enabled = ATOMIC_INIT(1);

static void slow_advertising(struct k_work *work);
static K_WORK_DELAYABLE_DEFINE(slow_advertising_work, slow_advertising);

static void queue_key(char key)
{
	(void)k_msgq_put(key_queue, &key, K_NO_WAIT);
	k_sem_give(main_wake);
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

static void start_advertising(bool slow)
{
	struct bt_le_adv_param param = *BT_LE_ADV_CONN_FAST_2;
	int allowed = 0;
	int err;

	if (!atomic_get(&advertising_enabled) || !atomic_cas(&advertising, 0, 1)) {
		return;
	}

	if (slow) {
		param.interval_min = BT_GAP_MS_TO_ADV_INTERVAL(1000);
		param.interval_max = BT_GAP_MS_TO_ADV_INTERVAL(1000);
	}

	/* The list of allowed phones can only change while not advertising. */
	err = bt_le_adv_stop();
	if (!err) {
		err = bt_le_filter_accept_list_clear();
	}
	if (err) {
		atomic_clear(&advertising);
		printk("Preparing Bluetooth advertising failed: %d\n", err);
		return;
	}

	bt_foreach_bond(BT_ID_DEFAULT, allow_bonded, &allowed);
	if (allowed > 0) {
		/* Others can still see the die, but not connect to it. */
		param.options |= BT_LE_ADV_OPT_FILTER_CONN;
	}

	err = bt_le_adv_start(&param, ad, ARRAY_SIZE(ad), sd, ARRAY_SIZE(sd));
	if (err) {
		atomic_clear(&advertising);
		/* -ENOMEM: still connected, recycled() tries again. */
		if (err != -ENOMEM) {
			printk("Bluetooth advertising failed: %d\n", err);
		}
	} else if (!slow) {
		k_work_reschedule(&slow_advertising_work, K_SECONDS(30));
	}
}

static void advertise(struct k_work *work)
{
	if (!atomic_get(&advertising_enabled)) {
		int err;

		k_work_cancel_delayable(&slow_advertising_work);
		err = bt_le_adv_stop();
		if (err) {
			printk("Stopping Bluetooth advertising failed: %d\n", err);
			k_work_reschedule(&slow_advertising_work, K_SECONDS(1));
		} else {
			atomic_clear(&advertising);
		}
		return;
	}

	if (atomic_clear(&refresh_advertising)) {
		k_work_cancel_delayable(&slow_advertising_work);
		atomic_clear(&advertising);
	}
	start_advertising(false);
}

static K_WORK_DEFINE(advertise_work, advertise);

static void slow_advertising(struct k_work *work)
{
	if (!atomic_get(&advertising_enabled)) {
		k_work_submit(&advertise_work);
		return;
	}
	if (atomic_cas(&advertising, 1, 0)) {
		start_advertising(true);
	}
}

/* Advertising stops on connect; restart it once the connection is freed. */
static void recycled(void)
{
	k_work_submit(&advertise_work);
}

static void connected(struct bt_conn *conn, uint8_t conn_err)
{
	atomic_clear(&advertising);
	k_work_cancel_delayable(&slow_advertising_work);

	if (conn_err) {
		return;
	}

	atomic_set(&phone_connected, 1);
	k_sem_give(main_wake);

	/* Makes the phone encrypt the connection, pairing first if it is new. */
	int err = bt_conn_set_security(conn, BT_SECURITY_L2);

	if (err) {
		printk("Requesting encryption failed: %d\n", err);
	}
}

static void disconnected(struct bt_conn *conn, uint8_t reason)
{
	atomic_clear(&phone_connected);
	atomic_set(&phone_disconnected, 1);
	k_sem_give(main_wake);
}

static void le_param_updated(struct bt_conn *conn, uint16_t interval, uint16_t latency,
			     uint16_t timeout)
{
	printk("Bluetooth parameters: interval %u x 1.25 ms, latency %u, timeout %u x 10 ms\n",
	       interval, latency, timeout);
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
	.disconnected = disconnected,
	.le_param_updated = le_param_updated,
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

int ble_term_start(struct k_msgq *keys, struct k_sem *wake)
{
	int err;

	key_queue = keys;
	main_wake = wake;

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

bool ble_term_connected(void)
{
	return atomic_get(&phone_connected) != 0;
}

bool ble_term_take_disconnected(void)
{
	return atomic_clear(&phone_disconnected) != 0;
}

bool ble_term_has_bond(void)
{
	int bonds = 0;

	bt_foreach_bond(BT_ID_DEFAULT, count_bond, &bonds);
	return bonds > 0;
}

void ble_term_set_advertising(bool enabled)
{
	if (atomic_set(&advertising_enabled, enabled) != enabled) {
		k_work_submit(&advertise_work);
	}
}

void ble_term_restart_advertising(void)
{
	if (atomic_get(&advertising_enabled)) {
		atomic_set(&refresh_advertising, 1);
		k_work_submit(&advertise_work);
	}
}

static void disconnect_one(struct bt_conn *conn, void *user_data)
{
	int *result = user_data;
	struct bt_conn_info info;
	int err = bt_conn_get_info(conn, &info);

	if (err) {
		*result = err;
	} else if (info.state == BT_CONN_STATE_CONNECTED) {
		*result = bt_conn_disconnect(conn, BT_HCI_ERR_REMOTE_USER_TERM_CONN);
	}
}

int ble_term_disconnect(void)
{
	int err = -ENOTCONN;

	bt_conn_foreach(BT_CONN_TYPE_LE, disconnect_one, &err);
	return err;
}

int ble_term_forget_phone(void)
{
	/* Also disconnects the phone. */
	int err = bt_unpair(BT_ID_DEFAULT, BT_ADDR_LE_ANY);

	atomic_set(&refresh_advertising, 1);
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
