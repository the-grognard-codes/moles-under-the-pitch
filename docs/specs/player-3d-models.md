# Feature: 3D player models, starting with Human and Orc

Issue: [#875](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/875)

**Tier: complex.** The first two models set the skeleton, file format and look that every later team reuses.

## Abstract

Build the first finished 3D players, a Human Lineman and an Orc Lineman, in Blender. Agents script the bodies, skeleton, animations and export. The maintainer directs the look.

## Objective

Show what finished 3D players look like on the pitch, and find out how much work each new position takes. The maintainer needs both to decide on 3D.

## Context / Existing Behavior

- **Style reference:** 28 mockups in `assets/game/drafts/3d-player-style-v2/`. They show low-polygon bodies, blocky pixel textures and strong silhouettes.
- **Starting images:** `human.jpg` and `orc-lineman.jpg` in that folder. `black-orc.jpg` is a starting point for the Orc Big Un. Black Orcs are a separate team and get their own models.
- **Sandbox:** #873 shows these models on a 3D pitch. It uses simple stand-ins until they arrive.
- **Current sprites:** the Human and Orc sprites in `assets/game/teams/` show how much of each player takes the team colours.
- **Team colours:** there are 16 colour identities (`browser-client/src/team-colors.ts:2`), each with a 16-shade ramp.
- **Size on screen:** a player is about 60 px tall on a 1920 × 1080 screen at 45 degrees. Silhouettes and large colour areas stay clear at that size. Rivets, rust and small trim do not.

## In Scope

- A documented Blender setup and a scripted export.
- One shared skeleton for two-legged players.
- Finished Human Lineman and Orc Lineman models, with textures and animations.
- A check that a file follows the handoff format.
- A record of the work each model took.

## Out of Scope

- Other positions and teams. They follow in this order: the remaining Human and Orc positions, then Halfling, Goblin, Ogre and Troll. After those come the other teams.
- Final stand-in sizes. #873 settles them.
- Tails, wings and other extra limbs.
- Use in the live match.
- The full intellectual property review, which happens before any model is published in the game.

## Functional Requirements

### Handoff format

The sandbox loads stand-ins and finished models through the same format:

| Item | Rule |
| --- | --- |
| File | One `.glb` file per model |
| Units | One unit is one pitch square |
| Origin | On the ground, at the centre of the player's square |
| Direction | Y is up. The player faces +Z |
| Size | Real height at scale 1: Human and Orc start at 1.0 |
| Animations | `idle`, `run`, `block`, `knockdown` and `prone`. `idle` and `run` loop. `knockdown` ends in the `prone` pose |
| Movement | Animations play in place. The page moves the player |
| Team colours | A mask image beside the model, named `<model>-mask.png`. Red marks primary, green marks secondary and black never changes |
| Coloured areas | Painted in greys, so the page can apply a colour ramp |
| Numbers | Points named `number-front` and `number-back` mark where a number goes. Leave out a point if the body has no room |
| Outlines | Not in the model. The page draws them |

### Models

- Both models match the style of their mockup: flat facets, blocky textures and a clear silhouette.
- Primary colour covers the shoulder pads and torso, and secondary covers trim. Skin, leather and some metal stay fixed. Use the current sprites as a guide to the balance.
- The Orc is visibly wider and heavier than the Human.
- Feet stay inside the square while standing. Shoulders and spikes may reach about 1.2 squares wide.
- Both use the shared skeleton. Animations can be reused between them, with adjustments for bulk.
- Start with at most 5,000 triangles, one 512 × 512 texture and 1 MB per model. Change these limits only on evidence from the sandbox.

### Originality

- Every shape, texture and emblem in a finished model is original.
- Do not copy the arrow star on `chaos-chosen.jpg`, the runes on `khorne.jpg` or the moon on `night-goblin.jpg`. Those mockups are references only.
- Record the author, tools and source images beside each model.

### Files

| File | Where it lives |
| --- | --- |
| Blender scripts | `assets/game/scripts/blender/`, in Git |
| Accepted models, masks and records | `assets/game/drafts/3d-models/<team>/<position>/`, in Git |
| One `.blend` file per accepted model | Beside the model, in Git |
| Work in progress and large files | `archive/3d-models/`, which syncs between the maintainer's machines and is not in Git |

- Nothing in the build, tests or sandbox depends on `archive/`.

## Acceptance Criteria

- [ ] A short guide covers installing the recorded Blender version and exporting a model on Windows and Linux.
- [ ] One command exports a model from its `.blend` file.
- [ ] A check reports any file that breaks the handoff format, and both models pass it.
- [ ] Both models load in the sandbox without a code change.
- [ ] Every animation plays on both models without feet sliding badly or body parts passing visibly through each other at normal zoom.
- [ ] Several colour pairs, including light on light and dark on dark, stay readable on the pitch.
- [ ] Both models stay recognisable at 30, 45 and 60 degrees at normal zoom.
- [ ] The maintainer approves the look of each model.
- [ ] A record beside each model states its source and authorship.
- [ ] `docs/specs/player-3d-models-outcome.md` records the work each model took, what can be reused, and an estimate for the next positions.

## Constraints

- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. In a dispatched run, the dispatcher owns Git and all GitHub writes. It creates the branch, commits, pushes, and opens the PR. Do not merge the PR or enable auto-merge. The maintainer merges after review.
- Do this work in an interactive session with the maintainer. It needs Blender and frequent visual feedback, which the automated worker doesn't have.
- Do not change the sprites or the team sprite standard. They still apply to 2D art.
- Do not commit work-in-progress `.blend` files. The repository is public and already large.

## Implementation Guidance

- Work in short rounds: body shape first, then armour, colours, texture and movement. Show the maintainer each round on the pitch as well as close up.
- The maintainer has painted many tabletop teams. Ask for direction in those terms, such as base colour, shade, highlight and trim.
- Build the Human first. Use it to settle the skeleton and format, then build the Orc to test them on a bulkier body.
- Spend detail on the helmet, shoulder pads and number. They matter most at pitch size.
- Use Blender's current long-term support release, and record the exact version.
- `assets/game/drafts/` is not copied into the game's delivered assets. Keep it that way.

## Validation

- Create new or update existing regression tests as required.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the applicable checks: `mvn test` for Java, `npm test --prefix browser-client` for browser unit tests, `npm run test:browser --prefix site` for headless browser suites, and the Static delivery CI checks for assets and Hosting artifacts.
- Before handing this back for visual review, check affected live-play, replay, and recovery paths, and update assertions tied to the changed appearance or timing.
- Java and live-play checks do not apply while the change adds only models, scripts and documents.
- Run the handoff format check on every committed model.
- Run `npm run assets:check --prefix browser-client` to confirm the delivered assets have not changed.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- Approve each model's look close up and on the pitch. This is the maintainer's visual decision.
- Rerun the #873 measurement with both finished models on the Linux desktop, Windows laptop and Android tablet. It needs the real devices.

## Completion Notes

- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
- When both models are approved and measured, the maintainer decides on 3D and an ADR records the decision.
