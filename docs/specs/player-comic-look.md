# Feature: Comic look for two players

**Tier: complex.** Two new player models with natural anatomy, hand-drawn ink, and a drawing method the 3D pitch does not have yet.

Status: approved by the maintainer on 27 December 2026. Part of the 3D spike in #873 and #875. Not mirrored to GitHub.

## Abstract

Build one Human Lineman and one Orc Lineman that look like comic book drawings: natural bodies, stepped light and shadow, and black ink lines. The maintainer looks at them up close and on the current pitch, then decides whether the style is worth more work.

## Objective

- Show the maintainer the best version of this look that we can make ourselves, on two finished players.
- Find out what the look costs in speed.

## Context / Existing Behavior

Paths are on the local branch `spike/3d-blocky` at `4e4596346`, in `browser-client/prototypes/`.

- The pitch draws each player's outline by drawing the player a second time, slightly larger, in dark ink (`pitch-3d/outline.ts:41`). It gives one thin outer line and nothing inside the figure.
- The pitch draws straight to the screen (`pitch-3d/main.ts:48`). There is no later step that could find edges and ink them.
- Blocky workshop players have 21 joints (`workshop/blocky/join.ts:16`). These include one for each shoulder pad, a jaw, hanging hair, and the fingers of each hand.
- Idle, run, block, knockdown, prone and the ball moves already exist. The pitch fits them to each model (`pitch-3d/clips.ts`).
- Humans and Orcs both stand one unit tall on the pitch (`pitch-3d/models.ts:13`).
- The current stadium has a crowd, torches, benches, and cameras at 30, 45 and 60 degrees.
- The maintainer's tablet ran 22 players at 55 fps with 4,000 triangles each and at 16 fps with 15,000, without the stadium.

The reference pictures are the maintainer's, in a local `cel-shaded-sobel` folder outside the repository. They disagree in places, so each is used only for what this table says.

| Pictures | Used for |
| --- | --- |
| `human-lineman-front`, `-cross`, `-side`, `-back` | The Human's body, face and kit |
| `orc-lineman-front`, `-cross`, `-side`, `-back` | The Orc's body, face and kit |
| `human-lineman` | The wing on the helmet only |
| `orc-human-block` (picture) | The block pose, the white impact burst, and the Orc's chipped red pads |
| `orc-blitzer` | How the chipped red pads look from the side and back |
| `orc-human-block` and `human-throw` (clips) | Movement only. Their style is realistic and the Orc wears the wrong kit |

## In Scope

- The Human Lineman, number 10, in blue and yellow.
- The Orc Lineman, number 54, in dark red and tan.
- A close-up version and a pitch version of each.
- The comic drawing method: stepped light, ink outlines, and hatching in shadow.
- One page to inspect them, up close and in the current stadium.
- One posed still of the block picture.

## Out of Scope

- Workshop choices, other colours, other numbers, removable helmets, and anything else a coach could change.
- The other ten positions.
- A new stadium, crowd, or cameras for normal play.
- An animated tackle. That waits until the maintainer likes the look.
- A tablet version.
- Any change to the smooth or blocky players, the workshop, or the real game client.

## Functional Requirements

### Bodies

- Both are new models with natural anatomy, about six heads tall as in the pictures. Muscles, joints, hands and necks look right from every side.
- The Human is athletic. The Orc is broad and heavy, with a thick neck and a head that sits forward.
- Surfaces are smooth and rounded. Edges are hard only where the thing itself has an edge, such as armour, spikes and buckles.
- Hands have separate, natural fingers and close around the ball.

### Human's kit

- Winged blue helmet with a yellow centre stripe, a grey face guard, and a white chin strap. No lightning bolt.
- Both sections of each shoulder pad are blue with yellow trim.
- V-neck shirt, forearm guards with spikes, brown fingerless gloves, ribbed thigh pads, steel knee plates, and striped socks, as in his four views.

### Orc's kit

- No straps across the front, so 54 is fully readable. The back keeps its harness.
- Both sections of each shoulder pad are red, chipped and rusted, with steel edges.
- Topknot, scar, tusks, pale yellow eyes, wrapped forearms and shins, and torn cuffs, as in his four views.

### Ink and shading

- The result matches the pictures: a thick outer line, thinner inner lines, and hatching only in shadow.
- Wrinkles, cloth folds, scratches, small muscle lines and face lines are drawn on the model. The outlines, and the edges where one part overlaps another, are found by the edge-detection step.
- Light falls in two or three clear steps. Large shadows follow the light as the player turns. Drawn lines stay fixed to the body and never slide or shimmer.
- Lines get thinner as the camera pulls back. At normal pitch distance the face, number and team colour are still clear.
- Only the players and the ball are inked. The stadium looks as it does now.
- An ink slider runs from none, through the match to the pictures, to a heavy Borderlands-style setting. It starts on the match.

### Inspection page

- **Close-up.** Either player or both, on a plain background. Turn, tilt and zoom. Play idle, run, block, fall and the ball moves. Hold any frame.
- **Compare.** Each player beside its reference picture, from the front, three-quarter, side and back, at the same size.
- **On the pitch.** Both players in the current stadium at 30, 45 and 60 degrees.
- **The block.** The block picture posed in the current stadium from a low side camera, with the impact burst.
- Switches for the ink slider and the close-up and pitch versions.

### Detail and speed

| Version | Aim | Used for |
| --- | ---: | --- |
| High | About 60,000 triangles | Close-ups |
| Medium | About 15,000 triangles | The pitch |

- These are aims, not limits. If going over makes a clear difference, go over and record by how much. The look comes first and the cost is reported honestly.
- The head gets a larger share than its size suggests, because the face matters most.
- Record speed with 22 of these players in the current stadium on the laptop, with ink on and off.

## Acceptance Criteria

- [ ] Beside its four pictures, each player reads as the same character in the same style from every side.
- [ ] The bodies look natural in plain grey, before any paint or ink.
- [ ] Each face shows its expression clearly in close-up. The Human's reads through his face guard.
- [ ] Ink lines stay put while the player turns and moves, with no flicker or crawling.
- [ ] 10 and 54 are readable on the pitch at 30, 45 and 60 degrees.
- [ ] Every movement plays with no parts poking through, no torn paint and no gaps, seen from four sides.
- [ ] The block still matches the reference picture's poses and camera.
- [ ] Speed, triangles, picture sizes and file sizes are recorded for both versions, including anything that misses 30 fps.
- [ ] The finished blocky players and the smooth players are unchanged.
- [ ] The maintainer has seen both players and said whether the style goes further.

## Constraints

- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use. This page only needs a laptop size.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. **Exception for this spike:** the branch stays on this computer. Nothing is pushed, posted or merged to `main` until the maintainer's IP check, because the repository is public.
- Nothing copies or resembles Games Workshop's art or symbols, or a real sports team's logo. The wing is our own drawing.
- We build the models ourselves in Blender. Download nothing and install nothing.

## Implementation Guidance

- Work in `browser-client/prototypes/comic/` and `assets/game/drafts/3d-models/comic/`. Import the pitch, stadium, camera, movement and ball code rather than editing it. If a shared file must change, keep the change small and list it.
- Keep the 21 joint names and order, so today's movements fit. Add a joint only when a pose visibly needs one, and say why.
- Drawing the outer lines needs an off-screen picture of the players' surface directions and depth. Drawing only the players into it keeps the stadium clean. It also costs a second pass over the players, much like today's outline, so measure it.
- Three.js's ready-made Sobel effect works on brightness, which would ink the paint as well as the shapes. Use direction and depth, plus a part number for places where two parts meet at the same angle.
- Edge smoothing must survive the off-screen step. Jagged ink will spoil the look.
- Use pictures large enough for clean ink in close-up, such as 4096 for High and 2048 for Medium.
- Build Medium on purpose, keeping the outline of the body smooth. Do not only shrink High automatically.

## How the work is split

Claude runs one Codex session from this computer, in its own worktree and branch, `spike/3d-comic`, starting from `spike/3d-blocky` at `4e4596346`.

| Step | Codex builds | Then |
| --- | --- | --- |
| 1. Bodies | Both players in plain grey, plus the Orc's head and shoulders fully inked and painted | Claude checks the anatomy and the ink before the rest is painted |
| 2. Finished players | All paint and ink, both versions, movement, the block still and the page | Claude reruns the checks and compares with the pictures at full size |
| 3. Fixes | Up to three rounds | **The maintainer looks at both players** |

- **Alongside the Blocky work.** Both run at the same time. No more than four Codex sessions run at once across the two, so the next Blocky group runs three at a time until this pair is done.
- **Time.** The two Blocky test players took Codex about three hours over three rounds. These start from new bodies, so expect at least that.
- **Saving work.** Approving this plan includes Codex saving local commits on `spike/3d-comic`. It does not include pushing or anything outside this computer.
- **Stop.** Nothing after step 3 starts without the maintainer's decision.

## Validation

- Create new or update existing regression tests as required.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the pitch tests, workshop tests, type checks and the browser build.
- Check both players from four sides at sampled moments of every movement for gaps, torn paint and parts poking through.
- Compare frames of a slow turn for ink that slides or flickers.
- Compare the finished blocky players with `f436fe936` and smooth exports with `470ef1723`.
- Record one 20-second speed run with 22 players and the stadium, with ink on and off.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- Decide whether the style goes further. This is the maintainer's taste.

## Completion Notes

- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
- If the style goes further, tablet speed, workshop choices and an IP check of the helmet wing come next.
