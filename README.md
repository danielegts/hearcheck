# HearCheck

HearCheck is an Android hearing test that plays repeating tones to one ear at a time. It covers 24 selectable frequencies from 20 Hz to 18 kHz. Tests are saved by headphone profile. The chart connects measured points for each ear and can overlay earlier tests from the same profile. Open the test manager to show, open, or delete past tests. Results can also be exported as CSV.

The results describe relative listening levels for a particular headphones-and-phone setup. The app is not clinically calibrated and does not estimate dB HL.

## Test archives

Use **Esporta ZIP** to back up all saved tests, grouped by headphone profile, and **Importa ZIP** to restore them through the Android file picker. An import creates separate profiles and keeps existing tests. Empty tests and deleted tests are skipped on export. ZIP backups contain readable-by-the-app test data and are separate from CSV exports, which are intended for spreadsheets.

## Sessions and comparisons

Use **Storico e confronti** to open past sessions, choose any saved session as the baseline, compare thresholds, plot right-minus-left asymmetry, and view one frequency over time for the current headphone profile. Sessions record their date and time, audio device when Android reports it, and optional symptoms, therapy, and measurement conditions. Historical files without dates are left undated until the user supplies the measurement date in the session notes.

CSV exports preserve the ten 1.16 columns in order and append UTC date/time, audio output, step size, and the three note fields. **Importa CSV** accepts older HearCheck 1.16 files and supports selecting several in the Android file picker. Users can opt to append imports to same-name profiles when they are sure the equipment is the same. The app also accepts ZIP archive version 1.

Comparison tables show the raw difference per matched ear and frequency. Summary statistics exclude no-response limits, audible-at-minimum limits, and pairs with unknown or mismatched volume, output, profile, or step size. The app checks the Android base media volume and the reported output against the baseline. The reported output name identifies a route; it does not prove that two headphones of the same model are the same physical unit.

The default **Compatible 1.16** mode keeps the same generator, player and gain path, 6 dB steps, and response procedure. A new session can opt into 2 dB steps before any responses are saved.

## Build

Use JDK 17 or newer, Android SDK Platform 36, Android SDK Build Tools 35.0.0, and the `zip` command.

```sh
export ANDROID_HOME="/path/to/android-sdk"
./build.sh
```

The script builds `build/hearcheck-unsigned.apk` and runs the local signal and archive checks. Sign the APK with your own Android signing key before installing it via ADB. Updating an existing installation requires the key that signed that installation.

The app requires Android 6.0 or later. The current in-app interface is in Italian.
