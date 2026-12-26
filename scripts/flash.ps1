# Run on Windows (not in the container) after double-tapping the XIAO reset button.
param(
    [string]$Uf2 = "$PSScriptRoot\..\build\firmware\zephyr\zephyr.uf2"
)

$ErrorActionPreference = 'Stop'

if (-not (Test-Path $Uf2)) {
    throw "No firmware at $Uf2. Build it in the dev container first."
}

$drive = Get-PSDrive -PSProvider FileSystem | Where-Object {
    $info = Join-Path $_.Root 'INFO_UF2.TXT'
    (Test-Path $info) -and (Select-String -Path $info -Pattern 'XIAO' -Quiet)
} | Select-Object -First 1

if (-not $drive) {
    throw 'No XIAO bootloader drive found. Double-tap the reset button and try again.'
}

Copy-Item $Uf2 $drive.Root
Write-Host "Flashed $Uf2 to $($drive.Root)"
