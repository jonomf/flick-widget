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
      "state": {"glyph": "▶", "title": "Chapter 4", "line": "A book", "art": "content://…" | absent, "on": true},
      "ring": [                       // up to 8
        {"at": 0, "key": "toggle", "label": "Pause", "glyph": "⏸"},      // at: direction, 0 = up, clockwise
        {"at": 4, "label": "Books", "glyph": "📖", "ring": [               // a folder: the first item is straight on
          {"key": "play:…", "label": "A book", "glyph": "📖", "art": "content://…"} ]}
      ]
    }

Directions should never move: leave a gap rather than closing up. `on` outlines the zone.
Needs the permission `com.jono.flick.permission.ZONE` (`signature|knownSigner`, certificates in `res/values/now.xml`).
On Android 14+ send with `setShareIdentityEnabled(true)`: each app can only set its own zone.

`com.jono.flick/.ZoneWheel` (action `com.jono.flick.action.ZONE_WHEEL`, extra `zone`, same permission) opens a zone's
ring: for an app's own widget shown as its ring. Use a mutable PendingIntent, so the launcher adds where it is.

## Flick → app

- `<package>.action.ZONE_REQUEST`, explicit broadcast: please send a fresh one.
- `<package>.action.FLICK_PICK`, explicit activity start, extras `key` and `at` (ms): do this. An activity, since a
  pick may have to ask something or open an app. Guard both with a `signature|knownSigner` permission for Flick.

## Swiping without tapping first

Widgets get taps, never drags. With the setting on, an unseen window of Flick's lies over the widget and takes the
touch (`SpotService.ZonePad`). Android never says which home-screen page is showing or that the app drawer is open,
so `ZoneArm` works it out: a tap on the widget proves it's showing; any touch outside the zones may lead away, and
takes the window off. Then the widget's own taps work (tap, then flick), and the first one puts it back.
