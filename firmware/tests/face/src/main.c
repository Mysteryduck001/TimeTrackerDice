#include <math.h>
#include <zephyr/ztest.h>

#include "face.h"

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
