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

The red LED then blinks. To see the messages, open the board's COM port at 115200 baud in a serial terminal on Windows.

## Move to another PC
Put this folder in a Git repository (or copy it, without `build`), install the requirements and reopen in the container.

## Upgrade the SDK
Change the version in [west.yml](west.yml) and in [devcontainer.json](.devcontainer/devcontainer.json) (image tag and volume name), then rebuild the container.
