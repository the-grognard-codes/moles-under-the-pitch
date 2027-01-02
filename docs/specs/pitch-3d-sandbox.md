# Feature: 3D pitch and player sandbox

Issue: [#873](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/873)

**Tier: complex.** A new renderer has to match the current camera, and its measurements decide the art direction for every team and stadium.

## Abstract

Build a standalone page that shows a 3D pitch with animated stand-in players. It has no match, server or account connection. The maintainer uses it to judge camera angles, player sizes and movement, and we use it to measure whether 3D runs well enough.

This is the 3D feasibility spike in [stage 2 of the roadmap](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/main/docs/roadmap.md#2-3d-feasibility-spike-and-adr). Finished player models are separate work, tracked in #875.

## Objective

Give the maintainer a place to try 3D before anyone draws perspective art for about 30 teams. Leave the live match and the engine separation work (#550) untouched.

If 3D is accepted, it becomes the default angled view. The top-down sprite view stays.

## Context / Existing Behavior

- **Current renderer:** the pitch uses DOM and SVG. [ADR 0011](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/main/docs/adr/0011-browser-stack.md) sets that choice, and [ADR 0003](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/main/docs/adr/0003-coach-oriented-angled-pitch.md) rules out 3D player models for the current view. This sandbox gathers evidence for revisiting both. It does not change either one.
- **The problem:** flat sprites stretch in the panning perspective view, and several attempts have not fixed it.
- **Camera:** `PitchProjection` (`browser-client/src/pitch-projection.ts:29`) is a standard perspective camera. An independent pinhole camera reproduced `projectRaised` at 7,020 sample points, with a largest difference below 0.000001 px. Its optical centre sits above the middle of the viewport, at 445/941 of the height.
- **Angles:** `PitchProjection` accepts only 30, 40 and 50 degrees (`browser-client/src/pitch-projection.ts:62`). The sandbox needs 45 and 60 as well.
- **Facing:** players face one of eight directions, taken from their last move (`browser-client/src/player-facing.ts:4`).
- **Existing sprite scene:** `SpriteProofPitch` (`browser-client/src/SpriteProofPitch.tsx:15`) already draws 22 sprites and records frame intervals.
- **Team colours:** there are 16 colour identities (`browser-client/src/team-colors.ts:2`), with 16-shade ramps in the [shared sprite pack](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/main/assets/game/proofs/shared-sprite-v1/README.md).
- **Review page pattern:** `browser-client/prototypes/dice-effects/serve.mjs` serves a standalone Vite page that production entry points never import. The production build has one entry, `src/play-entry.tsx` (`browser-client/vite.config.ts:21`).
- **Current sprite sizes:** measured from the front pose of each position, in pitch squares:

| Position | Height | Width |
| --- | ---: | ---: |
| Human positions | 0.9–1.0 | 0.6–0.7 |
| Orc positions | 0.9–1.0 | 0.6–0.8 |
| Halfling | 0.7 | 0.4 |
| Goblin | 0.7 | 0.6 |
| Ogre | 1.2 | 1.1 |
| Troll | 1.25 | 1.0 |

## In Scope

- A review page under `browser-client/prototypes/pitch-3d/`, started with `npm run mockups:pitch-3d`.
- A 3D pitch in a blocky style, with standard markings, simple light and shadow, and a plain dark surround.
- Stand-in models for Human, Orc, Halfling, Goblin, Ogre and Troll.
- Idle, run, block, knockdown and prone animations.
- One-player, block and 22-player scenes.
- The current sprites in the same positions, for comparison.
- On-page frame measurements that can be exported.
- An outcome report on the camera, sizes, overlays and performance.

## Out of Scope

- Any change to `LivePitch`, `GameView`, live play, replay, the protocol or the server.
- Rules, match state, legal moves, prompts, dice and skill markers.
- A stadium, crowd, weather or dugouts.
- Finished character art. #875 covers it.
- New live camera angles. Changing 30, 40 and 50 in the live match waits for the 3D decision.
- A high-contrast mode. The maintainer may want one later.
- Changes to ADR 0003 or ADR 0011. The ADR follows the maintainer's decision.

## Functional Requirements

### Page and isolation

- The page runs from the local Vite server without a game server, database, Firebase or sign-in.
- Production code does not import the prototype or the 3D library. The 3D library is a development dependency.
- If WebGL 2 is unavailable or its context is lost, the page says so in text and does not stay blank.

### Pitch and camera

- The pitch is 26 by 15 squares, with one-square end zones, the midfield line and the wide-zone lines from ADR 0003.
- Buttons select 30, 45 and 60 degrees, from either end. 45 is the default.
- A slider sets any angle from 30 to 60 degrees, and shows the value.
- The view can rotate up to 45 degrees to either side. A reset button returns it to straight down the pitch.
- Dragging and the keyboard pan the view. The wheel and on-screen buttons zoom it, within the limits `PitchProjection` accepts.
- The sandbox has its own camera, using the same formula as `PitchProjection`. Do not tune it by eye.
- Clicking a square reports its canonical coordinates and highlights it, at any angle and rotation.

### Players

- Each stand-in loads from a `.glb` file that follows the handoff format in #875. A finished model can replace a stand-in without a code change.
- Stand-ins may be simple shapes. They need readable heads, shoulders, arms and legs, and bodies clearly different in bulk.
- Starting heights are 1.0 square for Human and Orc, 0.7 for Halfling and Goblin, 1.2 for Ogre and 1.25 for Troll. The Orc is visibly wider than the Human.
- Feet stay inside the player's square while standing. Shoulders and spikes may reach about 1.2 squares wide.
- A slider adjusts the size of each player type, and the page shows the values so they can be copied into the spec.
- Players face the eight directions the game uses and turn smoothly between them.
- A run moves a player between two squares. A block plays between two adjacent players and ends with one knocked down and prone.
- Primary colour covers the shoulder pads and torso, and secondary colour covers trim. Both come from the 16 team colours, without a separate model file per colour.
- Numbers are set per player and appear on the front and back of the body where it has room. A switch also shows today's floating number.
- A switch turns thin dark outlines on and off. They are on by default.

### Comparison and overlays

- A switch shows the same positions as 3D models or as the current sprites, at every angle. It includes the top-down sprite view.
- Sprites are shown only without rotation. Switching to them resets the rotation.
- Switching views keeps the camera position along the pitch, the selected square and the selected player.
- Show a selected square and a short route in two ways: drawn over the scene in SVG, and drawn inside the 3D scene. This shows whether markings need to move into the scene so players stand in front of them.

### Measurements

- A panel shows the median, 95th percentile and maximum frame interval, the draw calls, the triangles, the downloaded bytes and the graphics adapter in use.
- A repeatable run pans the 22-player scene for 20 seconds while players animate. It exports JSON with the viewport, pixel ratio, browser and graphics adapter.
- The 22-player scene uses a Human team with a Halfling and an Ogre against an Orc team with a Goblin and a Troll.
- The same run works for the sprite scene, so the two can be compared on one device.

## Acceptance Criteria

- [ ] `npm run mockups:pitch-3d` opens the sandbox with no other service running.
- [ ] A test compares the sandbox camera with `PitchProjection` at 30, 40 and 50 degrees without rotation. It covers the pitch corners, midfield, raised points, both ends, the pan limits and at least two viewport shapes. Every point agrees within 0.5 px.
- [ ] A test converts squares to screen points and back at 30, 45 and 60 degrees, with rotation at both limits and at zero. Every square returns itself.
- [ ] Clicking outside the pitch selects nothing.
- [ ] All six stand-ins appear at their starting sizes, and each size can be adjusted.
- [ ] A player idles, turns, runs, and takes part in a block that ends in a knockdown.
- [ ] Home and away players show different team colours and numbers. Changing them does not download another model.
- [ ] Replacing one `.glb` file with another valid one changes the player without a code change.
- [ ] The page switches between 3D, angled sprites and top-down sprites without losing its place.
- [ ] Both ground-marking methods can be compared with a player standing on the marked square.
- [ ] The 20-second run exports results for the 3D and sprite scenes.
- [ ] The production build contains no 3D library or prototype code, and `game.js` stays the same size apart from its embedded commit ID.
- [ ] `docs/specs/pitch-3d-sandbox-outcome.md` answers the questions below, with screenshots at 30, 45 and 60 degrees.

The outcome report answers:

1. Does 3D fix the stretching the maintainer dislikes?
2. Which angles, default angle and rotation does the maintainer prefer?
3. Which player sizes does the maintainer prefer?
4. What are the frame times and download size on each tested device?
5. Which overlays can stay in DOM/SVG, and which need to move into the scene?
6. Do the library and model format hold up, or should they change?

## Constraints

- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. In a dispatched run, the dispatcher owns Git and all GitHub writes. It creates the branch, commits, pushes, and opens the PR. Do not merge the PR or enable auto-merge. The maintainer merges after review.
- **This PR stays open and unmerged until the maintainer decides on 3D.** Its branch is the spike branch. Say so at the top of the PR description.
- Keep the change inside `browser-client/prototypes/pitch-3d/`, its tests, the package files and the outcome report. Importing from `browser-client/src` is fine. Changing it is not.
- Do not edit server, engine or performance-tool files. They belong to the engine separation work.
- Load nothing from a CDN or any other external host at runtime.

## Implementation Guidance

- **Library:** use [three.js](https://threejs.org/) and glTF binary (`.glb`) files. Version 0.188.0 is current and uses the MIT licence. Pin the exact version. Plain three.js, without a React wrapper, keeps the comparison simple.
- **Axes:** the pitch's `x` (length), `y` (width) and height form a left-handed set. Map width to three.js `x`, height to `y` and length to `-z`. This avoids a mirrored pitch and backwards faces.
- **Camera:** without rotation, the camera sits `distance` squares from the focus point, and its focal length is `scale × distance` in pixels. Rotation turns the camera around the focus point. Shift the projection for the off-centre optical centre. Moving the camera to compensate would break the match.
- **Outlines:** draw them in the renderer, so models don't carry outline geometry.
- **Stand-ins:** generate them with a script and export them to `.glb`, so the page tests real loading. Blender is not required for them.
- **Laptop graphics:** the maintainer's laptop has a Radeon 780M and an RTX 5060. Let the page request the low-power or high-performance adapter, and always report the one it got.
- **Slices:** build in this order, checking each before the next:
  1. The page, pitch, camera and camera tests.
  2. Human and Orc stand-ins, with animations, colours, numbers and outlines.
  3. The other four stand-ins, size sliders and the block scene.
  4. The 22-player scene, sprite comparison and ground markings.
  5. The measurements and outcome report.

## Validation

- Create new or update existing regression tests as required.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the applicable checks: `mvn test` for Java, `npm test --prefix browser-client` for browser unit tests, `npm run test:browser --prefix site` for headless browser suites, and the Static delivery CI checks for assets and Hosting artifacts.
- Before handing this back for visual review, check affected live-play, replay, and recovery paths, and update assertions tied to the changed appearance or timing.
- Java checks and live-play checks do not apply while the change stays inside the paths listed under Constraints. Confirm that from the diff.
- Run the camera tests as part of `npm test --prefix browser-client`.
- Open the page in headless Chromium at the desktop and mobile viewports. Capture each angle, and check the WebGL-unavailable message.
- Do not report headless frame times as device performance.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- Choose the angles, rotation and player sizes. These are the maintainer's visual decisions.
- Run the 20-second measurement on the Linux desktop, the Windows laptop with each graphics adapter, and the Lenovo Android tablet from #330. All need the real device.

Performance targets with 22 players moving:

| Device | Target |
| --- | --- |
| Every device, including the Radeon 780M and the tablet | At least 30 fps: 95% of frame intervals within 33 ms |
| RTX 5060 and the Linux desktop | 60 fps: 95% of frame intervals within 20 ms |

Missing a target does not fail this PR. The outcome report records it for the 3D decision.

## Completion Notes

- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
- Keep this issue and its PR open until the maintainer records a decision on 3D. That decision also needs the finished Human and Orc models from #875.
