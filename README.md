# Flick

An Android home-screen widget that opens a gestural radial menu (marking menu, like Maya's).

<img src="docs/flick-menu.png" alt="Flick's radial menu: folders like AI, Browse, People, Ride, Log, Media, Work and Time around the centre, with their apps on the outer ring" width="420">

- Tap the widget, then **flick**: each straight stroke picks the item in that direction. A sharp
  turn after pointing at a folder goes into it, so one zigzag can go several levels deep. Only the
  trail and the item you're pointing at are drawn.
- **Hold still** to see the ring (novice mode); hold on a folder to open it.
- **Tap** instead of flicking to get the ring to tap on.

## Widgets as panels

A spot can hold any app's home-screen widget (e.g. Google Calendar's schedule): on an empty spot, tap **Widget** and pick
it. Flicking there opens the real widget as a panel over the screen; it scrolls, updates and opens things as it does on
the home screen. Tap outside to close. The first time, Android asks whether Flick may create widgets; tick its "always
allow" box to be asked once. (`HostedWidgets.kt`, `WidgetPanelActivity.kt`)

## What are you doing? (with Now)

With the Now app (com.jono.nowwidget) installed, Flick asks first: the first ring is Now's
"what are you doing?" (Up = the planned step, then Now's groups, Nothing right now, Add a note, and Something happened when there's a direction free),
then your apps, then an optional ring of five faces that closes by itself. One zigzag can
answer and open an app; every ring after the first opens where your first touch began. Tap
the centre of the first ring to skip to the apps. Without Now (or with the setting "Always
start with the Now wheel" off) Flick opens straight to the apps. The setting covers every way in: the
widget, a folder tapped on it (that folder comes after the answer), the touch spot and the lock screen pad. The ring comes from Now's
last broadcast, so opening never waits; both apps pin each other's signing certificate
(`Doing.kt`, `NowLink.kt`; the contract is `docs/FLICK.md` in the Now repo).

Now's 2×1 widget has a button that opens this ring too (`com.jono.flick.action.WHEEL`, only for
Now's certificate): in the middle of the screen's width, level with the button.

**Two touch spots** (Settings → Touch spot): Flick can draw two spots, one above the other, instead of
one. The top one opens Now's wheel and shows what's on; the bottom one goes straight to the apps. Hold
either to drag both; the space between them is a setting.

## Five zones

The floating touch spot is one button in five zones, and the zone a flick or tap starts in picks the ring: Media top
left, Feeling top right, Momma bottom left, Now bottom right, Apps in the middle. Each shows how it stands, as a small
pile of pictures with a few words (`Landscape.kt`, gathered by `SceneLoader.kt`):

- **Now**: the emoji of everything that's on, stacked; the people there as round pictures; how long, where, the next planned step.
- **Feeling**: the last one, how long ago, and the words chosen with it (it fades after six hours). Around the middle, the day so
  far, clockwise, the outer arc first: each stretch its activities, who was there and how it felt. Longer stretches are bigger; when
  they don't all fit, the shortest go. Its ring's centre, or a flick down, opens the day as a panel (Now draws it): notes and other days too.
- **Media**: the cover with play or pause on it, recent covers behind it, title and line. In the first-touch widget, three tiles
  instead, in an arc round the middle: the latest music (9 o'clock), podcast (half past ten) and audiobook (12). Tap one to play
  or pause it; swipe left, up-left or up to open its app where you choose something (`Browse.kt`: Pocket Casts' podcasts, another
  app's "Library" shortcut; an app with neither opens as usual). Those directions are the Music, Podcasts and Audiobooks folders,
  so a turn reaches the other apps in them.
- **Momma**: her symbol, title and line, and a camera: grey until today's FaceTime is marked, then green.
- **Apps**: the Apps ring itself, up, right, down and left bigger.

People's pictures come from the people on your wheels (same name), or Settings → People's pictures. Without one: their
emoji or initials. Smaller sizes leave out words first. Now's centre opens Now's full panel. Media's Music, Audiobooks
and Podcasts are folders of apps. Every wheel can be changed on the ring itself (drag, or tap an empty dot) or in
Settings → Wheels. Settings → Touch spot turns it back into one spot, or two.

## Zones

A second widget, **Flick zones**, fills most of a home screen: Now, Feeling, Momma, Media, Apps and Everything, each
showing how it stands and opening its own ring in place. The dots around a zone's symbol are the directions its ring
has. Settings → Zones turns on swiping without a tap first and sets the order. How other apps plug in: `docs/ZONES.md`.

Widgets can't track drags (the launcher owns the touch), so the widget opens a see-through
full-screen activity centred on the widget (`FlickActivity`), which does the gesture work.

**Flick first touch** (`TouchWidget.kt`, `TouchDoc.kt`; Android 16 and later) gets past that: the home screen plays it as a
Remote Compose document, so it follows the finger itself. Touch one of the five zones and its ring comes up inside the
widget; lift on an item to do it. A flick into a folder carries on the same way through it, and a sharp turn goes into the folder
pointed at, as on the touch spot (`TouchTree.kt` numbers the folders for it). It looks like flicking from the middle of an open
ring (`FlickView.kt`; keep the two alike): the ring faint behind the trail, and a bubble by the finger with what letting go
picks. Holding still on a folder opens its ring there. A tap opens the zone's full ring.
Two things are Android's: holding still before moving picks the widget up, and on Android 16 and the first Android 17 a sideways swipe
turns the page.

Above its zones is a **habit bar** (`Habits.kt`, docs/ZONES.md): the Todoist check-in, Duolingo, each language and Boreen, grey
until done today; a tap opens the app. The status comes from the Todoist, Duo Flags and Boreen widget apps. The check-in is under a
flap until it's done: a tap opens your Todoist widgets side by side, with a button to say they're reviewed for today.

On top of that is the **garden bar** (`Garden.kt`, `GardenBar.kt`): Now's people garden, a small plant per person growing out of
a pill with their picture, name or initials. Sprout, bud, flower (time to hang out), drooping (time to text), bare; under glass is
resting, a flag is a planned hang. The pill's rim is coloured when they're due. As many as fit, in the garden's own order, then
"+3"; a tap opens that person in Now. A widget taller than wide gives the two bars its spare height.

**Flick swipe test** (`SwipeWidget.kt`, `SwipeDoc.kt`) is the experiment behind it: it only shows what it got.

- `Recognizer.kt`: pure-Kotlin gesture logic, unit-tested in `app/src/test`.
- `FlickView.kt`: drawing and touch. `WidgetRenderer.kt`: every widget size, 1×1 to 4×4.
- `tools/gen_layouts.py` generates the layouts; `tools/check_layouts.py` checks them (CI runs it).

Builds: push to `main` → GitHub release with `flick-widget.apk`.
