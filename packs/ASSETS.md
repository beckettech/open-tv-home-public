# Art packs

open-tv-home ships no third-party art. Every theme draws its own fallbacks, so a pack is optional.

A pack is a folder of images you supply yourself, from art you made or have the right to use. This project does not
download, bundle or link to any art.

## Where

Copy the files to the app's own folder on the device (no permission needed):

    /sdcard/Android/data/io.github.beckettech.opentvhome/files/pack/

For example: `adb push mypack/. /sdcard/Android/data/io.github.beckettech.opentvhome/files/pack/`

## Names

| File | Replaces |
|---|---|
| `input-1.png`, `input-2.png`, ... | the tile for HDMI input 1, 2, ... (about 16:9; drawn tile otherwise) |
| `dock.jpg` | the Dock theme wallpaper |
| `classic.jpg` | the Classic theme wallpaper |
| `wave_settings.png`, `wave_inputs.png`, `wave_theme.png`, `wave_apps.png` | the Wave theme's category icons |

Missing files fall back to the built-in drawing. Large images are scaled down when loaded.
Do not commit pack files to this repository (`packs/*` is git-ignored).
