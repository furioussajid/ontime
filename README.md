# OnTime

OnTime is an Android app that shows how much **screen-on time** you get from your battery. It leaves out idle and charging time, tracks how fast the battery drops, and estimates battery health.

**[Download the latest APK](https://github.com/furioussajid/ontime/releases/latest)** (Android 9 or later)

| Now | Apps | Charge | Health | Dark theme |
|---|---|---|---|---|
| ![Screen-on time and drop speed](docs/screenshots/now.png) | ![Battery drain by app](docs/screenshots/apps.png) | ![Charge alarm and apps used while charging](docs/screenshots/charge.png) | ![Battery health, capacity test and trend graph](docs/screenshots/health.png) | ![Main screen in the dark theme](docs/screenshots/now-dark.png) |

*Screenshots show sample data.*

## Features

- **Screen-on time per charge.** Counting starts when you unplug at 100%, or from any level when you tap the button. It pauses while the phone is plugged in.
- **Drop speed and time left**, with screen-on and screen-off drain shown separately.
- **Drain by app**, for the current session or the last 7 days.
- **Battery health**, with estimated capacity, charge cycles, temperature and voltage.
- **Capacity test.** Turn it on and charge as usual. After three charges from 20% or lower to 100%, you get a report.
- **Health over time**, as a graph.
- **What wears your battery**, an estimate for each app from the charge it used and the heat, with a report every five sessions.
- **Charging tools:** an alarm at the level you choose, the real speed of each charger, and the apps that heat the battery while it charges.
- **Drain while you sleep**, for any rest of four hours or more with the screen off.
- **History** of past sessions, with screen-on, screen-off and total time.
- **CSV export** of all your data. OnTime cannot import it again.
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

**vivo and iQOO phones** freeze background apps by default. Open OnTime's app info, then **Battery life > Background power consumption management**, and choose **High background power usage**. Without this, OnTime catches up on screen time when you open it, but it can miss a full charge, and the charge alarm and capacity test will not work.

## Accuracy

- **App drain is an estimate.** Each drop is shared between the apps that were on screen, by time. Android does not let apps read what other apps use in the background.
- **Health is most accurate after a full charge.** Before that, OnTime shows a rough estimate from the current level. Some phones do not report the data it needs.
- **Every battery app reads the same chip inside the phone.** The capacity test reduces errors by comparing two methods over three charges, but it cannot correct a chip that is wrong. Only a service centre can check that independently.
- **Wear by app is an estimate.** Phones do not measure health loss for each app.
- **Charger speed is the power that reaches the battery**, so it is lower than the number printed on the charger.
- **OnTime's own cycle count** starts when you install it. The phone's own count is also shown on Android 14 or later, if the phone reports it.

## Privacy

OnTime does not request internet access. All data stays on the phone.

## Build

You need JDK 17 or later and the Android SDK with platform 36.1.

```
./gradlew testDebugUnitTest assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. It is signed with your local debug key, so it cannot update a copy installed from Releases. Uninstall that copy first, which also deletes its history.

## Test against vivo's background rules

The scripts in `lab` run the release APK in an Android 15 emulator that freezes OnTime the way a vivo phone does, with a battery that can be set to any state. They need Git Bash on Windows, Python with Pillow, and a rooted `google_apis` system image. The upgrade test also needs the 1.1 APK, saved as `OnTime-1.1.apk` in the lab folder. Set `LAB` to the folder that holds the image.

```
lab/lab.sh start
lab/all.sh app/build/outputs/apk/release/app-release.apk
lab/lab.sh stop
```

## How it works

A foreground service listens for screen, battery and charger events, and checks once a minute while the phone is already awake. It uses no wake locks. Screen time comes from Android's own screen log, so late or missing events do not affect it.

| Folder | Contents |
|---|---|
| `core` | Counting rules and estimates in plain Kotlin, covered by unit tests |
| `data` | SQLite storage, saved state and Android usage history |
| `service` | Tracking service and notifications |
| `ui` | Jetpack Compose screens |

Changes in each version are listed in [CHANGELOG.md](CHANGELOG.md).
