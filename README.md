# HearCheck

HearCheck is an Android hearing test that plays repeating tones to one ear at a time. It covers 24 selectable frequencies from 20 Hz to 18 kHz. Tests are saved by headphone profile. The chart connects measured points for each ear and can overlay earlier tests from the same profile. Open the test manager to show, open, or delete past tests. Results can also be exported as CSV.

The results describe relative listening levels for a particular headphones-and-phone setup. The app is not clinically calibrated and does not estimate dB HL.

## Test archives

Use **Esporta ZIP** to back up all saved tests, grouped by headphone profile, and **Importa ZIP** to restore them through the Android file picker. An import creates separate profiles and keeps existing tests. Empty tests and deleted tests are skipped on export. ZIP backups contain readable-by-the-app test data and are separate from CSV exports, which are intended for spreadsheets.

## Build

Use JDK 17 or newer, Android SDK Platform 36, Android SDK Build Tools 35.0.0, and the `zip` command.

```sh
export ANDROID_HOME="/path/to/android-sdk"
./build.sh
```

The script builds `build/hearcheck-unsigned.apk` and runs the local signal and archive checks. Sign the APK with your own Android signing key before installing it via ADB. Updating an existing installation requires the key that signed that installation.

The app requires Android 6.0 or later. The current in-app interface is in Italian.
