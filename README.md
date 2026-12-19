# Never Ever Give Up Alarm

Standalone Android alarm app (`com.vishwa.neverup`) designed to require physical GPS-tracked walking or running before the alarm can be dismissed (with a 50-word Emergency flow when unwell or unsafe).

## Core Features
- **Alarm Reliability (Android 8–14+):** Schedules with `AlarmManager.setAlarmClock`, holds a bounded `WakeLock` across `AlarmReceiver` -> `RingService`, handles `BOOT_COMPLETED` / time / timezone / exact-alarm permission changes, uses `USAGE_ALARM` audio + vibration + `ToneGenerator` fallback, and degrades safely on Android 14 when `ACCESS_BACKGROUND_LOCATION` is not yet granted.
- **Distance Alarm Mode (1–10 km):** Displays Target, Travelled, and Remaining distance in km. Validated GPS path tracker (`GpsDistanceTracker`) rejects poor accuracy, stale fixes, teleport jumps, and stationary drift while preserving legitimate turn-arounds and surviving timeouts/reboots without resetting progress.
- **Initial 100 m Silence & Pluggable ETA:** Silences sound once after 100 m of valid movement and starts the completion timer using `RouteEtaProvider` (`OsrmRouteEtaProvider` using OpenStreetMap/FOSSGIS `routed-foot` with automatic `12 min/km` walk / `6 min/km` run fallback) plus a configurable 3 or 4 minute buffer (default 4 min).
- **Saved Location Mode (up to 5 places):** Save places using an active high-accuracy GPS fix or by tapping on OpenStreetMap, view route distance/ETA previews, and dismiss after 3 consecutive accurate fixes within 20 m (`ArrivalDetector`).
- **OpenStreetMap & History:** Live route polyline, destination marker + 20 m arrival circle, OSM attribution (`© OpenStreetMap contributors`), 50-word Emergency challenge (`EmergencyChallengeEvaluator`), and local session history (`HistoryRepository`).

## Build & Verify
```bash
gradle testDebugUnitTest
gradle lintDebug
gradle assembleDebug
```
Debug APKs are automatically built and uploaded as workflow artifacts by GitHub Actions (`.github/workflows/build.yml`).
