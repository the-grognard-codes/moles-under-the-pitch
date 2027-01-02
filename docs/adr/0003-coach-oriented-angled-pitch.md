# A coach-oriented angled pitch in 3D, with pixel sprites

Status: accepted by the owner on 2026-10-03. Last changed on 2027-01-01. See [Changes](#changes).
Sources: [playable-match specification](../specs/coach-oriented-playable-match-ui.md) · [integration outcome](../specs/coach-oriented-match-ui-outcome.md) · [acceptance report](../specs/coach-oriented-match-ui-acceptance.md) · [3D outcome](../specs/pitch-3d-sandbox-outcome.md)

Each coach sees the pitch from their own end, looking along its length toward the opposing half. The default view is a **45-degree perspective** with 3D players on a 3D pitch. Upright pixel sprites remain available at the same angles. A **90-degree top-down** sprite view is available for crowded scrums. This sets Moles Under the Pitch (MUTP) apart from the traditional overhead board.

## Decision

### Views

| View | Elevation | Projection | Use |
| --- | ---: | --- | --- |
| Default | 45 degrees | Perspective | Normal play, in 3D or sprites |
| Lower and higher | 30 and 60 degrees | Perspective | Selectable in the live match, in 3D or sprites |
| Top-down | 90 degrees | Orthographic | Crowded scrums, in sprites: square cells, parallel edges and equal scale throughout |

Elevation is measured above the pitch plane. Every view looks straight along the pitch length (zero yaw). Adjustable yaw is deferred. There is no full 26 × 15 view option.

A match uses sprites when its teams have no 3D models, or when the device cannot draw 3D. [The live 3D spec](../specs/pitch-3d-live.md) covers the delivery order. Until it ships, the live match keeps its 30-, 40- and 50-degree sprite views.

### Pitch and orientation

The [game mode defines the pitch dimensions and regions](0015-engine-separation.md#match-configuration-ownership) for the engine. The standard pitch is the supported presentation layout. Other pitch layouts require separate presentation work.

- **The standard pitch** has 26 by 15 squares, 390 in all, including one-square end zones at `x=0` and `x=25`. Midfield is the boundary `x=13`. The wide and central zones divide 4/7/4 at boundaries `y=4` and `y=11`. Canonical `x` runs along the length and `y` across the width.
- **Opposite ends.** Home looks from `x=0` toward `x=25`, and away from `x=25` toward `x=0`. The two cameras are 180 degrees apart, which reverses both axes. It is not a mirrored image. Text, numbers and sprites stay upright.
- **Choosing the end.** The initial end comes from the coach's match membership, not from the acting team. The view does not flip on turn changes, touchdowns or halftime. Spectators and replay viewers can choose either end.

### Camera

- The perspective camera keeps a fixed height, elevation, lens and framing, and travels along the field. Squares at the same distance from the viewer have the same size, wherever the camera is.
- Touchlines, walkway edges and crowd rails are parallel in the stadium and converge on one vanishing point on screen.
- The whole world uses the same active camera: turf, markings, players, ball, shadows, sidelines, stands and banners. Only the HUD stays in screen space.
- **Width fit** is the default. It keeps both touchlines visible after reserving space for the HUD and sprite overhang. It is a desktop target, not a promise for every narrow screen. Detail zoom can trade width for size.
- The camera can travel far enough to show both end zones and the players standing in them.
- Provide keyboard panning, a return-to-action control, and an explicit way to reveal an offscreen selected player, target, ball or pending decision. Don't force continuous tracking. Respect reduced motion.
- Switching views keeps the camera's position along the pitch, the selected player, the ball, the pending decision and the match state.

### Sprites and occlusion

- **One projection** places the grid, players, ball, selection and overlays. A player's position is the center of their square, `(x+0.5, y+0.5)`, projected once.
- **Perspective:** a standing sprite's visible feet are at that point.
- **Top-down:** the horizontal centerline of the torso and feet, and the vertical middle of the visible body, are at that point, using the pose's recorded body anchor.
- **Prone and stunned** poses use their recorded ground-center anchor in every view.
- Transparent padding never affects placement. Shadows follow the rendered feet or ground-pose center.
- Bodies stay upright and sort by camera depth with a stable tie-breaker. Body overhang doesn't change which square a player occupies.
- Sprites follow the [team sprite workflow](../../.agents/skills/team-pixel-sprites/SKILL.md).

### 3D players

- 3D players, the ball and the 3D pitch use the same projection as the sprites and the markings. A player's feet stand on the center of their square.
- Ground markings lie on the pitch, under the players. Numbers, skill markers and prompts stay above them.
- There is one model per sprite position, so a coach can switch views and see the same player.
- Animations follow the recorded events. They never delay the match, and a new event ends them early in the correct final pose.

### Input

- The camera is local presentation. It cannot change permissions, square identities, legal actions, command IDs, checkpoints or records.
- Input inverts the projection, and sends canonical coordinates and server-issued action IDs through the normal command path. A DOM bounding rectangle cannot identify a square on the angled plane.
- Dragging the camera must not place a reserve, choose a destination or commit an action.
- All views support the same inspection and gameplay input. Keep native keyboard controls and the [pitch text companion](../../browser-client/src/PitchCompanion.tsx), which announces canonical coordinates.

### Renderer and visual style

- The markings, controls and sprites are drawn with DOM and SVG. The 3D pitch, players and ball are drawn with WebGL ([ADR 0011](0011-browser-stack.md)). [`PitchProjection`](../../browser-client/src/pitch-projection.ts) owns the camera and targeting math for live coaches, spectators and replay, in 3D and in sprites.
- The style is the MUTP site's pixel art: navy, cyan and gold, square frames and pixel headings. Dice use the ivory and cyan set.
- HUD surfaces are translucent, so the pitch stays visible beneath them, with opaque text and controls. The shared background opacity defaults to 30% and is adjustable.

## Validation

Changes to the camera, projection or targeting check:
- square-to-screen-to-square round trips in both orientations and every view, including touchlines, end zones, resizing, pan limits and zoom, with input outside the pitch rejected;
- sprite overhang and overlapping controls, so that foreground art cannot redirect a square or a player choice;
- two clients at opposite ends choosing the same canonical destination and reaching the same state;
- view switching, reconnect and replay, which preserve identities and allow independent camera preferences;
- keyboard focus on offscreen targets, reduced motion and missing-art fallbacks;
- crowded movement, pan and zoom in a foreground browser on declared hardware. Headless or overhead timings don't establish this view's performance.

## Alternatives considered

| Alternative | Why not |
| --- | --- |
| Overhead board | It looks like existing recreations. The top-down view keeps its tactical value |
| Parallel (orthographic) angled view | It misread the owner's request. World lines are parallel, and must converge on screen |
| 35, 40, 50, 55 and 65 degrees | 40 and 50 were the sprite views until 3D. The others were comparison studies. Lower angles compress rows and increase overlap. Higher ones show more ground but less of the chosen character |
| Three-quarter view, ±15 degrees yaw | Better silhouettes, but wider framing and diagonal panning. Deferred |
| Fixed isometric | Consistent sizes, but weaker end-on framing and more horizontal extent |
| Sprites only | Flat sprites stretch in a panning perspective view, and several attempts did not fix it. 3D draws each player from the camera's real position |

The [current gallery](references/0003-angled-pitch-v4/index.html), [camera viewer](references/0003-angled-pitch-v4/viewer.html) and [notes](references/0003-angled-pitch-v4/README.md) show the chosen views and comparisons. Earlier studies are kept as [v3](references/0003-angled-pitch-v3/index.html), [v2](references/0003-angled-pitch-v2/index.html) and [v1](references/0003-angled-pitch-v1/README.md).

## Consequences and known gaps

- The projected view needs more camera, hit-testing, occlusion and sprite work than an overhead board.
- Java rules, canonical coordinates and stored records are unaffected.
- Two renderers must show the same match. A check compares the commands and the final positions between them.
- On 2026-12-26 the Android tablet drew 22 players of 15,000 triangles at 16 frames a second. Tablets need lighter players and use sprites until those exist.
- Only Human and Orc have 3D models. Every other team uses sprites until its models are made.
- The painted stadium repeats its scenery and has no real depth. Replacement stadium art should cover the whole world and include upright crowd and stands.

## Changes

### 2026-10-04 — Projection and travelling camera

- **Changed:** 40-degree perspective with zero yaw, a camera that travels with the crowd and stands, and a 90-degree top-down view. The owner finished the UI review and approved the playable-match handoff.
- **Previously:** the v3 study used parallel lines on screen. The v2 study kept a fixed stadium backdrop behind a moving pitch, with a 55-degree view.
- **Why:** the owner clarified that "parallel" meant parallel in the world, converging on screen.
- **Source:** [reference notes](references/0003-angled-pitch-v4/README.md)

### 2026-10-04T16:12:29-04:00 — Integration

- **Changed:** live play, spectating and replay use one projection service.
- **Previously:** `LivePitch.tsx` drew a rectangular grid, mapped input from a bounding rectangle and ordered players by rows.
- **Why:** those assumptions fail on an angled plane.
- **Source:** [acceptance report](../specs/coach-oriented-match-ui-acceptance.md)

### 2026-10-05T18:00:15-04:00 — Selectable angles

- **Changed:** coaches can select 30- and 50-degree perspective views.
- **Previously:** comparison angles were not production controls.
- **Why:** an owner follow-up after the first delivery.
- **Source:** [#112](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/112)

### 2026-10-07T21:48:21-04:00 — Top-down sprite anchor

- **Changed:** top-down view centers the torso and feet, using the pose's recorded body anchor. Shadows follow rendered feet or ground-pose centers.
- **Previously:** it centered the bounds of the visible artwork.
- **Why:** extended arms and equipment shift those bounds away from the body.
- **Source:** [PR #209](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/209)

### 2026-11-23 and 2026-11-24 — Renderer

- **Changed:** DOM/SVG is final, and the client no longer includes PixiJS.
- **Previously:** DOM/SVG was conditional on integrated acceptance. PixiJS stayed installed as an alternative, and the choice could be reopened for a visual, interaction or performance blocker.
- **Why:** integrated acceptance had passed.
- **Source:** [maintainer decision](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/612#issuecomment-7092566289), [#615](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/615)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the body states the current view contract. The camera study, reference image tables and the 2026-10-04 HUD layout notes were removed, because the client and later UI specifications now define the HUD. A future renderer change is recorded here and in ADR 0011. No decision on the pitch view changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0003-coach-oriented-angled-pitch.md), which required a replacement ADR for a different renderer.
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom, and [directed that ADRs change in place](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/774#issuecomment-7689126651).
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)

### 2026-12-20T06:57:01Z — Pitch dimensions and presentation

- **Changed:** The game mode defines the engine's pitch dimensions and regions. The standard pitch measures 26 by 15 and is the supported presentation layout.
- **Previously:** The pitch dimensions were stated as 26 by 15 without a standard-mode qualifier. [Earlier ADR](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/0003-coach-oriented-angled-pitch.md)
- **Why:** The server must support other pitch geometries independently of browser presentation work.
- **Source:** [maintainer acceptance](../specs/game-engine-review-adr.md#maintainer-acceptance)

### 2027-01-01 — 3D default and new angles

- **Changed:** the default view is a 45-degree perspective in 3D. 30 and 60 degrees are selectable. Sprites remain in the top-down view and as the fallback at every angle.
- **Previously:** pixel sprites at 40 degrees, with 30 and 50 selectable. 3D player models were listed as not needed.
- **Why:** sprites stretch in the panning perspective view. The sandbox showed that 3D fixes this, runs well on the Windows laptop, and can share the existing markings and controls.
- **Source:** maintainer decisions recorded in [#899](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/899), based on the [sandbox outcome](../specs/pitch-3d-sandbox-outcome.md)
