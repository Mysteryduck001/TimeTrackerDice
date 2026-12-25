/* A text terminal over Bluetooth LE, using the Nordic UART Service. */
#ifndef BLE_TERM_H_
#define BLE_TERM_H_

#include <zephyr/kernel.h>

/*
 * Start advertising. Each received command is put in `keys` as one char, and
 * '?' and 'p' are put there when a terminal connects.
 */
int ble_term_start(struct k_msgq *keys);

/* Send text to the connected terminal, if there is one. */
void ble_term_send(const char *text);

#endif
