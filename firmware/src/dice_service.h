/*
 * The Bluetooth service for the app. All numbers are little-endian.
 *
 * Event (notify): uint32 sequence, uint8 face, uint32 age in seconds.
 * Acknowledge (write): uint32 sequence. The die then forgets all events up to
 * and including that one.
 *
 * Subscribing to Event sends all events that are not acknowledged yet.
 *
 * Subscribing and acknowledging need an encrypted (bonded) connection.
 */
#ifndef DICE_SERVICE_H_
#define DICE_SERVICE_H_

#include <zephyr/bluetooth/uuid.h>
#include <zephyr/kernel.h>

#include "events.h"

#define DICE_SERVICE_UUID_VAL \
	BT_UUID_128_ENCODE(0x6a7b0001, 0xc77a, 0x4b99, 0x8453, 0xdd32b5045f35)
#define DICE_EVENT_UUID_VAL \
	BT_UUID_128_ENCODE(0x6a7b0002, 0xc77a, 0x4b99, 0x8453, 0xdd32b5045f35)
#define DICE_ACK_UUID_VAL \
	BT_UUID_128_ENCODE(0x6a7b0003, 0xc77a, 0x4b99, 0x8453, 0xdd32b5045f35)

/*
 * Wake the main thread when a subscription or acknowledgement arrives.
 */
void dice_service_set_wake(struct k_sem *wake);

/*
 * Apply acknowledgements and send pending events from the thread that adds
 * them. Returns an error when a notification could not be sent and sets the
 * next retry deadline (or INT64_MAX when none is scheduled).
 */
int dice_service_poll(struct event_queue *queue, int64_t now_ms, int64_t *retry_ms);

#endif
