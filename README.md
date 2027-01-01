# Virtual Screen for XREAL 1S

Apps that turn XREAL 1S glasses into a virtual screen and a game-style heads-up display (HUD).

| Folder | Status |
|---|---|
| [Android](Android/) | Working app, in active development |
| [Windows](Windows/) | First version: your monitors and windows as screens around you |
| [Linux](Linux/) | Nothing here yet |

## What the Android app does

The phone connects to the glasses by USB-C. Its screen becomes the trackpad and control panel.

**Virtual screen**
- Several browser or video windows that stay in place around you while you turn your head
- Sliders for each window's size, position (left/right and up/down) and curve
- On-screen keyboard with swipe typing in English and Polish
- Head gestures: quick turn left for Back, quick turn right for Forward, two nods for Home

**HUD**
- Clock, compass and Google minimap
- Heart rate and steps from Health Connect, and the phone's battery
- Walking directions with the next turn, and markers on the compass
- Places within 500 m, which you can choose from the phone and walk to
- Title and artist of the music that is playing
- Night sky: names of stars, planets, the Moon and constellations, drawn over the real ones
- Slider for the curve, from flat to strongly bent, as if the HUD were on the inside of a round screen

See [Android/README.md](Android/README.md) for how to build and use it.

## Screenshots

What the glasses show. Black is see-through on the glasses, so you see the real world there. The pictures are from an emulator, with a made-up position in central Warsaw.

**Walking directions:** next turn on the left, route on the minimap, destination in yellow

![HUD with a turn arrow, compass, places nearby and a minimap with the route](docs/hud-walking.png)

**Places nearby:** the yellow one is chosen from the phone

![HUD with six places under the compass, one of them highlighted](docs/hud-places.png)

**Night sky**

![Names of stars and the Moon, with the constellations Gemini and Orion sketched](docs/hud-sky.png)

**Browser windows** side by side

![Two browser windows standing at an angle next to each other](docs/windows.png)

## Note

This is a personal project. It is not made or supported by XREAL.

## License

The code is under the [MIT License](LICENSE). The word lists, star data and icons keep their own licenses, listed in the [credits](Android/README.md#credits).
