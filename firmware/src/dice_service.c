#include "dice_service.h"

#include <zephyr/bluetooth/gatt.h>
#include <zephyr/kernel.h>
#include <zephyr/sys/atomic.h>
#include <zephyr/sys/byteorder.h>

struct __packed event_message {
	uint32_t sequence;
	uint8_t face;
	uint32_t age_s;
};

#define RETRY_MS 2000

/* Bluetooth callbacks only leave notes; dice_service_poll() does the work. */
K_MSGQ_DEFINE(acks, sizeof(uint32_t), 8, 4);
static atomic_t resend;
static struct k_sem *main_wake;

static ssize_t subscribe(struct bt_conn *conn, const struct bt_gatt_attr *attr,
			 uint16_t value)
{
	if (value == BT_GATT_CCC_NOTIFY) {
		atomic_set(&resend, 1);
		k_sem_give(main_wake);
	}

	return sizeof(value);
}

static ssize_t write_ack(struct bt_conn *conn, const struct bt_gatt_attr *attr,
			 const void *buf, uint16_t len, uint16_t offset, uint8_t flags)
{
	uint32_t sequence;

	if (offset != 0) {
		return BT_GATT_ERR(BT_ATT_ERR_INVALID_OFFSET);
	}
	if (len != sizeof(sequence)) {
		return BT_GATT_ERR(BT_ATT_ERR_INVALID_ATTRIBUTE_LEN);
	}

	sequence = sys_get_le32(buf);
	if (k_msgq_put(&acks, &sequence, K_NO_WAIT) != 0) {
		return BT_GATT_ERR(BT_ATT_ERR_INSUFFICIENT_RESOURCES);
	}

	k_sem_give(main_wake);
	return len;
}

BT_GATT_SERVICE_DEFINE(dice_service,
	BT_GATT_PRIMARY_SERVICE(BT_UUID_DECLARE_128(DICE_SERVICE_UUID_VAL)),
	BT_GATT_CHARACTERISTIC(BT_UUID_DECLARE_128(DICE_EVENT_UUID_VAL),
			       BT_GATT_CHRC_NOTIFY, BT_GATT_PERM_NONE, NULL, NULL, NULL),
	/* Notifications are only sent when the connection meets these too. */
	BT_GATT_CCC_WITH_WRITE_CB(NULL, subscribe,
				  BT_GATT_PERM_READ_ENCRYPT | BT_GATT_PERM_WRITE_ENCRYPT),
	BT_GATT_CUD("Face event", BT_GATT_PERM_READ),
	BT_GATT_CHARACTERISTIC(BT_UUID_DECLARE_128(DICE_ACK_UUID_VAL),
			       BT_GATT_CHRC_WRITE, BT_GATT_PERM_WRITE_ENCRYPT,
			       NULL, write_ack, NULL),
	BT_GATT_CUD("Acknowledge", BT_GATT_PERM_READ),
);

void dice_service_set_wake(struct k_sem *wake)
{
	main_wake = wake;
}

int dice_service_poll(struct event_queue *queue, int64_t now_ms, int64_t *retry_ms)
{
	static uint32_t sent;
	static int64_t retry_at = INT64_MAX;
	const struct event *event;
	uint32_t ack;

	while (k_msgq_get(&acks, &ack, K_NO_WAIT) == 0) {
		events_ack(queue, ack);
	}

	if (atomic_clear(&resend) || now_ms >= retry_at) {
		sent = 0;
		retry_at = INT64_MAX;
	}

	while ((event = events_next(queue, sent)) != NULL) {
		struct event_message message = {
			.sequence = sys_cpu_to_le32(event->sequence),
			.face = event->face,
			.age_s = sys_cpu_to_le32((now_ms - event->time_ms) / 1000),
		};

		/* Fails while nobody is subscribed. */
		int err = bt_gatt_notify(NULL, &dice_service.attrs[2], &message,
					 sizeof(message));

		if (err) {
			*retry_ms = retry_at;
			return err;
		}
		sent = event->sequence;
		if (retry_at == INT64_MAX) {
			retry_at = now_ms + RETRY_MS;
		}
	}
	if (!events_next(queue, 0)) {
		retry_at = INT64_MAX;
	}
	*retry_ms = retry_at;
	return 0;
}
