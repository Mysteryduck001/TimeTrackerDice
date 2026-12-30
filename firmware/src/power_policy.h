/* Radio and heartbeat decisions; times are uptime milliseconds. */
#ifndef POWER_POLICY_H_
#define POWER_POLICY_H_

#include <stdbool.h>
#include <stdint.h>

#ifndef INACTIVITY_MS
#define INACTIVITY_MS (60LL * 60 * 1000)
#endif

#define FACE12_DISCONNECT_MS 5000

enum power_radio_state {
	POWER_RADIO_ACTIVE,
	POWER_RADIO_FACE12,
	POWER_RADIO_INACTIVE,
};

struct power_policy {
	enum power_radio_state radio;
	int64_t inactivity_deadline;
	int64_t face12_deadline;
	bool usb_was_plugged;
};

struct power_inputs {
	int64_t now;
	bool moved;
	bool disconnected;
	bool connected;
	bool usb;
	bool calibrated;
	bool calibrating;
	bool bonded;
	bool can_wake;
	bool face12_still;
	bool events_waiting;
};

struct power_outputs {
	bool advertise;
	bool disconnect;
	bool heartbeat;
	int64_t deadline;
};

void power_policy_init(struct power_policy *policy, int64_t now);
struct power_outputs power_policy_update(struct power_policy *policy,
					 const struct power_inputs *input);

#endif
