# Testing checklist

What still needs checking on the real phone (Pixel 8) and XREAL 1S glasses. Last updated 2027-01-01.

Tick a box when it works. If it doesn't, write down what you saw, where you were and the time.

## Still to check

### HUD only
- [ ] Turn the HUD on. **Expect:** compass, minimap and status only, with no browser window.
- [ ] Play sound in a web page, then turn the HUD on. **Expect:** the sound stops.
- [ ] Turn the HUD off. **Expect:** your windows come back where they were. A video stays paused.
- [ ] Look at the top left corner. **Expect:** the clock, with walking directions under it during a walk.

### Keyboard on the glasses (HUD off)
- [ ] Click a text field with the cursor. **Expect:** a keyboard at the bottom, with the field still visible above it.
- [ ] Type a search with capitals, accents and symbols, then Enter. **Expect:** the right text, then the results page without the keyboard.
- [ ] Hold on the first letter of a word until it turns orange, slide through the other letters and lift. **Expect:** the word, and up to four words to choose from above the keys. *Note words it often gets wrong.*
- [ ] Click EN/PL at the top left of the keyboard and swipe a Polish word. **Expect:** the word with its accents.
- [ ] Hold a finger still on the trackpad with the cursor on ⌫. **Expect:** it keeps deleting until you lift or move the finger.
- [ ] Click an empty part of the page, or the down arrow. **Expect:** the keyboard closes.
- [ ] Try the sites you use most. *Note any field where the keyboard doesn't open.*

### Head gestures (HUD off)
- [ ] Open a link, then turn your head quickly left and straight back. **Expect:** "← Back" and the previous page.
- [ ] Then turn your head quickly right and straight back. **Expect:** "Forward →" and the later page.
- [ ] Nod twice and hold still. **Expect:** "Home" and Google. One nod, or three, does nothing.
- [ ] Turn Gestures off and on. **Expect:** the glasses show how to make the gestures for 10 seconds.
- [ ] Look around normally for a few minutes, also at a window on the left. **Expect:** it never goes back by itself. *Note what you did if it does.*

### Sky (HUD on, clear night)
- [ ] Turn Sky on and look at a bright star you know. **Expect:** a circle with its name near it. *Note how far off it is, in finger widths at arm's length.*
- [ ] Drag on the phone until the circle fits. **Expect:** other stars fit too, and stay in place when you move your head.

- [ ] Find a planet or the Moon. **Expect:** an orange circle on the planet, a white one on the Moon.
- [ ] Look up and around. **Expect:** rings and lines like the inside of a dome, still fitting the real sky. *Note if the lines are too bright or too faint.*

### Curved windows (HUD off)
- [ ] Look at a window and move the Curve slider. **Expect:** its sides bend towards you, and the far left is flat. *Note the setting you like.*
- [ ] Turn Tracking on with three curved windows and turn your head. **Expect:** they move as smoothly as before. *Note any stutter or phone heat.*
- [ ] Click links and keys near the edges. **Expect:** the click lands where the cursor is.
- [ ] Play a video in a curved window. **Expect:** it bends too and plays smoothly.

### Curved HUD (HUD on)
- [ ] Move the HUD curve slider. **Expect:** the whole HUD bends, minimap too; the stars don't move. *Note the setting you like, and whether the corners are readable.*

### Places nearby (HUD on, outdoors)
- [ ] Turn Places nearby on. **Expect:** pink arrows under the compass with names and distances, and the number found on the phone.
- [ ] Turn towards a place you can see. **Expect:** its arrow moves to the middle of the compass.
- [ ] Walk 200 m. **Expect:** distances change and new places appear.

- [ ] Slide on the phone's place area. **Expect:** the yellow highlight moves between places on the glasses, left and right as you slide.
- [ ] Tap. **Expect:** walking directions to the yellow place start. *Note if it is hard to do without looking at the phone.*
- [ ] Highlight a place and double tap. **Expect:** it disappears and stays away, and no walk starts.
- [ ] While walking to a place, with nothing highlighted, double tap. **Expect:** the directions stop.

### Music (HUD on)
- [ ] Tap Show and control music, turn the access on, and play a song. **Expect:** title and artist to the right of the stats. *Note if the right edge is cut off.*
- [ ] Slide on the blank pad on the phone. **Expect:** a faint dot moves on the glasses, and disappears 8 seconds after the last touch. *Note if it is too faint or too fast.*
- [ ] Move the dot to the music icon. **Expect:** five buttons open under it, and close when the dot leaves.
- [ ] Press each button with a tap. **Expect:** previous (some players restart the song first), pause or play, next, quieter, louder.
- [ ] Pause. **Expect:** a grey music icon stays, and play works from there.

### Browser
- [ ] Clear the address box and tap Go. **Expect:** Google opens.

### Health
- [ ] Look at the stats box. **Expect:** all of it is visible, and the icons line up with the left edge of the minimap.
- [ ] Look at the heart icon. **Expect:** the latest reading from the last 24 hours, in grey if it is over 30 minutes old, or "--" if there is none.
- [ ] Look at the walking icon. **Expect:** about the same as today's steps in Health Connect.

### Walking directions (use a short walk you know)
- [ ] Search for a place by name. **Expect:** the right place, or a list to choose from if there are several matches.
- [ ] Start walking. **Expect:** the green marker points along the street you should take.
- [ ] Turn your head. **Expect:** the markers slide along the compass and keep pointing at the same real places.
- [ ] Reach a turn. **Expect:** the distance counts down, and the panel changes to the next turn just after the corner. *Note if it changes too early or too late.*
- [ ] Look at the minimap. **Expect:** the purple line follows the real paths, and the arrow stays near it.
- [ ] Leave the route by more than about 50 m and keep walking. **Expect:** a new route within a few steps.
- [ ] Arrive. **Expect:** "You have arrived" near the destination.
- [ ] Walk for 15 minutes or more. *Note the battery used, phone heat and any freezing.*
- [ ] Check the view outdoors. *Note if the panel blocks too much or is hard to read in daylight.*

## Confirmed on the glasses
- Head tracking
- Several windows at once, moving smoothly
- Compass direction and minimap position
- Dimming stopped after turning off the glasses' own Auto Transparency

## Tested only in the emulator
Simulated head movement and made-up positions in central Warsaw:
- HUD without browser windows, and windows returning when it is off
- Route, next turn, compass markers and route line
- New route after leaving the old one, and arrival
- Search by name with one match, and "Too far to walk"
- Lost internet: shows a message, then recovers
- Location use stops when the HUD is off
- Keyboard: opens for page fields and fields in embedded frames, types, hides and submits

## Automatic tests
52 tests cover head tracking, compass, the curved HUD, places nearby, music buttons, motion data, windows, route following, the keyboard, swiped words, head gestures and star positions. Run them with `gradlew testDebugUnitTest` after setting `JAVA_HOME` and `GRADLE_USER_HOME` as in `build.cmd`.
