# Changelog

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
