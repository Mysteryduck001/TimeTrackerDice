#include "power_policy.h"

#include <stdint.h>

void power_policy_init(struct power_policy *policy, int64_t now)
{
	*policy = (struct power_policy) {
		.radio = POWER_RADIO_ACTIVE,
		.inactivity_deadline = now + INACTIVITY_MS,
		.face12_deadline = INT64_MAX,
	};
}

struct power_outputs power_policy_update(struct power_policy *policy,
					 const struct power_inputs *input)
{
	bool eligible = input->can_wake && !input->usb && input->calibrated &&
			!input->calibrating && input->bonded;

	if (input->moved || input->disconnected || (policy->usb_was_plugged && !input->usb)) {
		policy->inactivity_deadline = input->now + INACTIVITY_MS;
	}
	policy->usb_was_plugged = input->usb;

	if (input->usb || input->moved || !input->can_wake ||
	    (policy->radio == POWER_RADIO_FACE12 && !eligible)) {
		policy->radio = POWER_RADIO_ACTIVE;
	}

	if (policy->radio == POWER_RADIO_ACTIVE) {
		if (!input->usb && input->can_wake && !input->connected &&
		    input->now >= policy->inactivity_deadline) {
			policy->radio = POWER_RADIO_INACTIVE;
		} else if (eligible && input->connected && input->face12_still &&
			   !input->events_waiting && !input->moved) {
			if (policy->face12_deadline == INT64_MAX) {
				policy->face12_deadline = input->now + FACE12_DISCONNECT_MS;
			} else if (input->now >= policy->face12_deadline) {
				policy->radio = POWER_RADIO_FACE12;
			}
		} else {
			policy->face12_deadline = INT64_MAX;
		}
	}

	struct power_outputs result = {
		.advertise = policy->radio == POWER_RADIO_ACTIVE,
		.disconnect = policy->radio == POWER_RADIO_FACE12 && input->connected,
		.heartbeat = policy->radio != POWER_RADIO_INACTIVE,
		.deadline = INT64_MAX,
	};

	if (result.advertise && !input->usb && input->can_wake && !input->connected) {
		result.deadline = policy->inactivity_deadline;
	}
	if (result.advertise && policy->face12_deadline < result.deadline) {
		result.deadline = policy->face12_deadline;
	}
	return result;
}
