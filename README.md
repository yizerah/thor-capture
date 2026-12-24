# Thor Capture

Screenshots and screen recording for both screens of the AYN Thor and other dual-screen handhelds, started with button combos. Download the APK from [Releases](../../releases).

![Button combos for screenshots and recording](img/combos.png)

## Features

- Screenshot of both screens stacked in one picture, or of one screen
- Recording of one or both screens at up to 120 fps, with device sound, microphone, both or none ([how demanding is it?](docs/recording-performance.md))
- Your own button combos: press once, twice, three times or hold
- Choice of resolution and save folder
- Optionally writes the app and game information into each file, for [Thor Gallery](https://github.com/yizerah/thor-gallery)

## One picture from two screens

A screenshot of both screens comes out as one picture:

<p align="center">
  <img src="img/capture-example.png" alt="A capture of the home screen on top and the quick panel below" width="480">
</p>

> [!NOTE]
> To see dual-screen screenshots and recordings the way they looked on the device, use [Thor Gallery](https://github.com/yizerah/thor-gallery).
>
> Its Dual view shows the top half on your top screen and the bottom half on your bottom screen, even if the capture was made on a different dual-screen device with other screen sizes.

## Settings

| Screenshot settings | Recording settings |
|---|---|
| <img src="img/screenshot-settings.png" alt="Screenshot settings" width="375"> | <img src="img/recording-settings.png" alt="Recording settings" width="385"> |

## Requirements

Android 13 or later. Supported devices:

- **AYN Thor**
- **Retroid Pocket Duo** (beta)
- **Retroid Pocket Duo Lite** (beta)
- **Retroid Pocket Duo Lite Plus** (beta)
- **Anbernic RG DDS** (beta)
- **Anbernic RG DS** (beta)

Only the AYN Thor has been tested on real hardware. Thor Capture may not work properly on the Anbernic devices.

Recording and game names need the device's script service. On the AYN Thor, turn **Force SELinux** off. While it is off, any other installed app can use the same service to run commands as root, so install only apps you trust and turn it back on when you do not need it. Where neither this service nor root is available, as expected on the Anbernic devices, recording works through the [Shizuku](https://shizuku.rikka.app/download/) app.

## Setup

1. Download the APK from [Releases](../../releases) and install it.
2. Open the app and tap **Turn on** to enable its accessibility service.
3. Tap an action, choose how you will press it, then press the buttons you want.

## What it does with root and accessibility

- The accessibility service receives button presses and takes the screenshots. Which apps are on screen is read only at the moment of a capture.
- Through the script service it runs commands as root: turning the service on, recording the screens, finding which screen has the controller, showing touches while recording, switching the top screen to 120 Hz for a 120 fps recording, passing on presses of the AYN button that are not part of a combo, reading which game an emulator is running, and reading the system's warnings when a recording fails or you save a problem log.
- The app has no internet permission.

## Build

With JDK 17+ and the Android SDK (platform 35):

```sh
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Built with AndroidX and Jetpack Compose (Apache License 2.0), and the [Shizuku API](https://github.com/RikkaApps/Shizuku-API) (MIT License).
