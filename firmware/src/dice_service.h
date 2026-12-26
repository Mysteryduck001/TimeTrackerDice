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

#include "events.h"

#define DICE_SERVICE_UUID_VAL \
	BT_UUID_128_ENCODE(0x6a7b0001, 0xc77a, 0x4b99, 0x8453, 0xdd32b5045f35)
#define DICE_EVENT_UUID_VAL \
	BT_UUID_128_ENCODE(0x6a7b0002, 0xc77a, 0x4b99, 0x8453, 0xdd32b5045f35)
#define DICE_ACK_UUID_VAL \
	BT_UUID_128_ENCODE(0x6a7b0003, 0xc77a, 0x4b99, 0x8453, 0xdd32b5045f35)

/*
 * Apply received acknowledgements and send events the app has not had yet.
 * Call regularly, from the thread that adds the events.
 */
void dice_service_poll(struct event_queue *queue, int64_t now_ms);

#endif
