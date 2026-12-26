# Cue Four

Cue Four is a native Android lighting controller and local simulator for a movie necklace prop. It supports live microphone, recorded audio, text rhythm, and manual cues. The Android screen provides an LED preview, level controls, and blackout.

![Cue Four Android app](docs/cue-four-android.png)

## Build the app

Open `android` in Android Studio with Android SDK 36 and JDK 17 or 21. From `android`, run `./gradlew assembleDebug testDebugUnitTest` or `gradlew.bat assembleDebug testDebugUnitTest` on Windows. Local preview and the virtual ESP32 work without Bluetooth pairing. In Recorded mode, import a local audio file or record a new cue.

## Pair a physical prop

Set a new private, 64-character hexadecimal `CUE_FOUR_PAIRING_KEY` in the build environment. Copy `firmware/arduino/CueFourBLE/pair.example.h` to `pair.h` and set the firmware to the same key before building and flashing it. Keep the key, header, and paired APK private. The APK generated with a key contains that key.

The example firmware targets an ESP32-C3 and uses the Arduino ESP32 core. Verify your assembled wiring and power supply before connecting an LED load.
