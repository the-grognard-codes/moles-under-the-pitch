# Outcome: 3D pitch and player sandbox

Issue: [#873](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/873) · Spec: [pitch-3d-sandbox.md](pitch-3d-sandbox.md) · Next: [pitch-3d-live.md](pitch-3d-live.md)

**Result:** the maintainer chose 3D as the default angled view on 2027-01-01. The top-down view keeps the sprites. The angled sprites stay as the fallback.

The sandbox, its models and its screenshots stay off GitHub until the maintainer's IP screen. The screenshots at 30, 45 and 60 degrees are kept locally for that reason.

## Answers

### 1. Does 3D fix the stretching?

Yes. Each player is drawn from the camera's real position, so there is no flat picture to stretch. The maintainer reviewed the players on the sandbox pitch and accepted 3D as the default angled view.

### 2. Which angles and rotation?

30, 45 and 60 degrees, with 45 as the default. Live play has no rotation at first, because [`PitchProjection`](../../browser-client/src/pitch-projection.ts) and every marking drawn with it look straight down the pitch.

At 30 degrees, teams can overlap along the center line. At 60 degrees, armor hides some shirt numbers. The live view keeps its floating numbers.

### 3. Which player sizes?

Heights in squares, where a Lineman is 1.00:

| Team | Sizes |
| --- | --- |
| Human | Lineman, Blitzer and Thrower 1.00 · Catcher 0.98 · Halfling Hopeful 0.70 · Ogre 1.20 |
| Orc | Lineman, Blitzer and Thrower 1.00 · Big Un Blocker 1.084 · Goblin 0.70 · Troll 1.25 |

### 4. Speed and download size

Lower frame times are better. 33 ms is 30 frames a second.

| Device | Scene | Result |
| --- | --- | --- |
| Windows laptop, Radeon 780M | 22 finished players and the new stadium, 1920 × 1080, 2027-01-01 | Median 7.5 to 8.5 ms, 95% within 9.0 to 13.1 ms |
| Windows laptop, RTX 5060 | Earlier 22-player scene, limited to 60 frames a second | Median 16.7 ms, 95% within 16.8 ms |
| Android tablet, Mali-G52 MC2, 2026-12-26 | 22 players at 4,000 triangles each | 55 frames a second |
| Android tablet | 22 players at 15,000 triangles each | **16 frames a second, below the 30 minimum** |
| Android tablet | 22 players at 30,000 triangles each | 10 frames a second |
| Linux desktop | | Not measured |

- The tablet was limited by triangles, not by picture size. The finished players have 15,000 triangles each. The current scene draws each one three times, for the body, the outline and the shadow. That is about 990,000 triangles for 22 players, against about 660,000 in the tablet's 15,000-triangle test. Tablets therefore need lighter players.
- The finished players and the new stadium have not been run on the tablet. Memory use has not been measured on any device.
- The laptop runs used headless Chromium with its frame limit off.

| Download | Size |
| --- | ---: |
| Twelve player files as they are now | 84.2 MB |
| Their built-in pictures (PNG) | 64.4 MB |
| The same pictures as WebP, at most 1024 pixels wide | 3.8 MB |
| Their shapes and moves | 19.9 MB, or 11.5 MB with gzip |
| 3D code with three.js | 893 KB, or 212 KB with gzip |
| Today's `game.js`, for comparison | 1,161 KB, or 293 KB with gzip |

Two full teams could therefore come down to about 15 MB. The smaller pictures have been measured, but nobody has checked how they look.

### 5. Which overlays stay in DOM/SVG?

All of them, if the 3D picture is split into two layers. The pitch goes below the existing ground markings, and the players and ball go above them.

- With one 3D layer, the markings wash over the players' boots and shirts.
- With two layers, the markings lie under the players' feet, and the picture is otherwise the same. Only 0.08% of pixels differed by more than 8 of 255 levels.
- Two layers cost no more than one: a median of 7.9 to 8.2 ms, against 7.5 to 8.5 ms.
- Redrawing the lower layer only when the camera moves cut the median to 1.6 to 3.0 ms.

Numbers, skill markers, prompts, dice and hover cards stay above both layers.

### 6. Do the library and the model format hold up?

Yes: three.js 0.188 on WebGL 2, with binary glTF (`.glb`) models.

One change is needed. The hosted site's security rules block pictures stored inside a `.glb` file, and the players load without them. Pictures saved as separate files load under today's rules, so the rules do not need to change. Compression that needs WebAssembly, such as Draco, Meshopt or KTX2, should be avoided for the same reason.

## Gaps

- Time the tablet and the Linux desktop with the finished players, and measure memory on every device: [#906](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/906).
- Check the smaller pictures by eye: [#905](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/905).
- Only Human and Orc have models.
