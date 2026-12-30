# Zones: other apps' rings in Flick

The zones widget splits most of a home screen into areas: Now, Feeling, Momma, Media, Apps and Everything.
Each shows how it stands now and opens its own ring. Now and Feeling use the ring Now already sends
(`docs/FLICK.md` in the Now repo). Any other app hands over its zone ready-made, as here, so Flick never
waits and knows nothing about what the items mean.

## App → Flick

Explicit broadcast `com.jono.flick.action.ZONE` to `com.jono.flick`, whenever what it shows changes, with extras
`zone` (`momma` | `media`) and `json`:

    {
      "v": 1, "at": <ms when built>,
      "state": {"glyph": "▶", "title": "Chapter 4", "line": "A book", "art": "content://…" | absent, "on": true,
                "pills": [{"icon": "video", "label": "FaceTime", "on": true, "until": <ms>}] | absent},
      "ring": [                       // up to 8
        {"at": 0, "key": "toggle", "label": "Pause", "glyph": "⏸"},      // at: direction, 0 = up, clockwise
        {"at": 4, "label": "Books", "glyph": "📖", "ring": [               // a folder: the first item is straight on
          {"key": "play:…", "label": "A book", "glyph": "📖", "art": "content://…"} ]}
      ]
    }

`pills` (up to 2) are small yes-or-nos over the zone's picture on the touch spot and the first-touch widget: in colour when
`on`, grey otherwise and again from `until` (the end of the day it counts for). `icon`: only `video`, a camera, so far.

`"options": [ … ]` (same items, without `at`) lists everything a spot can hold: Flick's picker for changing the wheel.
An item with both `key` and `ring` is a list the app fills itself (recent books): it moves as one and can't be edited.

`ring` is only where things start. Once someone changes a wheel, Flick keeps their layout as keys (`Wheels.kt`) and takes
each key's label, symbol, picture and list from the latest `options`/`ring`. So keys must stay the same over time, and
everything in `ring` should be in it whether or not it can act right now.

`"tiles": [ … ]` is only Media's: the latest of each `type` (`MUSIC`, `PODCASTS`, `BOOKS`), with `key` (picked by a tap: play or
pause it), `pkg` (its app), `glyph`, `title` (empty: nothing yet), `line`, `art` and `on` (playing). Flick places them itself
(`MediaArc`) and keeps the folder of that type in the same direction (`Wheels.towardsTiles`).

Media's `recent:…` lists are the exception: Flick shows them as ordinary folders of apps (Music, Audiobooks, Podcasts),
starting with the ones installed (`Wheels.MEDIA_APPS`), to fill and rearrange like any other folder.

Directions should never move: leave a gap rather than closing up. `on` outlines the zone.
Needs the permission `com.jono.flick.permission.ZONE` (`signature|knownSigner`, certificates in `res/values/now.xml`).
On Android 14+ send with `setShareIdentityEnabled(true)`: each app can only set its own zone.

`com.jono.flick/.ZoneWheel` (action `com.jono.flick.action.ZONE_WHEEL`, extra `zone`, same permission) opens a zone's
ring: for an app's own widget shown as its ring. Use a mutable PendingIntent, so the launcher adds where it is.

## Habits: the bar above the zones

The first-touch widget has a bar with one part per daily habit: grey until it's done today, then in colour with a
tick. An app hands its habits over in one explicit broadcast, `com.jono.flick.action.HABITS`, extra `json`:

    {"v": 1, "items": [
      {"key": "es", "label": "Spanish", "glyph": "🇪🇸", "app": "<package whose icon to show>" | absent,
       "done": true, "until": <ms: when today's is over>, "known": true,
       "text": "+35", "todo": "Spanish"} ]}      // under the picture: once done, and before

`flap: true` puts its picture under a flap until it's done: something to open and go through once a day (Todoist's check-in).
`known: false` (couldn't find out today) shows as "?". Past `until` a done habit counts as not done.
Send with `setShareIdentityEnabled(true)` (Android 14+): Flick takes it only from the packages and certificates in
`Habits.PROVIDERS`. Flick sends `<package>.action.HABIT_REQUEST` (broadcast) every 15 minutes or so, and opens
`<package>.action.HABIT_OPEN` (activity, extra `key`) for a tap. Both apps need each other in `<queries>`.

## Flick → app

- `<package>.action.ZONE_REQUEST`, explicit broadcast: please send a fresh one.
- `<package>.action.FLICK_PICK`, explicit activity start, extras `key` and `at` (ms): do this. An activity, since a
  pick may have to ask something or open an app. Guard both with a `signature|knownSigner` permission for Flick.

## Swiping without tapping first

Widgets get taps, never drags. With the setting on, an unseen window of Flick's lies over the widget and takes the
touch (`SpotService.ZonePad`). Android never says which home-screen page is showing or that the app drawer is open,
so `ZoneArm` works it out: a tap on the widget proves it's showing; any touch outside the zones may lead away, and
takes the window off. Then the widget's own taps work (tap, then flick), and the first one puts it back.
