# HackSync

Android 10+ display for setting watches and clocks to UTC-derived local time.

<p>
  <img src="docs/set.png" width="200" alt="Set tab: a seconds dial with a countdown, the time, and each NTP server's offset">
  <img src="docs/gnss.png" width="200" alt="Set tab on GNSS: the signal strength of each satellite, by constellation">
  <img src="docs/pips.png" width="200" alt="Set tab with sound on, four seconds before the minute">
  <img src="docs/check.png" width="200" alt="Check tab: a watch measured 2.969 s fast over 12 taps">
</p>

Left to right: setting a watch on NTP and on GNSS, the last seconds before the
minute with sound on, and checking a watch.

## Build

    ./gradlew testDebugUnitTest assembleDebug

Needs JDK 17 and an Android SDK. Without one, push to GitHub: the `apk`
workflow uploads `app-debug.apk` as an artifact.

## Release

Raise `versionCode` and `versionName` in `app/build.gradle`, commit, then push a
matching tag:

    git tag v0.1.0 && git push origin v0.1.0

The `release` workflow builds a signed APK and publishes it as a GitHub release.
It reads the signing key from two repository secrets: `KEYSTORE_BASE64`, a
base64 PKCS12 keystore holding a key named `hacksync`, and `KEYSTORE_PASSWORD`.

## Set a watch

Use the Set tab.

1. Wait for a source with a small error. GNSS needs open sky and precise location.
2. Stop the second hand at 12 and set the hands to the time shown.
3. Release as the sweep reaches 12. With sound on, pips at 55-59 lead into a
   long tone whose *start* is the minute. Use the phone speaker, not Bluetooth.

## Check a watch

Use the Check tab. It shows no running time and mutes the pips, so only the
watch guides your taps.

Tap as the second hand crosses 12, then at any five-second markers. The app
shows the mean offset (positive is fast) and its standard error, on a dial
running from -30 to +30 s with zero at the top. It covers seconds only, and any constant bias in your tapping remains in the mean.
The time source's own error is listed below it and is not part of the standard error.

## How it works

- Time is UTC anchored to `elapsedRealtimeNanos()`; the phone's wall clock is
  only shown for comparison.
- NTP: four servers, lowest-delay sample of each, majority selection.
- GNSS: `GnssClock` where the chipset timestamps it, otherwise location fixes.
- The source with the smaller error wins, unless the two contradict each other,
  in which case NTP does. Errors grow by 30 ppm between observations.
- On GNSS, the Set tab plots each satellite's signal strength (C/N0) by
  constellation. Green satellites are in the fix; white ones are only tracked.
- The plot follows the source in use until you tap it to swap between the two. With
  GNSS in use, the NTP plot shows the servers' offsets from GNSS.
- On NTP, the Set tab plots each server's offset from the estimate in use, with its
  error bound. Red marks a server whose bound does not overlap that estimate.
- Frames show their expected presentation time (Android 13+; estimated earlier).
- Tones are placed using `AudioTrack` presentation timestamps.

## License

[MIT](LICENSE)
