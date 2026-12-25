/* Face changes waiting for the app. No hardware access, so it can be tested. */
#ifndef EVENTS_H_
#define EVENTS_H_

#include <stdint.h>

#define EVENTS_MAX 64

struct event {
	uint32_t sequence;
	uint8_t face;
	int64_t time_ms;
};

/*
 * Zero-initialise before use. Sequence numbers continue after last_sequence
 * and start at 1.
 */
struct event_queue {
	struct event items[EVENTS_MAX];
	int first;
	int count;
	uint32_t last_sequence;
};

/* Add an event. When the queue is full, the oldest one is dropped. */
void events_add(struct event_queue *q, uint8_t face, int64_t now_ms);

/* Drop all events up to and including `sequence`. */
void events_ack(struct event_queue *q, uint32_t sequence);

/* The oldest event with a sequence number above `after`, or NULL. */
const struct event *events_next(const struct event_queue *q, uint32_t after);

#endif
