/*
 * Bluetooth setup, bonding, and a text terminal using the Nordic UART Service.
 * Only the bonded phone can use the terminal.
 */
#ifndef BLE_TERM_H_
#define BLE_TERM_H_

#include <stdbool.h>

#include <zephyr/kernel.h>

/*
 * Start advertising. Each received command is put in `keys` as one char, and
 * '?' and 'p' are put there when a terminal connects.
 */
int ble_term_start(struct k_msgq *keys, struct k_sem *wake);

/* Whether a phone is currently connected. */
bool ble_term_connected(void);

/* Consume a notification that a connection ended. */
bool ble_term_take_disconnected(void);

/* Whether a phone has bonded with the die. */
bool ble_term_has_bond(void);

/* Enable or disable advertising, including automatic restarts. */
void ble_term_set_advertising(bool enabled);

/* Begin another fast-advertising period while advertising is enabled. */
void ble_term_restart_advertising(void);

/* Request that the connected phone disconnect. */
int ble_term_disconnect(void);

/* Send text to the connected terminal, if there is one. */
void ble_term_send(const char *text);

/* Remove the bond and disconnect, so that another phone can pair. */
int ble_term_forget_phone(void);

#endif
