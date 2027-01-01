# Virtual Screen for XREAL 1S

Apps that turn XREAL 1S glasses into a virtual screen and HUD.

- `Android/`: the working app (Kotlin, Android Views, Gradle). Architecture: "How it works" in `Android/README.md`.
- `Windows/`: first version (C#, .NET 10, WinForms, Direct3D 11 through Vortice). Shows captured monitors and windows; no HUD.
- `Linux/`: only a README. No language, framework or build is chosen yet, so ask before starting one. When one is, add its setup here.

The Android app can be built on Windows or Linux.

## Android app: requirements

- JDK 17
- Android SDK: `platform-tools`, `platforms;android-36`, `build-tools;35.0.0`
- Gradle and Kotlin need no install; the wrapper in `Android/` downloads them

## Setup on Windows (PowerShell)

On the main development PC everything is already in `D:\AndroidDev` and not on PATH. Set this in each new shell:

```powershell
$env:JAVA_HOME = 'D:\AndroidDev\jdk17'
$env:GRADLE_USER_HOME = 'D:\AndroidDev\gradle-home'
$env:ANDROID_HOME = 'D:\AndroidDev\sdk'
$env:ANDROID_AVD_HOME = 'D:\AndroidDev\avd'
$env:Path = "$env:ANDROID_HOME\platform-tools;$env:ANDROID_HOME\emulator;$env:Path"
```

On another PC:

1. Install JDK 17, for example `winget install EclipseAdoptium.Temurin.17.JDK`.
2. Download "Command line tools only" from https://developer.android.com/studio and unpack so that `sdkmanager.bat` is in `<sdk>\cmdline-tools\latest\bin`.
3. Set `JAVA_HOME` and `ANDROID_HOME` to your own folders, then:

   ```powershell
   & "$env:ANDROID_HOME\cmdline-tools\latest\bin\sdkmanager.bat" "platform-tools" "platforms;android-36" "build-tools;35.0.0"
   ```

If Java downloads fail with certificate errors, an antivirus (AVG does this) may be re-signing HTTPS. Make Java use the Windows certificate store by adding this to `gradle.properties` in `GRADLE_USER_HOME` (default `%USERPROFILE%\.gradle`), not to the one in the repository:

```properties
systemProp.javax.net.ssl.trustStoreType=Windows-ROOT
systemProp.javax.net.ssl.trustStore=NUL
```

## Setup on Linux (bash)

Not yet tried with this project. Commands are for Debian/Ubuntu.

1. Install the JDK, and the udev rules that let `adb` reach a phone:

   ```sh
   sudo apt install openjdk-17-jdk unzip android-sdk-platform-tools-common
   ```

   If your release has no `openjdk-17-jdk`, use Temurin 17 from https://adoptium.net.
2. Download "Command line tools only" from https://developer.android.com/studio and unpack so that `sdkmanager` is in `~/Android/Sdk/cmdline-tools/latest/bin`.
3. Add to `~/.bashrc`, then open a new shell:

   ```sh
   export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64   # adjust for your JDK
   export ANDROID_HOME="$HOME/Android/Sdk"
   export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
   ```
4. Install the SDK packages:

   ```sh
   sdkmanager "platform-tools" "platforms;android-36" "build-tools;35.0.0"
   ```

If `adb devices` shows "no permissions", add yourself to the `plugdev` group and log in again.

## Build and test

Run in `Android/`. On Windows use `.\gradlew.bat` instead of `./gradlew`.

```sh
./gradlew assembleDebug                                # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest                            # all unit tests
./gradlew testDebugUnitTest --tests "*.CurveTest"      # one class
./gradlew installDebug                                 # needs a phone with USB debugging, or an emulator
```

- If the SDK is not found, set `ANDROID_HOME` or put `sdk.dir=/path/to/sdk` in `Android/local.properties` (not committed).
- Windows shortcut: `build.cmd` or `build.cmd install`. It sets the `D:\AndroidDev` JDK and Gradle paths itself.
- Some tests use motion recordings from `Android/recordings/` (not committed) and skip those checks without them.

## Emulator without glasses

The main PC has an emulator called `px9`. To create one elsewhere:

```sh
sdkmanager "emulator" "system-images;android-36;google_apis;x86_64"
avdmanager create avd -n px9 -k "system-images;android-36;google_apis;x86_64"
```

On Windows both tools are `.bat` files in `cmdline-tools\latest\bin`. Linux needs KVM for usable speed.

Start it and simulate the glasses as a second display:

```sh
emulator -avd px9
adb shell settings put global overlay_display_devices 1920x1200/240
adb shell settings delete global overlay_display_devices      # remove it again
```

## Windows app

Needs the .NET 10 SDK. On the main PC it is in `D:\WindowsDev\dotnet`, not on PATH; `Windows\build.cmd` finds it there, or uses your own.

```powershell
.\build.cmd         # run in Windows\; creates dist\VirtualScreen.exe
.\build.cmd test    # all tests; one opens a small window and needs a graphics card
```

- Close the app before building, or its exe cannot be replaced.
- Head tracking uses the same method and constants as `HeadTracking.kt`. Change both together.
- The glasses can be tested directly on the main PC. They must be an extended display, not a duplicate.

## Things to know

- Use only one window (`Presentation`) on the glasses and draw everything in it. Android 17 refuses a second one; the Android 16 emulator does not show this problem.
- The phone has one USB-C port, so it cannot be connected to the glasses and the computer at once.
- Display, head tracking and outdoor features need a check on the real glasses. Add such checks to `Android/TESTING.md`.
- Keep `gradlew` with LF line endings and executable, or it will not run on Linux.
