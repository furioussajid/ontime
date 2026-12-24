# OnTime

OnTime is an Android app that shows how much **screen-on time** you get from your battery. It leaves out idle and charging time, tracks how fast the battery drops, and estimates battery health.

**[Download the latest APK](https://github.com/furioussajid/ontime/releases/latest)** (Android 9 or later)

| Now | Apps | Health | Dark theme |
|---|---|---|---|
| ![Screen-on time and drop speed](docs/screenshots/now.png) | ![Battery drain by app](docs/screenshots/apps.png) | ![Battery health and tips](docs/screenshots/health.png) | ![Main screen in the dark theme](docs/screenshots/now-dark.png) |

*Screenshots show sample data.*

## Features

- **Screen-on time per charge.** Counting starts when you unplug at 100%, or from any level when you tap the button. It pauses while the phone is plugged in.
- **Drop speed and time left**, with screen-on and screen-off drain shown separately.
- **Drain by app**, for the current session or the last 7 days.
- **Battery health**, with estimated capacity, charge cycles, temperature and voltage.
- **History** of past sessions.
- **Alerts** for overheating and unusually fast drain.
- **Tips** based on how you charge.

## Install

1. Download the APK from [Releases](https://github.com/furioussajid/ontime/releases/latest) and open it on your phone. Allow installs from that source if asked.
2. Open OnTime and go through **Finish setting up**.
3. In **Health**, enter your battery's original capacity from the phone's specifications.

| Permission | Why it is needed |
|---|---|
| Usage access | Shows drain by app and recovers screen time if tracking was interrupted |
| Run in background | Stops Android from ending the count |
| Notifications | Shows the running time and alerts |
| Autostart (vivo, Xiaomi, Oppo and similar) | Lets counting resume after a restart |

## Accuracy

- **App drain is an estimate.** Each drop is shared between the apps that were on screen, by time. Android does not let apps read what other apps use in the background.
- **Health needs charging data.** The first figure appears after a charge of at least 20%, and it settles after several charges. Some phones do not report the data it needs.
- **OnTime's own cycle count** starts when you install it. The phone's own count is also shown on Android 14 or later, if the phone reports it.

## Privacy

OnTime does not request internet access. All data stays on the phone.

## Build

You need JDK 17 or later and the Android SDK with platform 36.1.

```
./gradlew testDebugUnitTest assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. It is signed with your local debug key, so it cannot update a copy installed from Releases. Uninstall that copy first, which also deletes its history.

## How it works

A foreground service listens for screen, battery and charger events. It uses no timers or wake locks.

| Folder | Contents |
|---|---|
| `core` | Counting rules and estimates in plain Kotlin, covered by unit tests |
| `data` | SQLite storage, saved state and Android usage history |
| `service` | Tracking service and notifications |
| `ui` | Jetpack Compose screens |

Changes in each version are listed in [CHANGELOG.md](CHANGELOG.md).
