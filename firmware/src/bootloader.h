#ifndef BOOTLOADER_H_
#define BOOTLOADER_H_

#include <stdbool.h>

bool usb_is_plugged_in(void);

/* Restart into the UF2 bootloader, as if reset was double-tapped. */
void reboot_to_bootloader(void);

#endif
