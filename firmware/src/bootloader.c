#include "bootloader.h"

#include <hal/nrf_power.h>
#include <zephyr/sys/reboot.h>

/* Tells the XIAO's UF2 bootloader to stay active and show its USB drive. */
#define UF2_RESET_MAGIC 0x57

bool usb_is_plugged_in(void)
{
	return nrf_power_usbregstatus_vbusdet_get(NRF_POWER);
}

void reboot_to_bootloader(void)
{
	nrf_power_gpregret_set(NRF_POWER, 0, UF2_RESET_MAGIC);
	sys_reboot(SYS_REBOOT_COLD);
}
