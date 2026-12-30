# Tracker Dice: project plan

A hand-held D12 that starts a time-tracking entry when you turn it. The original idea is in [trackerDice.md](trackerDice.md).

## How it works

```
 D12 die                         Android phone                 Toggl Track
 IMU -> nRF52840  --- BLE --->   own app: face -> project  --- API --->
 LiPo, USB-C charging            local log, weekly report
```

- The **top face** selects the task: face 12 is "off" (for convenient charging), and faces 1 to 11 are tasks.
- The die only reports face numbers. Projects are assigned in the app, so you never reflash to change tasks.
- The app's own database is the source of truth and Toggl is a sync target. If Toggl does not work out, you still have a local tracker, without a monthly fee.

| Choice | Decision |
|---|---|
| Board | Seeed XIAO nRF52840 Sense (`xiao_ble/nrf52840/sense`) |
| Firmware | nRF Connect SDK v3.4.3 (Zephyr), in a dev container |
| Flashing | UF2 over USB-C, no debug probe needed |
| Phone | Android, native app in Kotlin |

## Parts

| Item | Status | Notes |
|---|---|---|
| XIAO nRF52840 Sense | Have | Includes IMU, BLE, charger and USB-C |
| LiPo 3.7 V 350 mAh | Have | Check it has a protection board. **Measure it** before designing the shell |
| USB-C data cable | Have | Charge-only cables cannot flash |
| Thin wire (26-30 AWG), solder, heat shrink or Kapton tape | Need | Battery connects to BAT+ / BAT- under the XIAO. Check polarity |
| Double-sided foam tape | Need | Holds the board and battery so nothing rattles |
| PLA or PETG filament | Need | |
| Closure for the shell | Need | Snap fit, or small screws with heat-set inserts |
| Face labels | Need | Stickers or multi-colour print |
| Current meter (for example Nordic PPK2) | Optional | To verify sleep current in phase 6 |
| SWD debug probe | Optional | Only if `printk` debugging is not enough |

Charging: the XIAO charges at 50 mA by default (about 8 hours for 350 mAh) or 100 mA when P0.13 is driven low (about 4 hours).

## Design

### Face detection
- At rest the accelerometer measures gravity. Compare that vector with 12 stored face directions.
- Neighbouring faces of a D12 are 63° apart, so accept a match within about 20° and ignore anything else.
- Report a face only after it has been still for a few seconds (configurable), so rolling or handling the die creates no entries.
- Calibrate by placing each face up once. This cancels out a crooked board.

### Firmware
`sleep -> motion interrupt -> wait until still -> classify -> report if changed -> sleep`

- The IMU (LSM6DS3TR-C) wakes the nRF52840 through INT1 (P0.11). Its power pin (P1.08) must stay on during sleep.
- Zephyr's `lsm6dsl` driver does not set up this wake-up interrupt, so we write those IMU registers ourselves.
- BLE: a custom service sends `{sequence, face, age in seconds}` and the standard Battery Service reports charge. The format is in [dice_service.h](firmware/src/dice_service.h).
- The die queues events until the app acknowledges them. If the phone is out of range, entries can still be backdated correctly.
- A short green flash confirms a registered face change.
- A red heartbeat shows that a change is still waiting for the app. Otherwise the red LED is off. Once [low power](#phase-6-low-power) is built, it also stops after an hour without movement or connection.
- The die bonds with one phone ("Just Works" pairing) and then only accepts that phone. The terminal command `f` forgets it.

### Power
- Target: under 30 µA average. This is a goal to measure, not a guarantee. It would give several months per charge.
- Use System ON sleep (timers keep running for event ages), put the QSPI flash in deep power-down, and keep LEDs and USB logging off in release builds.
- **Keep P0.14 low.** Seeed warns that driving it high while charging can damage the battery-sense pin (P0.31).

The die advertises and the phone finds it. How the die should behave on battery:

| Situation | Die behaviour |
|---|---|
| Not moving | Sleep until the IMU reports motion |
| Connected, faces 1 to 11 | Stay connected, but use the radio only about once a second (peripheral latency) |
| Face 12, change acknowledged | Wait a few seconds, disconnect, and keep the radio off until moved |
| No phone, on faces 1 to 11 or with changes waiting | Advertise fast for about 30 seconds, then about once a second |
| 1 hour without movement or connection | Stop advertising and the red heartbeat, and sleep until moved |

Every move starts a new hour, with advertising and, if changes are still waiting, the red heartbeat. The hour also restarts when a connection ends. Waiting changes are kept during sleep and sent once the phone connects. So a phone that returns after more than an hour only reconnects after the die is moved.

The die does not disconnect after every turn: the app shows its notification only while connected.

It does not disconnect on face 12 while USB is plugged in, during calibration (which ends on face 12), or while it is not calibrated or has no paired phone. Otherwise the terminal, calibration or pairing would be cut off. With USB plugged in it also skips the 1-hour sleep.

### Android app
- Pair with the die and stay connected in the background: the app's own Bluetooth scan wakes it when the die is near, and companion device support keeps it running while connected.
- Map faces to projects, keep a local log, show a weekly report and export CSV.
- Sync to Toggl with your API token, and queue and retry when offline.
- Toggl's free plan allows [30 requests per hour](https://support.toggl.com/en-us/article/api-webhook-limits-85auc8/). That is enough if the app caches the project list and the die debounces.

### Toggl sync
Tested with [toggl_test.py](scripts/toggl_test.py) on 25 December 2026:
- Starting an entry while one is running stops the old one **at the moment of the request**, not at the new start time, so they overlap.
- A running entry can be stopped at a time in the past.
- A finished entry in the past can be added without disturbing the running one.

So for a face change at time T, the app:
1. Stops its own running entry at T, if Toggl still shows it as running. An entry you already stopped by hand keeps your stop time.
2. Starts the new entry with start time T ("off" skips this).

After being offline, it stops the running entry at the first missed change, adds the in-between tasks as finished entries and starts only the last one. A live switch costs two workspace requests (plus one to check what is running), so the free plan allows about 15 switches per hour.
- It gets its own dev container. The APK is installed by copying it to the phone or with wireless debugging.

### Shell
- Start with about 50-55 mm between opposite faces, then adjust to the measured battery.
- Keep the USB-C port reachable through one face, and keep the battery and metal away from the board's antenna.

## Phases

| # | Phase | Done when |
|---|---|---|
| 0 | Dev container and blinky | It builds, and the LED blinks on your board |
| 1 | IMU bring-up | Acceleration values appear over USB serial |
| 2 | Face detection and calibration (with a rough printed shell) | All 12 faces are recognised reliably |
| 3 | BLE service | Face changes show up in the free nRF Connect for Mobile app |
| 4 | Toggl test (can be done at any time) | A script starts and stops an entry, and we know what happens to an already running one |
| 5 | Android app | Turning the die switches the Toggl timer with the screen off |
| 6 | Low power | Measured sleep current meets the target and the die still wakes reliably |
| 7 | Final shell and assembly | Battery soldered, die closed, charges over USB-C |

Phases 1 to 3 run from USB power, so the battery can wait.

## Phase 6: low power

The behaviour to build is under [Power](#power). Only the firmware should need changes. Build it in the firmware dev container (`.devcontainer/devcontainer.json`) with `west build firmware`; flashing and testing on the die are done by hand (see the [README](README.md)).

Starting point:
- [main.c](firmware/src/main.c) wakes every 100 ms to read the accelerometer (26 Hz). The still time, LED blinks and battery updates all count these ticks. It also polls the USB terminal in this loop.
- [ble_term.c](firmware/src/ble_term.c) advertises every 100 to 150 ms for as long as no phone is connected.
- No connection parameters are requested; the test phone used a 45 ms interval without latency.

Steps, each flashed and checked before the next:
1. Ask for peripheral latency (effective interval about 1 second, with a long enough supervision timeout) and slow advertising down after 30 seconds.
2. Replace polling with the IMU wake-up interrupt (see [Firmware](#firmware)): sleep, wake on motion, sample until still, report, sleep.
3. Disconnect and stop advertising on face 12, and sleep after the hour, with the exceptions listed under [Power](#power). Keep the hour in one constant, so it can be shortened for testing.
4. Turn off what battery use does not need: USB logging and the QSPI flash.

Update the README's descriptions of the red heartbeat and of reconnecting to match.

Keep these working, as the app relies on them:
- The die service UUID stays in the advertising or scan response data: the app's scan looks for it.
- Bonding, and only the paired phone may connect.
- Changes stay queued in RAM, with correct ages, until acknowledged.
- The green flash, and the red heartbeat while a change is waiting (for up to the hour).

Check on the die and phone:
- A turn while connected reaches the app at once.
- On face 12 the die disconnects; turning it to another face reconnects and records the right time, also with the app swiped away.
- Out of range and back within an hour on faces 1 to 11, the app reconnects by itself.
- After an hour without movement or phone, the LEDs are off and the die is no longer visible; moving it brings it back and delivers the waiting changes.
- With USB plugged in on face 12, the terminal, calibration and `u` still work.

Without a current meter, the 30 µA target stays unverified; say so instead of marking the phase done.

## Risks
- Android may stop background apps to save battery. Test this early in phase 5 on your own phone.
- A work-managed phone may block installing your own app.
- Sleep current on small boards is often higher than expected at first.

## Open questions
- Do you want an on/off switch? A switch in the battery wire also blocks charging while off.
