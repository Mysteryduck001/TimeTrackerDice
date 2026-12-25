#include "events.h"

#include <stddef.h>

static void drop_oldest(struct event_queue *q)
{
	q->first = (q->first + 1) % EVENTS_MAX;
	q->count--;
}

void events_add(struct event_queue *q, uint8_t face, int64_t now_ms)
{
	if (q->count == EVENTS_MAX) {
		drop_oldest(q);
	}

	q->items[(q->first + q->count) % EVENTS_MAX] = (struct event){
		.sequence = ++q->last_sequence,
		.face = face,
		.time_ms = now_ms,
	};
	q->count++;
}

void events_ack(struct event_queue *q, uint32_t sequence)
{
	while (q->count > 0 && q->items[q->first].sequence <= sequence) {
		drop_oldest(q);
	}
}

const struct event *events_next(const struct event_queue *q, uint32_t after)
{
	for (int i = 0; i < q->count; i++) {
		const struct event *event = &q->items[(q->first + i) % EVENTS_MAX];

		if (event->sequence > after) {
			return event;
		}
	}

	return NULL;
}
