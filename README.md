# Pova 6 Odong Odong

Brings the Tecno Pova 6's rear "Dynamic Light" LED bar back to life on AOSP / GSI ROMs
(and any ROM that dropped Tecno's light app). Needs **root** (KernelSU / Magisk).

Version **1.0.1**

<p align="center">
  <img src="docs/screenshot.jpg" alt="Pova 6 Odong Odong main screen in Loop mode, with the live light-bar preview" width="320">
</p>

## Features

- **Events:** light effects for notifications (optionally only with the screen off),
  incoming calls (loops while ringing) and charger connected.
- **Loop:** repeat any one animation (stock, built-in or your own).
- **Party mode:** mix everything, or your own playlist, optionally shuffled.
- **Music visualizer:** line visualizer that shoots out from the middle of the Y along
  both rows of every arm, plus smooth-grow, spectrum, bass/mid/treble, beat pulse and centre burst.
  Per-arm sound sources (volume, lows, low-mids, mids, highs, beats or a custom mix),
  sensitivity, smoothness, noise gate, reach. Keeps working with the screen off.
- **All 27 stock effects** (played by the phone's own `/vendor/bin/lighteffect`), with
  on-screen previews decoded from its effect tables.
- **Animation maker:** build your own animations from steps; share them as text.
- **Live preview** of the light bar in the app, mirroring the real LEDs.
- **Quick Settings tiles:** on/off and mode switching from the control centre.
- Liquid-glass UI based on the project's Figma design.

## Install

1. Install `PovaLights.apk`.
2. Open it and grant root when KernelSU / Magisk asks.
3. Turn on **Enabled**. The app grants itself notification access, audio capture and the
   other permissions it needs through root.
4. For the visualizer, allow the screen-capture prompt if it appears (it's used only to hear
   the phone's audio so the visualizer works with the screen off; nothing is recorded or saved).

## How it works

| Part | What it does |
| --- | --- |
| `/vendor/bin/lighteffect` | Tecno's own effect player, still on the vendor partition of a GSI. The app starts it with a 5-digit code `M L EE B` (mode, loop count, effect, brightness) for the stock effects. |
| `povaled` (in `assets/`) | Small static root helper that drives the AW20216 LED controller directly through `/dev/aw20216_i2c` (I2C address 0x20, page 4 PWM/scale buffer). The app streams frames to it for custom animations and the visualizer. |
| `LedService` | Foreground service: background mode + event overlays, visualizer, audio capture, screen-off handling. |
| `Geo` | The Y geometry (3 arms, double rows), taken from Stock 10's timing table. |
| `assets/stockfx.json` | Per-LED timelines of the stock effects, decoded from `lighteffect`, used for previews. |

## Building from source

Builds with plain Android SDK tools: no Gradle, no Android Studio needed.

### Requirements

- Linux or macOS (Windows works under WSL)
- JDK 17 or newer (`javac`, `keytool`)
- Android SDK command-line tools with:
  ```
  sdkmanager "platforms;android-34" "build-tools;35.0.0"
  ```
- `zip`
- For the LED helper: [Zig](https://ziglang.org) (easiest: `pip install ziglang`) **or** the Android NDK

### 1. LED helper (`povaled`)

Source is in `povaled_src/`. Build a static arm64 binary and put it in `assets/`:

```bash
# with Zig
python3 -m ziglang cc -target aarch64-linux-musl -static -O2 -s \
    -o assets/povaled povaled_src/povaled.c

# or with the NDK
$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang \
    -O2 -static -o assets/povaled povaled_src/povaled.c
```

`assets/povaled` is already included in the source package, so you can skip this step
unless you change the helper.

### 2. App

```bash
export ANDROID_HOME=~/Android/Sdk      # where your SDK is
./build.sh
```

The signed APK is written to `PovaLights.apk`.

Options (environment variables):

| Variable | Default | Meaning |
| --- | --- | --- |
| `ANDROID_HOME` | `~/Android/Sdk` | SDK location |
| `BUILD_TOOLS` | `35.0.0` | build-tools version |
| `PLATFORM` | `android-34` | compile platform |
| `KEYSTORE` | `debug.keystore` | signing keystore (created automatically if missing) |
| `KS_PASS` / `KEY_PASS` | `android` | keystore passwords |

To install updates over an existing install, keep signing with the **same keystore**.

## Testing the hardware from a terminal

```bash
su
/data/data/com.povalights/files/povaled-<versionCode> all 255   # every LED on
/data/data/com.povalights/files/povaled-<versionCode> sweep 80  # one LED at a time, in order
/data/data/com.povalights/files/povaled-<versionCode> off
/vendor/bin/lighteffect 11109                                   # stock effect 10
```

## Project layout

```
AndroidManifest.xml
build.sh                 build script
docs/screenshot.jpg      screenshot used in this README
res/                     icons, tile icon
assets/povaled           LED helper binary (arm64)
assets/stockfx.json      decoded stock effect timelines
povaled_src/             helper source + LED map
src/com/povalights/
  MainActivity.java      main screen (Figma liquid-glass design)
  Glass.java             glass UI components (cards, switches, sliders, buttons)
  AdvancedActivity.java  "More settings" screen
  AnimEditorActivity.java  animation maker
  LedService.java        LED engine service
  MusicViz.java          visualizer analysis + drawing
  AudioTap.java          screen-off audio capture + FFT
  Patterns.java          built-in animations
  UserAnim.java          user animations
  StockFx.java           stock effect previews
  LedPreviewView.java    on-screen light bar
  Geo.java, Fx.java, Root.java, Learned.java, Tiles.java, NotifListener.java, BootReceiver.java
```

## Notes

- Tested target: Tecno Pova 6 (LI7, MT6789) on InfinityX 2.9 Android 15 GSI with KernelSU.
- Only for the Pova 6's AW20216 light bar; other phones will not work.
- Brightness slider sets the LED current. Stock firmware uses about 19–26; go higher with care.
