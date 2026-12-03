# Open TV Home

![Open TV Home](docs/banner.png)

A themeable home screen for any Android TV, including Google TV and Android 7.1 projectors. HDMI inputs are
found at runtime, and named from HDMI-CEC when the TV reports them. On a projector it shows the single HDMI
input. No network access, no accounts.

Status: 1.0.0. Weather is off and not built yet.

Package: `io.github.beckettech.opentvhome`.

## Themes

Seven themes, all drawn in code. You can add your own images later; see `packs/ASSETS.md`.

| Id | Look |
|---|---|
| `wave` (default) | Cross-shaped menu over moving waves |
| `shelf` | One scrolling row of rounded tiles on a dark background |
| `dock` | Menu bar and a magnifying dock over a drawn desktop |
| `classic` | Desktop icons, a taskbar and a drawn hillside |
| `channels` | A channel grid with a clock along the bottom |
| `pocket` | Dual screens: clock and calendar above, a centred icon row below |
| `scenes` | A large clock over a drawn hillside, with tiles along the bottom |

Theme ids are neutral. Each is loosely modelled on a familiar home screen; this project is not affiliated with
those makers.

## Screenshots

Renders of each theme, with no HDMI inputs connected. Not captured from a TV.

Wave (default):

![Wave theme](docs/screenshots/wave.png)

Theme picker:

![Theme picker](docs/screenshots/theme-picker.png)

Shelf, Dock, Classic, Channels, Pocket and Scenes:

![Shelf theme](docs/screenshots/shelf.png)
![Dock theme](docs/screenshots/dock.png)
![Classic theme](docs/screenshots/classic.png)
![Channels theme](docs/screenshots/channels.png)
![Pocket theme](docs/screenshots/pocket.png)
![Scenes theme](docs/screenshots/scenes.png)

## Build

No Gradle. Needs a JDK 17+ and an Android SDK with build-tools 34.0.0 and platform android-25.

    export JAVA_HOME=/path/to/jdk17
    export ANDROID_HOME=/path/to/android-sdk
    launcher/build.sh        # -> launcher/build/open-tv-home.apk (or aligned.apk if unsigned)
    launcher/test/run.sh     # plain-JVM self-check

`launcher/build.sh` uses the `zip` tool when it is installed, and Python 3 otherwise.

## Signing

Keep your keystore outside this repository. `*.keystore`, `*.jks`, `*.pem`, `*.key` and `.env` are git-ignored.

    export OTVH_KEYSTORE=/path/to/your.keystore
    export OTVH_KEY_ALIAS=your-alias
    export OTVH_KEYPASS_FILE=/path/to/password-file
    launcher/build.sh

`OTVH_KEYPASS_FILE` is a file that contains the keystore password (not the password on the command line).
Without these variables the script stops at `launcher/build/aligned.apk` (unsigned). For a debug build only,
`OTVH_DEBUG=1` marks the app debuggable; do not set that for a release.

If you do not already have a keystore:

    keytool -genkeypair -keystore /path/to/your.keystore -alias your-alias \
        -keyalg RSA -keysize 2048 -validity 10000

## Install

Install alongside the TV's current Home app. Do not force-stop, clear, disable or uninstall the existing
launcher until you have confirmed this one works and you have a way back.

    # note the current Home activity; keep this line for rollback
    adb shell cmd package resolve-activity --brief -c android.intent.category.HOME

    adb install launcher/build/open-tv-home.apk

Press Home on the remote. If the TV asks which app to use, pick **Open TV Home**, and choose "Always" only
after it looks right. On some devices the default Home is under Settings > Apps > Default apps (or Special
app access).

## Rollback

If something goes wrong:

1. Press Home and pick the previous launcher if the chooser still appears.
2. Or set the previous Home activity you noted above:

       adb shell cmd package set-home-activity <previous.package>/<previous.activity>

3. You can uninstall this app with `adb uninstall io.github.beckettech.opentvhome`. That does not restore a
   default you already replaced, so set the previous Home first if needed.

Keep a copy of the previous Home APK if you have one, in case you need to reinstall it.

## Key remapping

An optional accessibility service can map remote buttons to input and theme actions. It does nothing until
you turn it on under Settings > Accessibility (look for Open TV Home). Turning it on lets the service see
and filter key events.

Built-in defaults depend on the device profile, detected at runtime:

- **TCL Google TV:** the remote's Apple TV, TV+ and Prime Video shortcut keys switch HDMI 1, 2 and 3; the
  Input key opens the system or TCL input picker.
- **Android 7.1 projector:** no default remaps (one HDMI input, switched in software).
- **Generic Android TV / Google TV:** no default remaps.

Actions: `hdmi1`, `hdmi2`, `hdmi3`, `previous_input`, `cycle_inputs`, `picture_off`, `picture_mode`,
`switch_theme`, `next_wallpaper`, `input_info`, `input_picker`, `disabled`. Unlisted keys keep their normal
behaviour. The `disabled` action swallows the key and does nothing else.

Built-in remap defaults live in `launcher/src/io/github/beckettech/opentvhome/Profile.java`. You can
override remaps, the input picker package, HDMI display names and the apps row with a `home.json` file
(see Settings below). Entries are `KEYCODE_NAME=action` or a numeric keycode such as `178=input_picker`.

After an update Android can leave the service listed as enabled but unbound, so remapped keys stop
working. A one-time grant lets the app re-arm only its own service after an update, at boot, and
when Home opens:

    adb shell pm grant io.github.beckettech.opentvhome android.permission.WRITE_SECURE_SETTINGS

Without the grant the remapper still works if you turn it on and it stays bound.

## Device profiles

Picked automatically: TCL Google TV (TCL remote keys, TCL's input picker as a fallback), Android 7.1
projector (one HDMI input), and generic Android TV / Google TV.

## Settings

Copy `config/home.example.json` to the app's own files folder (no extra permission needed):

    /sdcard/Android/data/io.github.beckettech.opentvhome/files/home.json

For example: `adb push config/home.json /sdcard/Android/data/io.github.beckettech.opentvhome/files/home.json`

`config/home.json` is git-ignored. A missing or unreadable file leaves the built-in defaults in place:
YouTube, Chrome and Play Store (if installed), plus Wi-Fi, Bluetooth and All apps. Theme, background and
"Open HDMI at power-on" can also be changed in Home Settings; values in the file apply only when that
setting has not been changed yet.

## Art packs

Every theme renders with drawn art. You can add your own images; see `packs/ASSETS.md`.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). To report a vulnerability, see [SECURITY.md](SECURITY.md).

## Licence

MIT, see `LICENSE`. Third-party notices: `NOTICE.md`.
