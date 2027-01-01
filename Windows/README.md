# Virtual Screen for Windows

Hangs your monitors and open windows around you on XREAL 1S glasses. They stay in place while you turn your head, and you keep using your normal mouse and keyboard.

## What you need

- XREAL 1S glasses. Other models have not been tried.
- A USB-C port with video output (DisplayPort)
- Windows 11, 64-bit. Windows 10 (2004 or later) should work, but has not been tried and draws a yellow border around what is shown.

## Use

1. Connect the glasses and open `VirtualScreen.exe`.
2. If the button says **Turn on glasses' display**, click it. Then click **Start on glasses**.
3. Look straight ahead and press Ctrl+Alt+Home to put the screens in front of you.
4. Click **Add screen** to add another monitor or an open window, up to six in all. Move, resize and curve each one with the sliders. At 0 the curve is flat, and in the middle every part of the screen is equally far from your eyes. If a screen seems to lean back, move **Tilt** to the right to bring its top edge closer.

| Shortcut | What it does |
|---|---|
| Ctrl+Alt+Home | Put the screens in front of you |
| Ctrl+Alt+Enter | Work in the screen you look at: brings its window to the front and the mouse to it |
| Ctrl+Alt+Page Up / Page Down | Make the screen you look at bigger or smaller |
| Ctrl+Alt+End | Hide or show everything, to see the room |

**Preview** shows the same picture in a window on your monitor. Drag in it to look around. It works without the glasses.

## Good to know

- Set the glasses' own screen mode to follow your head (not anchored), or both will try to hold the picture still.
- If the picture gets darker when you move your head, turn off Auto Transparency in the glasses' menu.
- The screens can slowly drift to one side. Ctrl+Alt+Home puts them back.
- A minimised window stops updating. Some browsers also pause a window that is completely covered by others.
- Films with copy protection show as black.
- While the app is showing on the glasses, the mouse cannot move onto their display, as you would not see it there.

The app reads head movement from the glasses over their USB connection (169.254.2.1). It does not use the internet. Your list of screens, with window titles, is saved in `%AppData%\VirtualScreen`.

## Build

You need the .NET 10 SDK. In this folder:

```bat
build.cmd        :: creates dist\VirtualScreen.exe, which runs without .NET installed
build.cmd test   :: runs the automatic tests
```

`build.cmd` uses the SDK in `D:\WindowsDev\dotnet` if it is there, otherwise your own. One of the tests briefly opens a small window and needs a graphics card.
