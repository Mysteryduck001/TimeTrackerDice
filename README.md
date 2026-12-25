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

The red LED then flashes briefly every 2 seconds. To see the messages, open the board's COM port at 115200 baud in a serial terminal on Windows.

Once this firmware is on the board, you can also press `u` in the serial terminal instead of double-tapping reset. Close the terminal and run the flash script.

## Terminal commands
These work over USB and over Bluetooth. Over Bluetooth, send one command per message.

| Key | Action |
|---|---|
| `c` | Calibrate: put faces 1 to 12 up in turn and send `n` (or press Enter) for each. `q` cancels |
| `p` | Print the acceleration and the current face |
| `u` | Restart into the bootloader, ready for flashing (only with USB plugged in) |

The calibration is kept when you reflash. Redo it if the board has moved inside the shell. A face is reported after the die has rested on it for 2 seconds.

## Bluetooth terminal
1. On an Android phone, install **Serial Bluetooth Terminal** (by Kai Morich).
2. In the app, open **Devices**, choose the **Bluetooth LE** tab, scan and select **Tracker Dice**. Do not pair it in the Android settings.
3. Connect. The die prints its commands and status.

Only one terminal can be connected at a time. There is no pairing yet, so anyone nearby can connect.

## App service
The die also has a Bluetooth service for the Android app, described in [dice_service.h](firmware/src/dice_service.h), and the standard Battery Service. Test it with **nRF Connect for Mobile** (disconnect the terminal first):

1. Scan and connect to **Tracker Dice**, then open the unknown service starting with `6a7b0001`.
2. Enable notifications on the characteristic starting with `6a7b0002`.
3. Turn the die. After 2 seconds it flashes green and sends a value such as `07-00-00-00-05-02-00-00-00`: sequence number 7, face 5, 2 seconds old.
4. To acknowledge, write the first 4 bytes (`07000000`) as a byte array to the characteristic starting with `6a7b0003`.

Unacknowledged events are sent again each time you enable notifications. The die keeps the last 64 until it restarts.

If the service is missing after flashing, turn the phone's Bluetooth off and on.

## Battery
The XIAO charges the battery whenever USB is plugged in (about 8 hours from empty).

- Unplug USB while soldering.
- Solder to **BAT+** and **BAT-** on the underside of the XIAO. Check the polarity with a multimeter; do not rely on wire colours. Reversed polarity can damage the board.
- Never let the two battery wires touch: cut, strip, solder and insulate **one wire at a time**.
- Use a battery with a protection circuit, and do not squeeze or puncture it.

The firmware does not save power yet (phase 6). The charge level it reports is a rough estimate from the voltage, and reads high while charging.

## Test shell
Print the four files in [hardware/stl](hardware/stl) (PLA or PETG, no supports): `lower`, `upper`, `tray` and `stand`. The model is [hardware/test_shell.scad](hardware/test_shell.scad) (OpenSCAD).

1. Flash and check the board **before** closing the shell.
2. Fix the board on the tray with thin foam tape, USB socket at the open side of the rim. The battery is not needed yet; later it goes under the tray.
3. Put the tray in `lower` with the USB socket behind the hole in face 11.
4. Close `upper` on it with the numbers on opposite faces adding up to 13 (1 opposite 12). Its pins hold the tray down. Tape the seam if it is loose.

The stand holds the die with any face up while the cable hangs out of the side or bottom.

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
