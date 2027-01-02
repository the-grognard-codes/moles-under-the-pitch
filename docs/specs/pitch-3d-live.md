# Feature: 3D pitch in the live match view

Issue: [#899](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/899)

**Tier: complex.** It adds a second renderer to the component that serves live play, spectating and replay.

Follows [#873](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/873) ([outcome](pitch-3d-sandbox-outcome.md)) and uses the players from [#875](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/875). Changes [ADR 0003](../adr/0003-coach-oriented-angled-pitch.md) and [ADR 0011](../adr/0011-browser-stack.md).

## Abstract

Draw the angled pitch, players and ball in 3D in the real match view. Keep every rule, control, marking and prompt as it is. The work lands in five deliveries. The sprite view gets the new angles in the second, and 3D first appears in the third.

## Objective

A coach can play, watch and replay a full Human and Orc match in 3D, with the same information and the same controls as in the sprite view.

### Decisions

The maintainer agreed to all eleven on 2027-01-01:

1. 3D becomes the default angled view at release. Top-down keeps the sprites. The angled sprites stay as the fallback.
2. The angles are 30, 45 and 60 degrees, with 45 as the default and no rotation.
3. Animations never slow the match.
4. The first version has players, the ball and the pitch. The stadium and crowd follow.
5. Tablets get players of about 4,000 triangles. They use sprites until those exist.
6. No model goes to GitHub or a hosted site before the IP screen. The code starts on a fresh branch, not from the sandbox branch.
7. An Orc home match shows the Gatehouse, with the Orc team's colors and crowd, until Badlands Brawl exists.
8. If only one team has 3D models, the whole match uses sprites. The two are never mixed.
9. The 3D switch sits beside the camera angle button, and the browser remembers it.
10. On a slow device, the match offers the sprites. It never switches without asking.
11. Codex builds it, with one PR per delivery, and Claude reviews each one. The maintainer checks the real models locally, because they stay off GitHub.

### Tickets

[#899](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/899) is the parent issue and holds the current status.

| Ticket | Work | Waits for |
| --- | --- | --- |
| [#900](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/900) | Delivery 1: decision record | |
| [#901](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/901) | Delivery 2: groundwork | #900 |
| [#902](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/902) | Delivery 3: players, ball and pitch | #901, #905 |
| [#903](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/903) | Delivery 4: animations | #902 |
| [#904](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/904) | Delivery 5: stadium, crowd and lighter tablet players | #903, #907 |
| [#905](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/905) | Question: which picture size do the player files use? | |
| [#906](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/906) | Question: how do the finished players run on every device, and how much memory do they use? | |
| [#907](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/907) | Question: how are the lighter tablet players made? | #906 |
| [#908](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/908) | Question: which models can be published? Needed before release | |

## Context / Existing Behavior

- **One component draws the pitch.** `LivePitch` is used for live play at `browser-client/src/GameView.tsx:1150` and `:1236`, and for finished matches and replay at `browser-client/src/HostedResult.tsx:150`.
- **Its layers are drawn inline**, in order, from `browser-client/src/LivePitch.tsx:452`: scenery, grid, ground markings, ball (`:534`), one button per player (`:544`), decisions and dice (`:579`), circular prompts (`:587`) and match splashes (`:594`).
- **Clicks use the camera, not the pictures.** `LivePitch.tsx:128` and `:379` turn a click into a square with `camera.cellAt`.
- **The camera math works at any angle**, but `browser-client/src/pitch-projection.ts:62` rejects anything except 30, 40 and 50. `browser-client/src/camera-preferences.ts:3` has the same list. It saves the choice per match in session storage.
- **The angled view has no stadium today.** `PitchScenery` draws only turf, and `gatehouse-match.ts:5` limits the painted Gatehouse to the top-down view.
- **Movement** runs on one shared clock per step (`pitch-movement.ts:12`). Players and the ball read their position from `useDisplayedPosition` (`:116`).
- **Match events** reach the screen as beats: move, ball, dice, block, player and announcement (`pitch-playback.ts`, `PlaybackBeat`).
- **The match is faster than the animations.** A step takes 200 ms (`ffb-server/src/main/resources/match/presentation-timing.json`) and a player change gets 16 ms (`playback-delays.ts`). The sandbox block takes 1.27 seconds, the knockdown 1.47 and the throw 1.50.
- **The client builds to one file.** `browser-client/vite.config.ts` writes `game.js`. `site/scripts/build.mjs:57` copies the whole output folder to the site. `deployment/game-service/proxy/assemble-dev-client.mjs:14` copies only `game.js` and `game.css`.

## In Scope

1. **Decision record.** The sandbox outcome, ADRs 0003 and 0011, and roadmap stages 2, 3 and 7.
2. **Groundwork.** Split the drawing code in `LivePitch` into layers behind one small interface. Change the angled views to 30, 45 and 60 degrees.
3. **3D players, ball and pitch.** An optional setting, off by default, that works where local models are present.
4. **Animations.** Blocks, knockdowns, injuries, passes, catches, pickups, fouls, dodges and touchdowns.
5. **Stadium, crowd and lighter tablet players.**

Release is a separate step. It needs the IP screen ([#908](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/908)), smaller files and the maintainer's approval to turn 3D on by default.

## Out of Scope

- Any change to the rules, the server, the protocol, match records or match timing.
- Camera rotation.
- Models for teams other than Human and Orc.
- 3D in the top-down view, the team builder, the dugouts or the hover cards.
- New crowd models. [#898](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/898) covers them.
- Publishing any model.

## Functional Requirements

### Layers and input

- The order from back to front is: 3D pitch, ground markings, 3D players and ball, player buttons, block markers, prompts and dice.
- The 3D layers ignore the pointer and are hidden from screen readers. The player buttons, keyboard cursor, drag and drop, hover cards and pitch text companion work exactly as they do with sprites.
- Both 3D layers take their camera from `PitchProjection`. Each ground point matches the markings within 0.5 pixels at every angle, zoom and end.
- Numbers, skill markers and condition markers stay readable above each player's head, whatever the player's height.
- The 3D layers receive the same view, facings, colors and movement clock as the sprites. They never send a command, read a private offer or decide a rule.

### Angles

- The angled views are 30, 45 and 60 degrees for both 3D and sprites. 45 is the default.
- A saved 40 becomes 45, and a saved 50 becomes 60.

### Choosing 3D

- The switch sits beside the camera angle button. The browser remembers it for later matches.
- The switch appears only when WebGL 2 works and both teams have a model for every position in the match.
- 3D code and models load only after the coach turns 3D on. The sprites stay on screen until every model is ready.
- If a model fails, the 3D context is lost or WebGL 2 is missing, the match continues in sprites and says why. The coach's selection, route and pending decision are kept.
- When drawing takes more than 33 ms a frame for 10 seconds in a row, the match offers the sprites, once per match. It never switches by itself.
- Tablets and phones use sprites until delivery 5.

### Animation

- Animations start from the existing beats. They add no wait to any beat, live or in replay.
- When a new beat needs a player who is still moving, that player's animation ends early in the correct final pose and square.
- The screen always settles on the recorded state: position, facing, prone, stunned and who holds the ball.
- A player who leaves the pitch may finish falling first. They disappear at once if another player enters that square.
- Joining mid-match, reconnecting and jumping in a replay show the current state at once, without playing old animations.
- At a faster replay speed, animations run faster by the same factor.
- Standing players are almost still. Look-around moves come at random after 10 to 20 quiet seconds. A ball carrier only looks around.
- With reduced motion on, players hold still poses and change square without a run.

### Files and speed

- three.js and the 3D code are in a separate file, loaded on demand. `game.js` grows by no more than 5 KB with gzip.
- Model pictures are separate files beside the model. Nothing requires a change to the hosted security rules.
- Local models live in a Git-ignored folder outside `browser-client/public`. A production build made with them present contains none of them.
- 95% of frames take at most 33 ms on every supported device, and at most 20 ms on the Windows laptop and the Linux desktop.
- The lower 3D layer redraws only when the camera, size or colors change, until the animated crowd arrives. With nothing moving, the players draw at no more than 30 frames a second. A hidden tab draws nothing.
- Leaving a match frees its models, pictures and 3D contexts.

## Acceptance Criteria

**1. Decision record**
- [ ] The outcome report answers the six questions in the sandbox spec.
- [ ] ADRs 0003 and 0011 and the roadmap change in the same PR.

**2. Groundwork**
- [ ] At 30 degrees and top-down, which do not change, the sprite view matches the previous version pixel for pixel in live play, spectating and replay.
- [ ] 30, 45 and 60 degrees pass the existing square-to-screen-to-square tests from both ends.
- [ ] Saved angles of 40 and 50 open at 45 and 60.
- [ ] Panning is no slower in `browser-client/test/movement-panning.mjs`.

**3. Players, ball and pitch**
- [ ] A full Human and Orc match can be set up, played and replayed in 3D with a mouse and with the keyboard alone.
- [ ] The same clicks at the same squares send identical commands in 3D and in sprites.
- [ ] Ground markings lie under the players' feet at all three angles.
- [ ] Turning 3D on or off mid-decision keeps the selection, route and prompt.
- [ ] The switch keeps its setting in the next match, and is hidden when either team lacks a model.
- [ ] A forced slow device shows the offer once. The match stays in 3D until the coach accepts it.
- [ ] Without local models, the switch is hidden and no 3D file is requested.
- [ ] A forced model failure and a forced context loss both continue the match in sprites.
- [ ] A production build made with local models present contains no model files.

**4. Animations**
- [ ] The total time of a recorded match is the same in 3D as in sprites, at every replay speed.
- [ ] After every record in that match, each 3D player's square, pose and ball match the recorded state.
- [ ] Interrupting each animation halfway leaves the player in the correct final pose.

**5. Stadium, crowd and tablets**
- [ ] The Gatehouse shows both teams' colors and crowds, and never covers the pitch or a player. An Orc home match shows it with the Orc colors and crowd at the home end.
- [ ] The tablet meets the frame target in a full match with the lighter players.
- [ ] Memory and frame times are recorded for the tablet, the Windows laptop and the Linux desktop.

## Constraints

- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. In a dispatched run, the dispatcher owns Git and all GitHub writes. It creates the branch, commits, pushes, and opens the PR. Do not merge the PR or enable auto-merge. The maintainer merges after review.
- Do not merge or copy the history of a sandbox branch. Those branches hold about 97 MB of models.
- Never commit, attach or upload a model, its pictures or a screenshot of one before the IP screen.
- Coordinate with [#844](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/844), which also changes browser presentation. Keep ruleset-specific code out of the 3D layers.

## Implementation Guidance

- Put the two 3D layers in separate canvases, with the ground SVG between them. The sandbox test used two WebGL contexts at no extra cost on the Windows laptop.
- Port the useful parts of the sandbox (`camera.ts`, `models.ts`, `players.ts`, `ball.ts`) instead of importing them. Leave out its stand-ins, galleries and older model styles.
- `PitchProjection` needs no new math for 45 and 60 degrees, only a wider list.
- Load the 3D code with a dynamic import. Name the file by its content, and add it to `assemble-dev-client.mjs` and the hosting artifact check.
- Keep the map from beats to animations in one table, and test it without a browser.
- The shadow and outline passes each redraw every player. Tablets should drop the shadow pass first.
- Write a browser test that compares commands between the two renderers. Small test shapes can stand in for the models in CI.

## Validation

- Create new or update existing regression tests as required.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the applicable checks: `mvn test` for Java, `npm test --prefix browser-client` for browser unit tests, `npm run test:browser --prefix site` for headless browser suites, and the Static delivery CI checks for assets and Hosting artifacts.
- Before handing this back for visual review, check affected live-play, replay, and recovery paths, and update assertions tied to the changed appearance or timing.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- Look at 3D play with the real models, which a worker does not have.
- Time a full match on the Android tablet, the Windows laptop and the Linux desktop, because headless timing does not replace a real device.
- Settle [#908](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/908) before any model is published.

## Completion Notes

- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
- Record each delivery's measurements in this spec's outcome report.
