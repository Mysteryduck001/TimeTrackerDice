#ifndef BATTERY_H_
#define BATTERY_H_

/* Battery voltage in mV, or a negative error. */
int battery_read_mv(void);

/* Charger status: 1 = charging, 0 = not charging or full, negative = error. */
int battery_charging(void);

/* Rough charge level (0 to 100) of a LiPo cell at this voltage. */
int battery_percent(int mv);

#endif
