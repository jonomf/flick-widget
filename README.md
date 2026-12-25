# Flick

An Android home-screen widget that opens a gestural radial menu (marking menu, like Maya's).

<img src="docs/flick-menu.png" alt="Flick's radial menu: folders like AI, Browse, People, Ride, Log, Media, Work and Time around the centre, with their apps on the outer ring" width="420">

- Tap the widget, then **flick**: each straight stroke picks the item in that direction. A sharp
  turn after pointing at a folder goes into it, so one zigzag can go several levels deep. Only the
  trail and the item you're pointing at are drawn.
- **Hold still** to see the ring (novice mode); hold on a folder to open it.
- **Tap** instead of flicking to get the ring to tap on.

## What are you doing? (with Now)

With the Now app (com.jono.nowwidget) installed, Flick asks first: the first ring is Now's
"what are you doing?" (Up = the planned step, then Now's groups, Nothing right now, Add a note),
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

## On the watch (Wear OS)

`wear/` is Now's wheel for the wrist: one ring filling the round screen. Tap an item, or flick from the
middle; turn after a group, or hold on it, to go in; tap the middle to come back out. An answer is confirmed
and the app closes. Swiping right doesn't close it (it's a direction), the crown does.

- The phone's Flick passes Now's ring to the watch and the watch's answers to Now (`WatchLink.kt`,
  `PhoneLink.kt`; paths in `WatchWire.kt`), so Now doesn't know about watches. The Data Layer only connects
  apps with the same package name and key.
- Phone out of reach: the answer isn't logged, and the watch says so. It isn't kept for later, because Now
  logs an activity from when it hears about it.
- Fastest way in: hold the watch face, edit it, and put Flick in one of its slots (`FlickComplication.kt`).
- Not on the watch: apps, faces, and "Add a note".
- Install: put this version of `flick-widget.apk` on the phone, then `flick-watch.apk` on the watch with
  `adb pair` / `adb connect` over Wi-Fi (watch: Developer options → Wireless debugging) and
  `adb -s <watch> install -r flick-watch.apk`.

Widgets can't track drags (the launcher owns the touch), so the widget opens a see-through
full-screen activity centred on the widget (`FlickActivity`), which does the gesture work.

- `shared/`: code both apps use. `Recognizer.kt`: pure-Kotlin gesture logic, unit-tested in `app/src/test`.
- `FlickView.kt`: drawing and touch. `WidgetRenderer.kt`: every widget size, 1×1 to 4×4.
- `tools/gen_layouts.py` generates the layouts; `tools/check_layouts.py` checks them (CI runs it).

Builds: push to `main` → GitHub release with `flick-widget.apk` and `flick-watch.apk`.
