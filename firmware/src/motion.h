/* IMU motion interrupt, serviced from the main thread. */
#ifndef MOTION_H_
#define MOTION_H_

#include <stdbool.h>

#include <zephyr/kernel.h>

int motion_start(struct k_sem *wake);

/* Clear a pending interrupt and report whether it was caused by motion. */
int motion_poll(bool *moved);

#endif
