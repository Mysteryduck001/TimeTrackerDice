# Tracker Dice

A D12 that starts time-tracking entries when you turn it. See [PLAN.md](PLAN.md).

## Requirements (on Windows)
Docker Desktop (WSL 2), VS Code with the **Dev Containers** extension, and Git. The SDK and compiler stay inside Docker.

## Build
1. Open this folder in VS Code and run **Dev Containers: Reopen in Container**. The first time on a PC downloads several GB.
2. In the container terminal:
   ```bash
   west build firmware          # add "-p always" for a clean rebuild
   ```

## Flash
1. Connect the XIAO with a USB-C data cable and double-tap its reset button. A USB drive appears.
2. In a **Windows** PowerShell in this folder:
   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts\flash.ps1
   ```
   Or drag `build\firmware\zephyr\zephyr.uf2` onto the drive.

To see the messages, open the board's COM port at 115200 baud in a serial terminal on Windows.

The LEDs stay off, except:
- **Green flash:** a face change was registered.
- **Red heartbeat** (two short beats every 2 seconds): a face change has been waiting for more than 5 seconds and the app has not picked it up. It stops when all changes are acknowledged or after an hour without movement or connection. With USB plugged in, the one-hour timeout is disabled.

Once this firmware is on the board, you can also press `u` in the serial terminal instead of double-tapping reset. Close the terminal and run the flash script.

## Terminal commands
These work over USB and over Bluetooth. Over Bluetooth, send one command per message.

| Key | Action |
|---|---|
| `c` | Calibrate: put faces 1 to 12 up in turn and send `n` (or press Enter) for each. `q` cancels |
| `p` | Print acceleration, face, motion and sampling status, battery level, and charging status |
| `f` | Forget the paired phone, so that a phone can pair again |
| `u` | Restart into the bootloader, ready for flashing (only with USB plugged in) |

The calibration is kept when you reflash. Redo it if the board has moved inside the shell. A face is reported after the die has rested on it for 2 seconds.

## Pairing
The die bonds with **one phone**. After that, only that phone can connect, read the events or use the Bluetooth terminal.

- **The first phone to pair owns the die**, so pair right after flashing. Connect with any app below and tap **Pair** when Android asks.
- The bond survives restarts and reflashing.
- **To change phones**, tap **Forget die** in the Android app's connection settings while it is connected. Without the app, send `f` over USB or from the paired phone, and remove **Tracker Dice** in that phone's Bluetooth settings.
- **If the phone no longer knows the die** (you removed it in the Android settings), send `f` over USB, then pair again.
- **If the die no longer knows the phone** (you sent `f` over USB), tap **Forget die** in the app, then pair again.

Others nearby can see the die, including its name, while it is advertising.

## Bluetooth terminal
1. On an Android phone, install **Serial Bluetooth Terminal** (by Kai Morich).
2. In the app, open **Devices**, choose the **Bluetooth LE** tab, scan and select **Tracker Dice**.
3. Connect, and tap **Pair** if asked. The die prints its commands and status.

Only one Bluetooth app can be connected to the die at a time.

## App service
The die also has a Bluetooth service for the Android app, described in [dice_service.h](firmware/src/dice_service.h), and the standard Battery Service. Test it with **nRF Connect for Mobile** (disconnect the terminal first):

1. Scan and connect to **Tracker Dice**, then open the unknown service starting with `6a7b0001`.
2. Enable notifications on the characteristic starting with `6a7b0002`.
3. Turn the die. After 2 seconds it flashes green and sends a value such as `07-00-00-00-05-02-00-00-00`: sequence number 7, face 5, 2 seconds old.
4. To acknowledge, write the first 4 bytes (`07000000`) as a byte array to the characteristic starting with `6a7b0003`.

Unacknowledged events are retried while subscribed and sent again when you enable notifications. The die keeps the last 64 until it restarts.

If the service is missing after flashing, turn the phone's Bluetooth off and on.

## Android app (local event log)
Open the **Android app** dev container, then build the debug APK:
```bash
cd android
./gradlew assembleDebug
```
Copy `app/build/outputs/apk/debug/app-debug.apk` to an Android 12 or later phone and install it. Turn on the die and phone Bluetooth, disconnect any other Bluetooth terminal, and tap **Find a die**. Allow the nearby devices permissions, select the die and tap **Pair** when Android asks.

The app receives face changes and stores them in a local database on the phone, including their original event time. It acknowledges an event to the die only after it has been saved; reconnecting lets the die resend events that were not acknowledged. The recent event list survives app restarts.

The home screen shows the last known face on a 3D die, which turns when a new face is received. You can also set a face without the physical die: drag the on-screen die and let go. After it has rested for 3 seconds, the face is recorded like a die event, timed from when you let go; turning again restarts the wait, and turning back to the current face records nothing. Leaving the app during the wait records it immediately. A newer change from the physical die takes precedence. The screen also shows the die's reported battery level beside a battery icon; it shows `--%` until a level is available.

**Terminal** in the settings menu shows what the die sends over its Bluetooth terminal and lets you send the [terminal commands](#terminal-commands), so you do not need a separate terminal app. It works over the app's own connection; output is collected while the die is connected, also with the screen closed, and is cleared when the app restarts. Messages that the die only prints over USB do not appear. Sending `f` does the same as **Forget die**.

**Forget die** in the connection settings sends `f`, removes the phone's pairing and stops reconnecting; saved history is kept. When the die is not connected, only the phone forgets it. Android 15 and older have no public way to remove a pairing, so the app uses a hidden one; if that fails, it asks you to remove the die in the Bluetooth settings.

The phone screen stays on while the app is visible; it can still be locked manually and resumes normal sleep behavior when you leave the app.

The home screen lists the current names of all 12 faces. Tap **History** at the bottom to show recent face changes over the list, and tap the down arrow or swipe down to close it. Use the settings menu to open **Rename die faces**. Drag the die to turn it, then tap its front face to name it and pick its color; clearing a name restores the face number. A face's color is used for its name on the home screen, its history entries and the daily report, including earlier days; text is lightened or darkened where needed to stay readable. Face 12 has no color, and custom report actions get one automatically. History keeps the name in effect when each event occurred, including events received later. Existing unnamed entries keep their face numbers.

Open the calendar icon for a daily report, with calendar and list views. It opens on today's calendar, showing 8:00 to 17:00; scroll for the rest of the day. In the calendar, pinch with two fingers to stretch or shrink the day, from the whole day at a glance to minute-level detail; the zoom is kept while you switch days and views. Durations are rounded to the nearest minute and displayed as decimal hours. Actions with a rounded daily total under five minutes are hidden from the action totals, but remain in the overall total and detailed history. Face 12 means off and appears in home history, but is omitted from report totals; its events determine when work stops. The most recent known face continues until another event is received or the current time.

Tap a calendar block to edit its face, start, or end, including portions on other dates. Moving a boundary adjusts neighboring activity and replaces any overlapping actions, including manual entries. Edits also change history and cannot be undone. An ongoing block continues unless its end is changed; then it stops until the next die event. The die display still reflects its actual last known face.

Use **+** to add a past interval for a face or a custom action; it overrides recorded activity for that interval without deleting the original events. If manual entries overlap, the most recently added takes precedence. Delete manual or recorded actions from the list view. Deleting a recorded action extends the preceding recorded action and removes a redundant return to that face; it can affect other dates. Removed die events remain stored internally to prevent a resent event from reappearing.

After the first successful connection, the app remembers the die and stays connected to it, also when the app is closed or the phone is locked. For this, Android asks once whether the app may access the die; allow it, or tap **Watch for my die** in the connection settings later. Android can then wake the app when the die is advertising nearby, also after the phone restarts, and the die sends what it stored. After turning Bluetooth off and on, this can take up to about 15 minutes, or open the app. Without this permission, reconnecting is only reliable while the app is open. **Disconnect** or **Forget die** ends this until you connect again from settings.

On battery, after face 12 is acknowledged, the die disconnects and stops advertising until moved. It also stops advertising after an hour without movement or a connection; moving it restarts advertising and the hour. Waiting changes remain in memory. USB power keeps advertising available and prevents the face 12 disconnect and the one-hour timeout. Face 12 also stays connected during calibration, before calibration, or before pairing.

A silent notification shows the current face, only while the die is connected and not on face 12.

Some phones stop background apps to save battery; tap **Allow in background** in the connection settings to prevent that. After **Force stop** in the Android settings, open the app once. The app leaves pairing to Android, and does not map faces to tasks or sync to Toggl.

For Android database tests, build `assembleDebugAndroidTest`, then install the app and test APKs with `adb install -r` and run `adb shell am instrument -w dev.trackerdice.test/androidx.test.runner.AndroidJUnitRunner`. Do not run `connectedDebugAndroidTest` on a phone containing app data: the Gradle task can uninstall the app and erase its local data.

## Battery
The XIAO's onboard charger works with USB power (about 8 hours from empty).
The `p` command shows whether the charger reports charging; "no (or full)" cannot distinguish
a full battery from another reason charging stopped. Battery voltage and this status do not
measure charging current.

- Unplug USB while soldering.
- Solder to **BAT+** and **BAT-** on the underside of the XIAO. Check the polarity with a multimeter; do not rely on wire colours. Reversed polarity can damage the board.
- Never let the two battery wires touch: cut, strip, solder and insulate **one wire at a time**.
- Use a battery with a protection circuit, and do not squeeze or puncture it.

Low-power firmware work is in progress (phase 6); sleep current has not yet been measured. The charge level it reports is a rough estimate from the voltage, and reads high while charging.

## Test shell
Print the four files in [hardware/stl](hardware/stl) (PLA or PETG, no supports): `lower`, `upper`, `tray` and `stand`. The model is [hardware/test_shell.scad](hardware/test_shell.scad) (OpenSCAD).

1. Flash and check the board **before** closing the shell.
2. Fix the board on the tray with thin foam tape, USB socket at the open side of the rim. The battery is not needed yet; later it goes under the tray.
3. Put the tray in `lower` with the USB socket behind the hole in face 11.
4. Close `upper` on it with the numbers on opposite faces adding up to 13 (1 opposite 12). Its pins hold the tray down. Tape the seam if it is loose.

The stand holds the die with any face up while the cable hangs out of the side or bottom.

## Toggl test
In the container terminal:
```bash
python3 scripts/toggl_test.py
```
It asks for your API token (bottom of your Toggl profile page) and does not store it. Do not put the token in a file in this folder.

It starts and stops a few test entries to see how Toggl treats a running entry and times in the past, then deletes them (`--keep` leaves them). It does nothing while an entry of yours is running. `status`, `start "text"` and `stop` work as separate commands. The free plan allows 30 requests per hour; a run uses about half.

## Tests
The face detection and event queue are tested on the PC. In the container (the image lacks `make`):
```bash
apt-get update && apt-get install -y make
west build -p always --no-sysbuild -b native_sim/native/64 firmware/tests/face -d /tmp/face_test -t run
```

## Move to another PC
Put this folder in a Git repository (or copy it, without `build`), install the requirements and reopen in the container.

## Upgrade the SDK
Change the version in [west.yml](west.yml) and in [devcontainer.json](.devcontainer/devcontainer.json) (image tag and volume name), then rebuild the container.
