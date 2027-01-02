# Feature: Blocky look for the player workshop

**Tier: complex.** A second set of modular art for 12 positions, a larger skeleton, and three detail levels that must match the smooth set choice for choice.

Status: approved by the maintainer on 27 December 2026. The other ten players wait for the maintainer's OK on the two test players. Part of the 3D spike in #873 and #875. Not mirrored to GitHub. It builds on the [player workshop](player-workshop.md), whose rules still apply unless this plan changes them.

## Abstract

The workshop can show every custom player in two looks, Smooth and Blocky. The coach makes one player, and a switch changes how that player is drawn. The new Blocky look follows the finished blocky Humans and Orcs, with much more detail in the face and painted, stepped shading on the body.

## Objective

- Let a coach build a player in the style the pitch already uses, with a face that is worth looking at up close.
- Keep one saved player for both looks.
- Prove the new mix of face and body on two players before paying for the other ten.

## Context / Existing Behavior

Paths are on the local branch `spike/3d-workshop` at `470ef1723`. Those without a folder are in `browser-client/prototypes/workshop/`.

- A saved player is a list of choices (`recipe.ts:17`), and the models are built from it (`assemble.ts:22`). Nothing in the list belongs to one art style.
- The limits are 60,000, 15,000 and 4,000 triangles (`parts.ts:8`), shared out by part (`parts.ts:43`).
- The 12 finished blocky players are single fixed meshes of 3,910 to 10,726 triangles, with one 1024 × 1024 picture each. About a quarter of the Human Lineman's triangles are in his head and helmet (1,016 of 3,910), and about a fifth of the Orc Lineman's (1,766 of 8,562).
- They are built by scripts in `assets/game/scripts/blender/style/`. `assets/game/drafts/3d-models/style/STYLE.md` records how: flat planes, paint blocks of about 1/80 of the player's height, and grey dye in steps of 17.
- The hover art marks which pixels take each team colour, and each colour has 16 fixed shades (`browser-client/src/team-color-art.ts:30`). Grey in steps of 17 gives the same 16.
- Both looks use the same 17 joints. The blocky Human Blitzer and Catcher have an 18th for the ponytail (`browser-client/prototypes/pitch-3d/clips.ts:71`). The workshop refuses a body without exactly 17 (`geometry.ts:207`, `check.ts:97`).
- The workshop has six mouths, none of them a roar (`catalogue.ts:73`). The blocky Ogre and Troll roar.
- The pitch draws a custom player's hover card from the smooth model (`pitch.ts:116`).
- The maintainer's tablet ran 22 players at 55 fps with 4,000 triangles each and at 16 fps with 15,000, without the stadium.

## In Scope

- Blocky versions of all seven bodies and 12 armour sets.
- Blocky versions of every hairstyle, beard, helmet, tattoo, scar, accessory and face paint.
- The Smooth/Blocky switch on the workshop page and the pitch.
- Four extra joints and a Roar mouth, for blocky players only.
- High, medium and low versions of every blocky player.

## Out of Scope

- Any change to the 12 finished blocky players. They stay the default teams. The maintainer decides on a swap later.
- Any change to how smooth players look, and any redesign of the page.
- New hover card art.
- Other teams, the real game client, accounts and match data.
- Phones.

## Functional Requirements

### The look

The targets are the maintainer's sample pictures of the Human Lineman, Amazon Linewoman, High Elf and Dark Elf in `assets/game/drafts/3d-player-style-v2/`. The early draft models of those teams are not targets. A side-by-side board is in `target/3d/workshop/blocky/target.png`.

- **Face.** Clearly less blocky than the body. Many small flat planes shape the brow, eyes, nose, cheeks, mouth and jaw. Eyes, brows and lips are painted cleanly, with no visible pixels. The expression reads at a glance.
- **Body.** Larger flat planes and sharp edges. The extra triangles go into cleaner edges, hands, straps, buckles, rivets and spikes, never into rounding.
- **Paint.** The body is painted in layers like the hover art: base, shadow, highlight, trim, then wear. Each layer steps between fixed shades with visible pixel edges. Each team colour uses its 16 shades. Skin, leather, steel, bone and hair have their own fixed steps.
- **Hair and beards.** Chunky, flat-sided locks with stepped paint, finer than the armour and coarser than the face.
- Body shapes, proportions, armour, pixel numbers and the pitch outline come from the finished blocky players. Both shoulder plates take the primary colour.

### One player, two looks

- A Smooth/Blocky switch sits at the top of the page. It redraws the same player, and nothing the coach chose changes. The page remembers the last look used in that browser.
- Every choice exists in both looks, apart from Roar. Picture tiles show the look in use.
- Players already saved open in both looks without changes.
- My players and the hover cards keep the smooth card picture the workshop already makes.
- Exported models use the look on screen.
- Sliders, locks, random rolls, undo, saving, names and import work the same in both looks.

### Sliders and sizes

- The middle Build stop matches the finished blocky player's height and ready width within 0.02.
- Build keeps the order of the positions, as in the smooth set. Nobody is wider than one square, except the Ogre and Troll. Their finished models already pass it because of their spikes (1.05 and 1.12), and Build never makes them wider than that.
- Women in the Classic looks are slighter than the men, except the Big Un.

### Classic look

- In Blocky, **Classic look** loads the finished blocky character for that position, remade in the new detail. In Smooth it still loads the hover card character.
- The Human Ogre and the Orc Thrower wear no helmet.
- The Troll wears a chest plate in the primary colour under his chains at every slider setting, including his Classic look. This is the only change to a finished character.

### Mouths and joints

- **Roar** is a seventh mouth for every blocky body, with teeth, tongue and tusks where the body has them. It fits behind every face guard and works with every beard.
- Smooth shows a Scowl for a player with Roar, with a short note beside the choice. The saved choice stays Roar. In Smooth the menu and random rolls leave Roar out.
- Blocky players have 21 joints: today's 17, a jaw, one for hanging hair, and one for the fingers of each hand.
- The jaw carries the lower teeth, lower tusks and chin beard. Hanging hair swings a little when running and falling, without passing through the shoulders. Hands close around the ball and into fists.
- The five shared clips and the ball actions still play, with movement added for the new joints. Smooth players keep 17 joints.

### Detail levels

| Version | Most triangles | Kept for the head | Used for |
| --- | ---: | ---: | --- |
| High | 60,000 | 30,000 or more | Workshop |
| Medium | 15,000 | 7,500 or more | The pitch on computers |
| Low | 4,000 | 2,000 or more | The pitch on tablets |

- The head share covers the face, ears, hair, beard, helmet and jewellery.
- All three show every choice. Lower versions lose only fine detail, and the face loses it last.
- Low leaves at most 2,000 triangles for the body and armour, fewer than today's Human Lineman has (about 2,900). The test players must show whether that still looks right on the pitch.

### Pitch

- The pitch has the same switch, for all players at once, and starts on Blocky.
- On Blocky, slots without a custom player show today's finished players.
- On Smooth, those slots show the smooth Classic look, so the two styles never mix.

## Acceptance Criteria

- [ ] The maintainer approves the two test players before any other body starts.
- [ ] Each of the 12 blocky Classic looks reads as the same character as its finished blocky player, side by side.
- [ ] Beside the four sample pictures, each face is visibly finer than its body, and the body shows stepped, layered paint.
- [ ] Switching looks 100 times on a random player changes no choice, and saved players from before this work open in both looks.
- [ ] Each body holds its shape at all 125 slider combinations, with no holes, torn paint or parts poking through.
- [ ] 200 random players for each position show no gaps, and no hair or ears through helmets, standing and at sampled moments in every clip.
- [ ] Every hairstyle and beard is shown with every helmet on every body, from the front and the side.
- [ ] Roar works with every beard, face guard and tusk choice, with the jaw open and closed.
- [ ] All three versions stay within their limits, with at least half of each limit kept for the head.
- [ ] 22 blocky custom players with the stadium stay above 30 fps on the laptop with medium models.
- [ ] 22 blocky custom players with the stadium stay above 30 fps on the maintainer's tablet with low models. The maintainer runs this check.
- [ ] The 12 finished blocky players match `f436fe936` exactly, and smooth players export exactly the same files as at `470ef1723`.

## Constraints

- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use. For this page, use a laptop and a tablet size. Phones are out of scope.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. **Exception for this spike:** every branch stays on this computer. Nothing is pushed, posted or merged to `main` until the maintainer's IP check, because the repository is public.
- Every design is original. Nothing copies or resembles Games Workshop's art or symbols.
- Use our own models, sprites, hover art and sample pictures as references. Download nothing.
- Every player reads as an adult and no player is sexualised. The uniform, pose and camera are the same for everyone at every slider setting.

## Implementation Guidance

The test player session tries these and may improve them. After the maintainer's approval they are fixed for everyone.

- **Format.** Keep the part rules in `docs/specs/player-workshop-parts.md`, which is on the branch. Add a look to each part's address and record, so both sets sit side by side and smooth files don't move.
- **Reuse.** Start from the scripts in `style/human-final`, `human-team`, `orc-match` and `orc-team`. They hold the approved shapes and measurements. The models must be rebuilt as body, armour and head parts with shape changes for the sliders.
- **Paint.** Give the face enough of the picture that its pixels can't be seen. Keep body blocks near 1/80 of the player's height with hard edges, on a grid shared across seams.
- **Skeleton.** Keep the 17 existing names and order, and add the new joints after them. A clip without movement for a new joint leaves it at rest.
- **Choices.** Add Roar to the list without raising the save version, so existing saves and exports stay valid.
- **Lower versions.** Build each one on purpose. Do not shrink finished players automatically.

## How the work is split

Claude runs the Codex sessions from this computer, as in the first run. At most four run at once. Each has its own worktree and branch, starting from `spike/3d-blocky`, which itself starts at `470ef1723`.

| Step | Sessions | Starts when |
| --- | --- | --- |
| 1. Test players | One session builds the Human Lineman and Orc Lineman, the switch, the 21 joints and the part rules | The plan is approved |
| 2. First group | Rest of the Human kits · Rest of the Orc kits · Hair, beards and helmets · Page and pitch | **The maintainer approves the test players** |
| 3. Second group | Halfling · Goblin · Big Un · Ogre · Troll · Tattoos, accessories and face paint | Step 2 passes Claude's review |
| 4. Bring together | One session joins everything, runs the full checks and speed test, and fixes what they find | Step 3 passes Claude's review |

### The test players

Each has bare-headed and helmeted versions, three hairstyles (short, bold and hanging), one beard, the Grim and Roar mouths, and all three sliders at all three detail levels. The maintainer sees:

- Both beside the sample pictures and their finished blocky versions.
- Close-ups of the face, in both mouths, with and without the helmet.
- The slider extremes, and high, medium and low side by side.
- Both on the pitch at 30, 45 and 60 degrees, among today's teams.
- A working page to open, with the switch.

Changes are made in rounds until the maintainer approves. Nothing else starts before that.

### Review

Claude reviews every session before anything that depends on it starts, with up to three rounds of fixes in steps 2 to 4. Two lessons from the first run apply: audits always use the full 200 random players, and hair is checked from the side as well as the front.

### Running it

- **Time.** The first run took about six and a half hours, and its first session took about an hour with fixes. Expect one to two hours before the test players are ready to look at, and one night for steps 2 to 4.
- **Settings.** The same model, effort and automatic approval review as the first run. Sessions can write only inside their own worktree.
- **Saving work.** Approving this plan includes each session saving local commits on its own `spike/` branch. If Codex's approval check refuses a commit, Claude tests the work and saves it, and says so in the report.
- **Never.** No pushing, GitHub posts, merging to `main`, downloads, new software, or changes to the finished blocky or smooth players. Claude checks after every session that nothing was pushed.
- **Windows.** A restart is waiting, and Windows may do it between 3 AM and 9 AM. Restart the laptop before the overnight steps. Keep it plugged in, with the lid open and the Claude app running.
- **Stuck or out of allowance.** A session with no output for an hour is stopped and resumed once. If an allowance runs out, the run pauses with finished work saved.
- **Report.** Pictures of every player beside their finished blocky version, what passed, what didn't, and how to open it.

## Validation

- Create new or update existing regression tests as required.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the pitch tests, workshop tests, both type checks and the browser build.
- Run the 200-player audit for each position in both looks.
- Compare the finished blocky players with `f436fe936` and smooth exports with `470ef1723`.
- Record one 20-second speed run with 22 blocky custom players and the stadium.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- Approve the test players, then the finished set. This is the maintainer's taste.
- Speed and touch controls on the Android tablet, which needs the real device.

## Completion Notes

- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
- Make a private backup in `archive/` when the work is reviewed. It builds on the two earlier backups, so keep all three.
