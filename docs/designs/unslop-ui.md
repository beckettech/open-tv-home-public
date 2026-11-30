# UI polish pass

Short spec. Features, tiles, order and settings stay the same.

- **Icons.** Themes and Settings tiles (Shelf, Scenes, Dock, Classic, Channels, Pocket) drew Unicode glyphs (◐, ⚙) as text, so their size and shape depended on the device font. They now use two vector icons, `res/drawable/ic_theme.xml` and `res/drawable/ic_settings.xml`, in a fixed box (36dp on Shelf and Scenes, 28dp on Dock, Classic and the Channels buttons, 40dp on Pocket), tinted with the tile's text colour.
- **Color.** The Shelf and Scenes Themes tile was a violet-to-purple gradient; it is now a graphite tone shift (#48484A to #2C2C2E) like the other dark tiles, and the Shelf glow behind it is neutral grey. The Pocket Themes icon moves from pink-to-violet to the theme's own blue (#7FD0FF to #2D9BE0). Pocket Settings gets a dark grey gear instead of white on light grey.
- **Spacing.** Shelf and Scenes label gap 14 to 12dp, tile gap 30 to 32dp. Menu rows on Shelf, Scenes, Channels and Pocket are 44dp with 8dp between them (were 42 and 6).
- **Input info toast.** Raw pixel padding becomes dp; the square 80% black box becomes a 20dp graphite panel with a hairline edge, 32dp in from the corner, with a single ` · ` separator.
- **Motion.** Focus zoom used `OvershootInterpolator(2f)`, a visible bounce; it now uses the Wave theme's ease-out curve (0.2, 0.8, 0.2, 1) at the same 220ms.

Not changed: the Wave selection glow and motion, the Shelf focus lift, sheen and glow, Dock glass and running lights, Classic title bar and close box, Channels page arrow, Pocket pointer and glossy icons.

Test: `launcher/build.sh` and `launcher/test/run.sh`. No device run, and `docs/screenshots` still show the old tiles until they are recaptured.
