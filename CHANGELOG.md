# Changelog

## 1.2 (2026-12-26)

- Added a capacity test: turn it on, charge as usual, and get a report after three full charges.
- Added a Charge screen with a charge alarm, a charger speed check, and the apps that heat the battery while charging.
- Added a graph of battery health over time.
- Added a report on which apps wear the battery most, after every five sessions.
- Added battery drain while you sleep.
- Added CSV export.
- Sessions now show screen-on, screen-off and total time.
- Health now compares two ways of measuring capacity and shows the margin of error.

## 1.1 (2026-12-26)

- Fixed screen-off time being counted as screen-on time on phones that freeze background apps. Screen time now comes from Android's own log.
- The current session is corrected automatically after updating.
- Fixed battery health staying at "Not measured yet" after a full charge. Capacity is now read at 100%, with a rough estimate before that.
- The notification no longer keeps counting while the screen is off.
- OnTime now warns you when the phone pauses it, and shows which setting to change.

## 1.0 (2026-12-25)

First release.

- Screen-on time per charge, started by unplugging at 100% or by hand from any level
- Drop speed and time left, with the screen on and off
- Estimated battery drain by app
- Battery health, charge cycles, temperature and voltage
- Session history
- Alerts for overheating and fast drain
- Light and dark themes
