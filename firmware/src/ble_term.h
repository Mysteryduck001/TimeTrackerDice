/*
 * Bluetooth setup, bonding, and a text terminal using the Nordic UART Service.
 * Only the bonded phone can use the terminal.
 */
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

/* Remove the bond and disconnect, so that another phone can pair. */
int ble_term_forget_phone(void);

#endif
