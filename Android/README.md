# Virtual Screen for Android

Shows browser windows, videos or a HUD on XREAL 1S glasses connected to a phone. [What it does](../README.md#what-the-android-app-does).

## What you need

- XREAL 1S glasses
- A phone with Android 12 or later and video output over USB-C. Curved windows and the curved HUD need Android 13.
- To build: JDK 17 and the Android SDK (platform 36)

Developed with a Pixel 8 on Android 17. Other phones and other XREAL models have not been tried.

## Build and install

1. Tell Gradle where the Android SDK is: set `ANDROID_HOME`, or create `local.properties` here with `sdk.dir=/path/to/sdk`.
2. Turn on USB debugging on the phone and connect it to the computer.
3. In this folder, run:

   ```sh
   ./gradlew installDebug        # Windows: gradlew.bat installDebug
   ```

`build.cmd` and `build.cmd install` do the same on Windows. They use the JDK in `D:\AndroidDev\jdk17` if it is there, otherwise your own `JAVA_HOME`.

Run the automatic tests with `./gradlew testDebugUnitTest`. Things that can only be checked on the real glasses are listed in [TESTING.md](TESTING.md).

## Use

1. Connect the glasses to the phone and open **Virtual Screen**.
2. Use the dark area on the phone as a trackpad: one finger moves the cursor, a tap clicks, two fingers scroll.
3. Tap **Tracking** to keep the windows in place while you turn your head. The **Size**, **Left / right**, **Up / down** and **Curve** sliders adjust the selected window. In the middle of the Curve slider, every part of the window is equally far from your eyes.
4. Tap **HUD** to switch to the HUD. **Sky**, **Places nearby** and the **HUD curve** slider appear there. At the far left of the slider the HUD is flat; further right it bends more.
5. While **Places nearby** is on or a music player is open, a blank pad appears on the phone. Slide on it to move a faint dot on the glasses.
   - Places: move the dot to a name to highlight it. Tap to walk there, or double tap to remove it. Turn Places nearby off and on to bring removed places back.
   - Music: move the dot to the music icon to open the buttons for previous, play or pause, next and volume. Tap to press one.
   - With the dot on nothing, double tap stops walking.
6. To see and control music from other apps, tap **Show and control music** once to allow it.

If the picture gets darker when you move your head, turn off Auto Transparency in the glasses' own menu.

The compass can be several degrees off. If the star circles are beside the real stars, drag on the phone's Sky area to move them.

## Permissions and privacy

Everything except internet access is optional. The app has no account, ads or tracking.

| Used for | What it reads | Where it goes |
|---|---|---|
| Minimap | Location | Google Maps |
| Walking directions | Location, destination | The phone's address search (usually Google) and the OpenStreetMap route service run by FOSSGIS |
| Places nearby | Location, rounded to about 100 m | The OpenStreetMap search service overpass-api.de |
| Status | Latest heart rate, today's steps | Stays on the phone |
| Playing music | Title, artist and playback controls, through notification access | Stays on the phone |

Notification access is the only way Android lets an app see and control what other apps play. Notifications themselves are not read.

## How it works

- The app is written in Kotlin with Android Views. The glasses appear as a second display, and the app draws on it with one `Presentation` window.
- The glasses send motion data over a USB network connection (TCP `169.254.2.1:52998`). `MotionStream.kt` splits it into records, and `HeadTracking.kt` turns them into a head direction.
- `Hud.kt` draws the HUD. `Curve.kt` bends it with a shader, and `WindowCurve.kt` does the same for windows.
- `Sky.kt` and `Planets.kt` calculate where stars, planets and the Moon are. The tests compare them with [Astropy](https://www.astropy.org/).

Some tests also use a motion recording from real glasses. Recordings are not in this repository, so those checks are skipped. To make one, use **Diagnostics** in the app and put the files in `recordings/`.

## Credits

- Map data, routes and places: © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), ODbL
- Stars and constellations: [d3-celestial](https://github.com/ofrohn/d3-celestial), BSD license ([text](app/src/main/assets/sky-LICENSE.txt))
- Word lists: [FrequencyWords](https://github.com/hermitdave/FrequencyWords), CC BY-SA 4.0 ([text](app/src/main/assets/words/LICENSE.txt))
- Icons: Google Material icons, Apache License 2.0
- Planet positions: JPL's "Approximate Positions of the Planets"
