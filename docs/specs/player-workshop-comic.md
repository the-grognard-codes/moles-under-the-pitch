# Feature: Comic Humans in the player workshop

**Tier: complex.** The finished comic Lineman has to become a set of parts that fit together at every body size, in a drawing method the workshop does not have yet.

Status: approved by the maintainer on 28 December 2026. Part of the 3D spike in #873 and #875. Not mirrored to GitHub.

## Abstract

Add Comic as a third look in the player workshop, for the four Human positions that share a body. Codex builds each part once, and the maintainer puts the players together. The test is whether the Thrower, Blitzer and Catcher can be made in the workshop and stand beside their drawings.

## Objective

- Let the maintainer make comic players without a separate Codex build for each one.
- Find out whether assembled players can look as good as the approved Lineman, before any work on the Orcs or the other bodies.

## Context / Existing Behavior

Code paths are on the local branch `spike/3d-comic` at `3e50e7ed5`, in `browser-client/prototypes/` unless they start with `assets/`.

**The comic Lineman**

- The maintainer approved the Human and Orc Linemen on 28 December 2026. Each is one fixed model with its kit and number built in.
- The Human is already made of named pieces, such as the forearm guard (`assets/game/scripts/blender/comic/body.py:693`), before they are joined (`body.py:706`).
- He has a full head with cropped hair under the helmet (`assets/game/scripts/blender/comic/sculpt.py:392`), and the page can already hide the helmet (`comic/surface.ts:48`).
- Only the numbers 10 and 54 are drawn (`comic/kit.ts:6`).
- Skin is one fixed colour per team (`comic/plate.ts:24`). The shading recognises skin, gold and the shirt number by their colour (`comic/surface.ts:164`), so darker skin would be shaded as something else.
- All paint is on one large sheet that both players share (`comic/kit.ts:710`). It takes about 180 MB of graphics memory in High and 45 MB in Medium, worked out from its size. Eleven separate copies would take about 2 GB in High.
- On the pitch, the comic players are drawn last, on top of the finished scene (`comic/stage.ts:83`).

**The workshop**

- It has two looks, Smooth and Blocky (`workshop/recipe.ts:6`, `workshop/page.tsx:250`). A player's parts are loaded and joined in the browser (`workshop/assemble.ts:18`).
- A part can already list the pieces it hides (`workshop/parts.ts:33`).
- Its sections are Face, Skin, Hair, Facial hair, Helmet, Tattoos and Accessories (`workshop/choices.tsx:8`). The position fixes the armour, so there is nowhere to choose kit.
- Its Smooth and Blocky parts have big-headed proportions and different paint. None of them fit the comic body.
- Saving, random rolls, locks, undo, the gallery, export, import and the pitch all work from one saved list of choices (`workshop/recipe.ts:115`).

**The drawings**

The maintainer's drawings are in a local `cel-shaded-sobel` folder outside the repository. Each shows front, three-quarter, side and back. Left and right are the player's own.

| | Thrower, 12 | Blitzer, 22 | Catcher, 81 |
| --- | --- | --- | --- |
| Body | As the Lineman | As the Lineman, slightly softer | Slimmer, narrower shoulders |
| Face | Light skin, blue eyes, square jaw | Dark skin, brown eyes, fuller lips | Tan skin, grey eyes, slimmer face |
| Hair | None showing | Long black braid down the back | Brown ponytail |
| Helmet | Winged | Winged, with a raised crest | Raised wing fixed on each side |
| Shoulder spikes | Left pad only | Both pads | None |
| Right arm | Cloth wrap from forearm to hand | Spiked guard and spiked hand plate | Cloth wrap, blue glove |
| Left arm | Leather guard, wrapped hand | Spiked guard and spiked hand plate | Cloth wrap, blue glove |
| Belt | Towel on the right hip | Plain | Plain |

## In Scope

- A Comic look in the workshop for the Human Lineman, Thrower, Blitzer and Catcher.
- The approved Lineman split into a body and separate parts.
- The three body sliders, four faces, skin tones, hair, helmets, a new Kit section, and numbers from 0 to 99.
- Saving, random rolls, the gallery, export and import for comic players.
- Comic players on the pitch.
- The Thrower, Blitzer and Catcher made in the workshop, as ready-made looks.

## Out of Scope

- Orcs, the Halfling, the Ogre and every other body. The approved Orc Lineman only stands in as the opposing team.
- Facial hair, tattoos, scars, jewellery, face paint and hair streaks. They come next if this works.
- Choosing eyes, nose, mouth and ears separately.
- Other team colours.
- A tablet version.
- An animated tackle.
- The Blocky workshop, which stays on hold.
- Any change to the approved comic pair, the finished Smooth and Blocky players, or the real game client.

## Functional Requirements

### Look and positions

- The look switch reads Smooth, Blocky, Comic. Comic is available for the four Human positions.
- A position only sets the starting look. Any of the four can wear any comic part.
- Classic look returns a position to its ready-made version. The Lineman's is the approved player, unchanged.
- Sections with nothing to choose in Comic are hidden, and so is the team colour choice.

### Body

- The Build, Masculine and Feminine sliders work as they do now, with five stops each. The approved Lineman is Build in the middle, Masculine in the middle and Feminine at none.
- Bodies keep natural anatomy at every stop. Kit follows the body, with no gaps and nothing poking through.
- Height stays the same, so today's movements still fit.

### Choices

| Section | Comic choices |
| --- | --- |
| Face | Four complete faces, drawn from the Lineman, Thrower, Blitzer and Catcher. Eye colour and eyebrow colour |
| Skin | The workshop's Human skin tones |
| Hair | Bald, buzz cut, crop, long braid, low ponytail, long dreadlocks. Hair colours as now, including a custom colour |
| Helmet | None, winged, winged with a raised crest, raised wing |
| Kit: shoulders | Spikes on or off for each pad. Lower section blue or yellow |
| Kit: collar | V-neck or laced |
| Kit: forearms, left and right | Bare, spiked guard, leather guard, cloth wrap |
| Kit: hands, left and right | Bare, brown glove, blue glove, cloth wrap, spiked hand plate |
| Kit: belt | Plain, towel on the left, towel on the right |
| Number | 0 to 99, front and back |

- The ready-made players keep the kit the maintainer settled on the Lineman: both pad sections blue with yellow trim, and a V-neck. The drawings show yellow lower sections and laced collars, so both are there as choices.
- The cut of the shirt, the plate behind the collar, trousers, thigh pads, knee plates, socks and boots are the Lineman's for everyone, so the team wears one uniform. The drawings show small differences there, such as a cropped shirt over an undershirt, back straps, round knee plates and laced trousers. Those are left out on purpose.
- Long hair comes out below the helmet and hangs over the back without passing through the pads or collar. It moves with the head.
- Skin colour changes the whole body, including fingers and knees, and keeps its light and shadow steps on the darkest and lightest tones.

### Page

- The page works as it does now, with Kit added as a section and Number beside the player's name.
- Choices are shown as pictures in the Comic look.
- Random and Surprise me include kit. The Kit section can be locked. Random leaves the number alone.
- The ink slider is in the view tools, starting on the match to the drawings. It is a viewing setting and is not saved with a player.
- Saved players from before still open and look the same. Comic choices never change how a player looks in Smooth or Blocky, or the other way round.

### Pitch

- See on the pitch works in Comic, with the current stadium, cameras and saved players.
- In Comic, the pitch shows only comic players. Human slots without a comic version are filled by comic Linemen, and the opposing team is all approved Orc Linemen.
- A player wears their own number. If a teammate already has it, they take the number of the slot they fill.

### Detail and speed

| Version | Aim | Used for |
| --- | ---: | --- |
| High | No more than the approved Lineman, 130,764 triangles | Close-ups |
| Medium | About 16,000 triangles, the same as the approved Lineman | The pitch |

- These are aims, not limits. Record anything that goes over.
- All comic players share one paint sheet. Each extra player adds less than 10 MB of graphics memory on the pitch.
- Record how long a player takes to appear, how long a change takes to show, and speed with 22 players in the stadium.

## Acceptance Criteria

- [ ] The Lineman assembled from parts matches the approved Lineman from all sides, in every movement, on High and Medium. Any difference is listed with pictures.
- [ ] The Thrower, Blitzer and Catcher are made only from workshop choices. Beside their drawings, each reads as the same character in the same style from every side, apart from the kit differences this plan lists.
- [ ] The Catcher's body and face look natural in plain grey, before any paint or ink.
- [ ] 200 random comic players show no gaps, no parts poking through and no torn paint, on High and Medium, including from behind and above.
- [ ] Every movement plays cleanly at the slider extremes with the bulkiest kit and the longest hair.
- [ ] The lightest and darkest skin tones both show clear light and shadow steps, and faces stay readable.
- [ ] Every number from 0 to 99 fits the shirt, and numbers are readable on the pitch at 30, 45 and 60 degrees.
- [ ] Players saved before this change still open and look the same.
- [ ] Saving, export, import, undo, locks, random rolls and the pitch all work for comic players.
- [ ] The approved comic pair and the finished Smooth and Blocky players are unchanged.
- [ ] Graphics memory, load time, speed, triangles and file sizes are recorded, including anything that misses its aim.
- [ ] The maintainer has made players in the page and said whether the Orcs and extras go ahead.

## Constraints

- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use. Comic only needs a laptop size for now. The tablet layout must keep working for the other two looks.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. **Exception for this spike:** the branches stay on this computer. Nothing is pushed, posted or merged to `main` until the maintainer's IP check, because the repository is public.
- Nothing copies or resembles Games Workshop's art or symbols, or a real sports team's logo. The painted wing, raised wing and crest are our own drawings, and all three go through the IP check before anything is published.
- We build the models ourselves in Blender. Download nothing and install nothing.

## Implementation Guidance

- **Build parts from the same formulas as the body.** The guards and pads are already shaped from the limb underneath. Give the body and every part the same named slider shapes, so one setting moves them together and nothing has to be fitted by hand afterwards.
- **Hide what is covered.** Use the existing `hides` list, so a glove replaces the bare hand rather than sitting over it.
- **Share the paint.** Keep one sheet per detail level. Pass skin tone, hair colour, eye colour, face and number to the drawing step for each player, with the four faces and the digits 0 to 9 on the shared sheet. Use one renderer for the page's pictures and preview where possible, because each renderer loads its own copy of the sheet.
- **Label materials.** Replace the colour tests at `comic/surface.ts:164` with a stored material label. Do this first and prove the Lineman still matches, because every skin tone depends on it.
- **Medium is built on purpose.** Leaving out one row of the collar opened a gap behind the Orc's neck that nobody saw from the front. Run the gap search (`comic/gaps.mjs`) on assembled players, not on single parts.
- **Saved players.** Add the comic choices as new fields with defaults, so older saves load. Browser saves belong to one address, so players from an earlier workshop come over by Export and Import.
- Reuse the existing IDs where the part is the same idea, such as `winged`, `crop`, `warrior-braid` and `low-ponytail`.
- Do not merge the Blocky work that is on hold.

## How the work is split

Claude runs the Codex sessions from this computer. The work starts from `spike/3d-comic` at `3e50e7ed5`, on a new branch, `spike/3d-comic-workshop`, in its own worktree. The approved pair's branch is not touched.

| Step | Sessions | Then |
| --- | --- | --- |
| 1. Take the Lineman apart | One session: material labels, shared paint, body and parts, sliders, skin tones, numbers, and the Catcher's body and face in plain grey | Claude checks that the Lineman still matches and that the Catcher's anatomy is right |
| 2. Make the parts | Three at once, each on its own branch: **kit**, **heads** (faces, hair, helmets), and **page** (look switch, Kit section, saving, pitch) | Claude reviews each one, with up to three rounds of fixes |
| 3. Bring together | One session joins them, makes the Thrower, Blitzer and Catcher, and runs the full checks | Claude compares all three with their drawings at full size. **The maintainer looks at the players and uses the page** |

- **Time.** The two Linemen took Codex about 6 hours 40 minutes over eight rounds. This is a similar amount of work with some of it running side by side, so expect six to eight hours, or about one night.
- **Early stop.** If the Lineman cannot be split without looking worse, or the Catcher's body does not hold up after three rounds, Claude stops after step 1 and shows the maintainer why.
- **Saving work.** Approving this plan includes each session saving local commits on its own `spike/` branch. It does not include pushing or anything outside this computer.
- **Out of allowance.** The run pauses with finished work saved.
- **Stop.** Nothing after step 3 starts without the maintainer's decision.

### What could come after

1. Extras for the Humans: facial hair, tattoos, scars, jewellery, face paint and more hair.
2. Orc parts for the Lineman, Blitzer and Thrower, and a test of whether the Big Un can be a heavier Orc.
3. The Halfling, Ogre, Goblin and Troll, each with a new body built from its drawing. They can reuse the page, and some of the kit.

## Validation

- Create new or update existing regression tests as required.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the pitch tests, workshop tests, type checks and the browser build.
- Compare the assembled Lineman with the approved one, on High and Medium, from eight sides and in every movement.
- Run the full 200 random players for gaps, overlaps and torn paint, split so each part finishes in about a minute. Run no more than two browser checks at once, because more has caused false failures.
- Check each slider extreme with every forearm, hand, helmet and hair choice.
- Test that older saves load, that comic saves survive export and import, and that the three looks do not affect each other.
- Compare frames of a slow turn for ink that slides or flickers, on the lightest and darkest skin.
- Compare the approved comic pair with `3e50e7ed5`, the finished blocky players with `f436fe936`, and smooth exports with `470ef1723`.
- Record one 20-second speed run with 22 comic players and the stadium, and the graphics memory in use.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- Make a few players and decide whether the Orcs and extras go ahead. This is the maintainer's taste.

## Completion Notes

- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
- Finish with pictures of the four Humans beside their drawings, what passed, what fell short, and how to open the page.
