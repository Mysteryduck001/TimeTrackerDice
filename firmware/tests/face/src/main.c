#include <math.h>
#include <zephyr/bluetooth/gatt.h>
#include <zephyr/ztest.h>

#include "dice_service.h"
#include "events.h"
#include "face.h"
#include "power_policy.h"

#define PI 3.14159265f

/* Face normals of an ideal D12, ordered so that opposite faces add up to 13. */
static struct vec3 die[FACE_COUNT];

static struct vec3 direction(float polar_deg, float azimuth_deg)
{
	float polar = polar_deg * PI / 180.0f;
	float azimuth = azimuth_deg * PI / 180.0f;

	return (struct vec3){ sinf(polar) * cosf(azimuth),
			      sinf(polar) * sinf(azimuth), cosf(polar) };
}

static void *make_die(void)
{
	die[0] = direction(0, 0);
	for (int i = 0; i < 5; i++) {
		die[1 + i] = direction(63.435f, 72 * i);
	}
	for (int i = 0; i < 6; i++) {
		struct vec3 v = die[i];

		die[11 - i] = (struct vec3){ -v.x, -v.y, -v.z };
	}

	return NULL;
}

ZTEST(face, test_classify_tolerates_tilt_but_not_edges)
{
	zassert_equal(face_classify(die, direction(15, 40)), 1);
	/* Halfway between faces 1 and 2. */
	zassert_equal(face_classify(die, direction(31.7f, 0)), 0);
}

ZTEST(face, test_calibration_accepts_a_correct_die)
{
	for (int face = 1; face <= FACE_COUNT; face++) {
		zassert_equal(face_check(die, face, die[face - 1]), 0, "face %d", face);
	}
}

ZTEST(face, test_calibration_rejects_mistakes)
{
	/* Face 1 again instead of face 3. */
	zassert_equal(face_check(die, 3, die[0]), 1);
	/* Face 8 put up when asked for face 7, which is opposite face 6. */
	zassert_equal(face_check(die, 7, die[7]), -6);
}

ZTEST(face, test_still_needs_rest)
{
	struct still s = { 0 };
	const int flat[3] = { 0, 0, 1000 };
	const int jitter[3] = { 20, -20, 1010 };
	const int turned[3] = { 1000, 0, 0 };
	const int shaken[3] = { 0, 0, 1600 };

	zassert_equal(still_update(&s, flat, 3), 1);
	zassert_equal(still_update(&s, jitter, 3), 2);
	zassert_equal(still_update(&s, flat, 3), 3);
	zassert_equal(still_update(&s, flat, 3), 3);
	zassert_equal(still_update(&s, turned, 3), 1);
	zassert_within(still_direction(&s).x, 1.0f, 0.001f);
	zassert_equal(still_update(&s, shaken, 3), 0);
}

ZTEST_SUITE(face, NULL, make_die, NULL, NULL, NULL);

ZTEST(events, test_events_stay_until_acknowledged)
{
	static struct event_queue q = { .last_sequence = 10 };

	events_add(&q, 3, 1000);
	events_add(&q, 5, 2000);

	/* Sent but not acknowledged: still there for the next subscriber. */
	zassert_equal(events_next(&q, 0)->sequence, 11);
	zassert_equal(events_next(&q, 11)->face, 5);
	zassert_is_null(events_next(&q, 12));

	events_ack(&q, 11);
	zassert_equal(events_next(&q, 0)->sequence, 12);
	events_ack(&q, 12);
	zassert_is_null(events_next(&q, 0));
}

ZTEST(events, test_full_queue_drops_the_oldest)
{
	static struct event_queue q;

	for (int i = 0; i < EVENTS_MAX + 2; i++) {
		events_add(&q, 1, i);
	}

	zassert_equal(q.count, EVENTS_MAX);
	zassert_equal(events_next(&q, 0)->sequence, 3);
	zassert_equal(events_next(&q, EVENTS_MAX + 1)->sequence, EVENTS_MAX + 2);
}

static int notification_count;
static int notification_error;

#define GATT_READ_STUB(name) \
	ssize_t name(struct bt_conn *conn, const struct bt_gatt_attr *attr, \
		     void *buf, uint16_t len, uint16_t offset) \
	{ \
		zassert_unreachable("Unexpected GATT read"); \
		return -ENOTSUP; \
	}

GATT_READ_STUB(bt_gatt_attr_read_service)
GATT_READ_STUB(bt_gatt_attr_read_chrc)
GATT_READ_STUB(bt_gatt_attr_read_ccc)
GATT_READ_STUB(bt_gatt_attr_read_cud)

ssize_t bt_gatt_attr_write_ccc(struct bt_conn *conn, const struct bt_gatt_attr *attr,
			       const void *buf, uint16_t len, uint16_t offset, uint8_t flags)
{
	zassert_unreachable("Unexpected GATT write");
	return -ENOTSUP;
}

int bt_gatt_notify_cb(struct bt_conn *conn, struct bt_gatt_notify_params *params)
{
	notification_count++;
	return notification_error;
}

ZTEST(events, test_unacknowledged_notification_is_retried)
{
	static struct event_queue q;
	int64_t retry;

	events_add(&q, 5, 0);
	notification_error = -ENOTCONN;
	zassert_equal(dice_service_poll(&q, 100, &retry), -ENOTCONN);
	zassert_equal(retry, INT64_MAX);

	notification_error = 0;
	zassert_ok(dice_service_poll(&q, 200, &retry));
	zassert_equal(notification_count, 2);
	zassert_equal(retry, 2200);
	zassert_ok(dice_service_poll(&q, 2199, &retry));
	zassert_equal(notification_count, 2);

	zassert_ok(dice_service_poll(&q, 2200, &retry));
	zassert_equal(notification_count, 3);
	zassert_equal(retry, 4200);
	events_ack(&q, 1);
	zassert_ok(dice_service_poll(&q, 2300, &retry));
	zassert_equal(retry, INT64_MAX);
	zassert_ok(dice_service_poll(&q, 4200, &retry));
	zassert_equal(notification_count, 3);

	events_add(&q, 6, 4300);
	zassert_ok(dice_service_poll(&q, 4300, &retry));
	zassert_equal(notification_count, 4);
}

ZTEST_SUITE(events, NULL, NULL, NULL, NULL, NULL);

ZTEST(power, test_inactivity_and_movement)
{
	struct power_policy policy;
	struct power_inputs in = { .can_wake = true, .events_waiting = true };
	struct power_outputs out;

	power_policy_init(&policy, 0);
	in.now = INACTIVITY_MS - 1;
	out = power_policy_update(&policy, &in);
	zassert_true(out.advertise);
	zassert_true(out.heartbeat);
	zassert_equal(out.deadline, INACTIVITY_MS);

	in.now = INACTIVITY_MS;
	out = power_policy_update(&policy, &in);
	zassert_false(out.advertise);
	zassert_false(out.heartbeat);
	zassert_false(out.disconnect);

	in.now++;
	in.moved = true;
	out = power_policy_update(&policy, &in);
	zassert_true(out.advertise);
	zassert_true(out.heartbeat);
	zassert_equal(out.deadline, in.now + INACTIVITY_MS);
}

ZTEST(power, test_connection_end_restarts_hour)
{
	struct power_policy policy;
	struct power_inputs in = { .can_wake = true, .connected = true };
	struct power_outputs out;

	power_policy_init(&policy, 0);
	in.now = INACTIVITY_MS + 10;
	out = power_policy_update(&policy, &in);
	zassert_true(out.advertise);
	zassert_true(out.heartbeat);

	in.connected = false;
	in.disconnected = true;
	out = power_policy_update(&policy, &in);
	zassert_true(out.advertise);
	zassert_equal(out.deadline, in.now + INACTIVITY_MS);
}

ZTEST(power, test_face12_waits_for_ack_and_stillness)
{
	struct power_policy policy;
	struct power_inputs in = {
		.can_wake = true, .connected = true, .bonded = true, .calibrated = true,
		.face12_still = true, .events_waiting = true,
	};
	struct power_outputs out;

	power_policy_init(&policy, 0);
	in.now = FACE12_DISCONNECT_MS * 2;
	out = power_policy_update(&policy, &in);
	zassert_true(out.advertise);
	zassert_false(out.disconnect);

	in.events_waiting = false;
	out = power_policy_update(&policy, &in);
	zassert_equal(out.deadline, in.now + FACE12_DISCONNECT_MS);

	in.now += FACE12_DISCONNECT_MS - 1;
	out = power_policy_update(&policy, &in);
	zassert_false(out.disconnect);
	in.now++;
	out = power_policy_update(&policy, &in);
	zassert_false(out.advertise);
	zassert_true(out.disconnect);

	in.connected = false;
	in.disconnected = true;
	in.now++;
	out = power_policy_update(&policy, &in);
	zassert_false(out.advertise);
	zassert_false(out.disconnect);

	in.disconnected = false;
	in.moved = true;
	in.now++;
	out = power_policy_update(&policy, &in);
	zassert_true(out.advertise);
	zassert_true(out.heartbeat);
}

ZTEST(power, test_face12_exceptions_and_interrupted_delay)
{
	struct power_policy policy;
	struct power_inputs in = {
		.can_wake = true, .connected = true, .bonded = true, .calibrated = true,
		.face12_still = true,
	};
	struct power_outputs out;

	for (int exception = 0; exception < 4; exception++) {
		power_policy_init(&policy, 0);
		in.now = 0;
		in.usb = exception == 0;
		in.calibrating = exception == 1;
		in.calibrated = exception != 2;
		in.bonded = exception != 3;
		power_policy_update(&policy, &in);
		in.now = FACE12_DISCONNECT_MS * 2;
		out = power_policy_update(&policy, &in);
		zassert_true(out.advertise, "exception %d", exception);
		zassert_false(out.disconnect);
	}

	power_policy_init(&policy, 0);
	in = (struct power_inputs) {
		.can_wake = true, .connected = true, .bonded = true, .calibrated = true,
		.face12_still = true,
	};
	power_policy_update(&policy, &in);
	in.now = FACE12_DISCONNECT_MS - 1;
	in.moved = true;
	power_policy_update(&policy, &in);
	in.moved = false;
	in.now++;
	out = power_policy_update(&policy, &in);
	zassert_false(out.disconnect);
	zassert_equal(out.deadline, in.now + FACE12_DISCONNECT_MS);
}

ZTEST(power, test_usb_and_failed_wake_prevent_sleep)
{
	struct power_policy policy;
	struct power_inputs in = { .can_wake = true };
	struct power_outputs out;

	power_policy_init(&policy, 0);
	in.now = INACTIVITY_MS;
	out = power_policy_update(&policy, &in);
	zassert_false(out.advertise);

	in.usb = true;
	in.now++;
	out = power_policy_update(&policy, &in);
	zassert_true(out.advertise);
	zassert_true(out.heartbeat);

	in.usb = false;
	in.now++;
	out = power_policy_update(&policy, &in);
	zassert_equal(out.deadline, in.now + INACTIVITY_MS);

	in.now += INACTIVITY_MS;
	in.can_wake = false;
	out = power_policy_update(&policy, &in);
	zassert_true(out.advertise);
	zassert_true(out.heartbeat);
}

ZTEST_SUITE(power, NULL, NULL, NULL, NULL, NULL);
