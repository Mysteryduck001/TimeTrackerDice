/* Face detection from the gravity vector. No hardware access, so it can be tested. */
#ifndef FACE_H_
#define FACE_H_

#include <stdbool.h>

#define FACE_COUNT 12

struct vec3 {
	float x, y, z;
};

/* Tracks how long the die has been lying still. Zero-initialise before use. */
struct still {
	int ref[3];
	int sum[3];
	int count;
};

/*
 * Add one sample (in mg) and return the number of consecutive still samples,
 * at most `max`. Zero means that this sample is not at rest.
 */
int still_update(struct still *s, const int mg[3], int max);

/* Unit vector of the gravity measured during the still period (count > 0). */
struct vec3 still_direction(const struct still *s);

/* The face (1 to 12) whose calibrated direction is within 20 degrees, else 0. */
int face_classify(const struct vec3 faces[FACE_COUNT], struct vec3 up);

/*
 * Check `up` as calibration for face `face`, when faces 1 to face-1 are already
 * stored. Opposite faces of the die add up to 13. Returns 0 if it is fine, the
 * number of the face it duplicates, or minus the face it should be opposite to.
 */
int face_check(const struct vec3 faces[FACE_COUNT], int face, struct vec3 up);

#endif
