#include "face.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>

#define MOVE_LIMIT_MG 50
#define REST_MIN_MG 850
#define REST_MAX_MG 1150

/* Cosines of angles: neighbouring faces of a D12 are 63 degrees apart. */
#define COS_MATCH 0.9397f     /* 20 degrees */
#define COS_DUPLICATE 0.766f  /* 40 degrees */
#define COS_OPPOSITE -0.9397f /* 160 degrees */

static float dot(struct vec3 a, struct vec3 b)
{
	return a.x * b.x + a.y * b.y + a.z * b.z;
}

int still_update(struct still *s, const int mg[3], int max)
{
	float length = sqrtf((float)mg[0] * mg[0] + (float)mg[1] * mg[1] +
			     (float)mg[2] * mg[2]);
	bool moved = false;

	if (length < REST_MIN_MG || length > REST_MAX_MG) {
		s->count = 0;
		return 0;
	}

	for (int i = 0; i < 3; i++) {
		moved |= abs(mg[i] - s->ref[i]) > MOVE_LIMIT_MG;
	}

	if (s->count == 0 || moved) {
		memcpy(s->ref, mg, sizeof(s->ref));
		memcpy(s->sum, mg, sizeof(s->sum));
		s->count = 1;
	} else if (s->count < max) {
		for (int i = 0; i < 3; i++) {
			s->sum[i] += mg[i];
		}
		s->count++;
	}

	return s->count;
}

struct vec3 still_direction(const struct still *s)
{
	struct vec3 v = { s->sum[0], s->sum[1], s->sum[2] };
	float length = sqrtf(dot(v, v));

	v.x /= length;
	v.y /= length;
	v.z /= length;

	return v;
}

int face_classify(const struct vec3 faces[FACE_COUNT], struct vec3 up)
{
	for (int i = 0; i < FACE_COUNT; i++) {
		if (dot(faces[i], up) >= COS_MATCH) {
			return i + 1;
		}
	}

	return 0;
}

int face_check(const struct vec3 faces[FACE_COUNT], int face, struct vec3 up)
{
	int opposite = FACE_COUNT + 1 - face;

	for (int i = 0; i < face - 1; i++) {
		if (dot(faces[i], up) > COS_DUPLICATE) {
			return i + 1;
		}
	}

	if (opposite < face && dot(faces[opposite - 1], up) > COS_OPPOSITE) {
		return -opposite;
	}

	return 0;
}
