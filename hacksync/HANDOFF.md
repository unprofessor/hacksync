# Handoff

Read README.md first for what the app does and how.

## Goal

A display-only Android app for setting mechanical watches and clocks as
precisely as is reasonable. It never sets the system clock.

## State

- `./gradlew testDebugUnitTest assembleDebug lintDebug` passes with JDK 17,
  AGP 8.7.3, Gradle 8.11.1, platform 35 and build-tools 34.0.0: 10 unit tests,
  no lint errors.
- The NTP query and server selection work against the four real servers from a
  desktop JVM.
- NOT done: any run on a device or emulator, any look at the UI, a run of the
  GitHub workflow.

## Next steps

1. Install with `adb install -r app/build/outputs/apk/debug/app-debug.apk` and
   work through the list below.
2. Ask before creating a remote or pushing. GitHub reads workflows only from
   the repository root, so `.github` must sit there for `apk` to run.

## Check on the phone

- NTP appears within seconds; its error is plausible (roughly 5-50 ms).
- GNSS outdoors: does it say "GNSS" (chipset-stamped clock) or "GNSS fix"?
  "GNSS - NTP" should be within the two errors. Whole seconds off suggests the
  leap-second fallback (18) in `GnssSource`.
- Pips and the sweep reach the minute together, on the phone speaker.
- Text fits; the sweep is smooth; sound toggling and pause/resume work.

## Decisions to keep

- Time is anchored to `elapsedRealtimeNanos()`, never the wall clock.
- No runtime dependencies. Java, because only javac was available to check it;
  a Kotlin port is fine if the owner wants one.
- No Google NTP servers: they smear leap seconds and the others do not.
- NTP wins when GNSS contradicts it.
