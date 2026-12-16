# PD Cam PRO

Native Android Camera2 starter project for the Infinix X688B / Android 11.

## Build

Requires JDK 17, Android SDK Platform 35, Android Build Tools, and Gradle 8.9+.

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

For a release APK use `gradle assembleRelease`. The default release build is unsigned; sign it before distribution.

## Current implementation

- Camera2 preview and front/back switching
- Photo capture saved to `DCIM/PD Cam PRO`
- Pro toggle with ISO, shutter speed, and manual focus controls
- White balance presets and flash toggle
- Video recording to the app's Movies directory
- Device capability checks for manual sensor controls

Not yet implemented: RAW/DNG, computational HDR, optical/electronic stabilization, focus peaking, histogram, burst capture, timer, and advanced video manual controls. Availability of camera features depends on the device's Camera2 characteristics.
