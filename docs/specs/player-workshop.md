# Feature: Player workshop for custom 3D players

**Tier: complex.** New modular models for 12 positions, a new page, and three detail levels that must stay in step.

Status: approved by the maintainer on 27 December 2026, including the overnight run. Part of the 3D spike in #873 and #875. Not mirrored to GitHub.

## Abstract

A page in the 3D sandbox where a coach builds a custom player, in the way a role-playing game lets you create a character. It covers all 12 Human and Orc positions in the smooth chibi style. Three sliders shape the player, and pickers choose the face, skin, hair, beard, helmet, tattoos and accessories. Coaches can roll random players, save them in the browser and field them on the sandbox pitch.

## Objective

- Let a coach make a player who is recognisably theirs while the position stays readable on the pitch.
- Build one modular set of bodies, armour, hair and extras, so new teams can reuse it later.
- Give every saved player a high, medium and low version that show the same choices.

## Context / Existing Behavior

- The smooth style exists for one player, the Orc Lineman on `spike/3d-chibi` at `f55ac894e`. He is one fixed mesh of about 60,000 triangles. His skin, hair and gear colours are baked into one picture. Only the two team colours can change, through `chibi-paint.ts` and the red and green mask channels.
- His scripts are in `assets/game/scripts/blender/chibi/`. The face is built from formulas in `bust.py`, so its shape can be varied in code.
- The sandbox is on `spike/3d-sandbox` at `f436fe936`. It has the Gatehouse stadium, both finished blocky teams, hover cards and a football. Both branches change `browser-client/prototypes/pitch-3d/clips.ts`, so joining them needs a hand-made merge.
- All models share 17 joints and five clips: `idle`, `run`, `block`, `knockdown` and `prone`. Each vertex follows one joint.
- Painted hover card art exists for all 12 positions. Ten are in `assets/game/teams/<human|orc>/batches/roster-bust-redesign-v1/originals/`. The two Blitzers are in `blitzer-bust-redesign-v3/originals/`.
- Measured speed: the laptop ran 22 smooth Orcs of 60,000 triangles at about 48 fps with the stadium. The maintainer's tablet (Mali-G52 MC2) ran 22 players at 55 fps with 4,000 triangles each, 16 fps at 15,000 and 10 fps at 30,000, without the stadium or outlines. The stadium adds about 193,500 triangles and has not been timed on the tablet, so the tablet target below is not proven yet.

## In Scope

- All 12 positions on seven bodies.

| Body | Positions |
| --- | --- |
| Human | Lineman, Thrower, Blitzer, Catcher |
| Orc | Lineman, Blitzer, Thrower |
| Big Un | Big Un Blocker |
| Goblin | Goblin Lineman |
| Troll | Troll |
| Halfling | Halfling Hopeful |
| Ogre | Ogre |

- The workshop page, laid out as in `target/3d/workshop/screen-a.png`.
- Random rolls, section locks, undo and redo.
- A gallery of saved players in the browser, with file export and import.
- Custom players on the sandbox pitch, a Random team button and hover card pictures.
- High, medium and low models of every saved player.

## Out of Scope

- The real game client, server, accounts and match data.
- Other teams, other skin groups and unnatural skin colours.
- Changing armour, pads, boots or team colours for one player.
- Copying a look between different bodies.
- Showing custom looks on sprites. Coaches who play with sprites see the standard sprite.
- Phones.
- Any change to the finished blocky players. They stay the default teams.

## Functional Requirements

### Sliders

- There are three sliders with five stops each: Build, Masculine and Feminine. They stay on screen in every section.
- **Build** runs from slight to hulking. Its middle stop is the position's standard size. It mostly changes width and muscle, with a little height.
- Each position has its own Build range. No player leaves their square, and the ranges keep the order of the positions: a hulking Lineman stays smaller than a slight Big Un, and a hulking Goblin stays smaller than a slight Orc.
- **Masculine** runs from none to full. It adds muscle, slopes the forehead, strengthens the brow and jaw, and enlarges tusks on bodies that have them.
- **Feminine** runs from none to full. It softens the face, enlarges the eyes slightly, and gives the player an obvious bust under the uniform.
- Masculine and Feminine are independent. Both at none looks androgynous, and both at full shows both sets of features at full strength. Neither limits any other choice.
- Everyone wears the same full uniform at every setting. The Ogre wears a jersey and the Troll wears the chest plate from his hover card. Every player reads as an adult, including Halflings and Goblins.

### Choices

| Section | Options |
| --- | --- |
| Face | About six each of face shape, eyes, nose, mouth and ears, plus an eye colour. Tusks for Orcs, Big Uns, Goblins, Trolls and Ogres, including none |
| Skin | 12 swatches for each group. Humans, Halflings and Ogres: natural tones from very pale to very dark. Orcs, Big Uns and Goblins: greens from pale olive to near black. Trolls: greys, stone and mossy greens |
| Hair | 26 styles, listed below |
| Hair colour | 10 natural swatches, 10 bright swatches and a free colour picker |
| Streaks | None, front streak, tips or all over, with their own colour |
| Facial hair | None, stubble, moustache, handlebar, goatee, Van Dyke, chinstrap, mutton chops, short beard, full beard, long beard, braided beard |
| Helmet | None, classic cage, winged, spiked, horned Orc, Goblin cap, open-faced leather |
| Tattoos | 16 original designs. One in each place: face, neck, each upper arm, each forearm, and the legs on players who show them |
| Tattoo colour | One colour for all of a player's tattoos, from swatches or a free picker |
| Accessories | One choice in each slot, all usable together. Ears: studs, hoops, plugs, bone. Nose: stud, ring, septum ring, bone. Eyes: eyepatch or missing eye on either side. Scars: six. Mouth: gold tooth, broken tusk, tusk rings. Face paint with its own colour |

- **Hairstyles.** Short: bald, buzz cut, crop, side part, slicked back, curly top, afro, flat top. Bold: spiked mohawk, swept mohawk, undercut, topknot. Long: shoulder length, long and loose, long waves, big curls, high ponytail, low ponytail, messy bun. Traditional: short locs, long dreadlocks, cornrows, box braids, twin braids, warrior braid, beaded braids.
- Every hairstyle, beard, helmet and accessory fits every body, except choices that need a feature the body lacks, such as tusk rings on a Human. Those are hidden.
- Beards and eyebrows match the hair colour unless the coach changes them.
- Helmets use the team colours. Ponytails, braids and dreadlocks come out of the back, long hair falls below the rim, and short hair is hidden.
- The position fixes the armour, pads and boots. Team colours and the number come from the team.
- A tattoo that the armour would hide shows a short note beside it.
- Hair, helmets and tattoos use picture tiles. Smaller sets use left and right arrows.

### Random and Classic

- **Random** keeps the sliders and rolls everything else. **Surprise me** rolls the sliders too. Every section and the sliders have a lock, and locked parts never change.
- A new player starts as a random roll with Build in the middle. Masculine or Feminine is in the middle and the other is at none, with an even chance of each.
- Rolls stay believable: mostly natural hair colours, up to three tattoos and up to two accessories. A coach can always pick more by hand.
- Random suggests a name from an original list for each race. The coach can type their own.
- **Classic look** loads the original character for the position, matched to their hover card.

### Viewing

- The coach can turn the player, zoom, and switch between full body and close-up. Buttons play idle, run, block, fall and throw.
- The team colours can be changed for the preview without changing the player.

### Saving

- A save stores the list of choices, the name, the position and a version number. The models are built from it. The same saved choices always rebuild the same player.
- **My players** shows a picture, name and position for each. The coach can rename, copy, delete, export and import.
- Saves live only in that browser. The page says so and suggests exporting.
- A look can be copied between positions that share a body. The armour changes and the person stays the same.
- Saving also makes a hover card picture of the head and shoulders, at the angle of the painted cards.
- The coach can export the high, medium and low models as GLB files.

### Pitch

- A saved player can fill any matching slot on either sandbox team. **Random team** fills a side with 11 new players in a legal mix of positions.
- Hovering over a custom player shows their name and hover card picture.

### Detail levels

| Version | Most triangles, everything included | Used for |
| --- | ---: | --- |
| High | 60,000 | Workshop and hover cards |
| Medium | 15,000 | The pitch on computers |
| Low | 4,000 | The pitch on tablets |

- All three show every choice the coach made. Lower versions lose only fine detail.
- The sandbox picks a version for the device, and a switch overrides it.

## Acceptance Criteria

- [ ] Each of the 12 Classic looks reads as the same character as their hover card, side by side.
- [ ] Each body holds its shape at all 125 slider combinations, with no holes, torn paint or parts poking through in the standing pose.
- [ ] 200 random players for each body show no gaps, and no hair or ears poking through helmets, standing and at sampled moments in every clip.
- [ ] Every hairstyle and beard is shown with every helmet on every body in a picture sheet.
- [ ] Saving, reloading the page and importing an exported file each rebuild an identical player.
- [ ] Locked sections never change in 1,000 rolls.
- [ ] All three versions stay within their triangle limits for every random player tested.
- [ ] 22 custom players with the stadium stay above 30 fps on the laptop with medium models.
- [ ] 22 custom players with the stadium stay above 30 fps on the maintainer's tablet with low models. The maintainer runs this check.
- [ ] The finished blocky teams draw exactly as before, and the existing pitch tests pass.

## Constraints

- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use. For this page, use a laptop and a tablet size. Phones are out of scope.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. **Exception for this spike:** every branch stays on this computer. Nothing is pushed, posted or merged to `main` until the maintainer's IP check, because the repository is public.
- Every tattoo, name, helmet and symbol is original. Nothing copies or resembles Games Workshop's art or symbols.
- Use our own hover card art and sprites as references. Download nothing.
- No player is sexualised. The uniform, pose and camera are the same for everyone.

## Implementation Guidance

The first session tests these choices and may improve them. After that they are fixed for everyone.

- **Player recipe.** One small JSON record holds every choice, with a version number. The page, random rolls, saves, tests and exports all use it.
- **Bodies.** Each body is one mesh with shape changes for the sliders and faces, on the shared 17 joints. Each position adds an armour set that carries the same body shapes, so it still fits when the sliders move.
- **Shared parts.** Hair, beards, helmets and accessories are modelled once on a standard head. Named landmarks on each head place and scale them, with a small correction for each body where needed.
- **Colour.** The paint stores light and shade. A mask marks skin, hair, streaks and the two team colours, and the browser tints each one. Tattoos and face paint are drawn into fixed areas of the skin that every body shares.
- **Assembly.** The browser joins the chosen parts into one mesh and one picture for each player, so 22 players stay cheap to draw. Skin hidden under armour is left out.
- **Detail levels.** Each part ships in three versions with its own share of the triangle limit. Do not shrink finished players automatically.
- **Tablet speed.** If the tablet misses 30 fps, try a lighter stadium there before making the players plainer.

## How the work is split

At most four Codex sessions run at once on the laptop. Each has its own worktree and branch, and only edits its own files.

| Step | Sessions | Starts when |
| --- | --- | --- |
| 0. Smooth Orc check | None. Claude reviews `f55ac894e` against the approved proportions picture, and sends him back for fixes first if he misses | The plan is approved |
| 1. Foundation | One session joins the sandbox and the smooth Orc, sets the recipe and part rules, and proves them on the Orc Lineman with one hairstyle, one helmet, one tattoo and all three sliders | Step 0 passes |
| 2. First bodies | Human body · Orc body · Workshop page · Hair, beards and helmets | Step 1 passes review |
| 3. Other bodies | Halfling · Goblin · Big Un · Ogre · Troll · Tattoos, accessories and face paint | Step 2 passes Claude's review. The maintainer's check 1 follows in the morning |
| 4. Bring together | One session joins everything, runs the 200-player checks and the speed test, and fixes what they find | Step 3 passes review |

### Review

Claude reviews every session before anything that depends on it starts. It compares pictures with the hover cards, runs the tests and tries the page. A session that misses gets a list of fixes, up to three rounds. After that its best version is kept, the problem is written down, and work that doesn't depend on it carries on.

The maintainer has three checks:

1. The Human and Orc bodies, with faces and slider extremes. The overnight run does not wait for this one, so changes from it become fix rounds for the other bodies too.
2. The other five bodies beside their hover cards.
3. The whole workshop, by making players.

## Overnight run

Claude starts the Codex sessions from this computer, waits for each one to end, reviews it, and then sends fixes or starts the next step. A trial on 27 December proved each part: starting a session, Blender, the graphics chip in a browser, commits in a worktree, sending fixes back to the same session, and two sessions at once.

- **Settings.** The same model, effort and automatic approval review as the maintainer's own 3D sessions, which can write only inside their own worktree without a review.
- **Limits.** At most four sessions at once. Each has its own worktree, branch and port numbers.
- **Time.** Earlier 3D turns took 6 to 68 minutes, usually about 30. The whole plan is roughly 7 to 10 hours, so step 4 may run into the next day.
- **A stuck session.** Claude looks in every 30 minutes. A session with no progress for an hour is stopped and resumed once. If it sticks again, its work is kept, and anything that doesn't depend on it carries on.
- **Running out of allowance.** If Codex's or Claude's allowance runs out, the run pauses with all finished work committed, and picks up from there.
- **Never overnight.** No pushing, GitHub posts, merging to `main`, downloads, new software or changes to the finished blocky players. Claude checks after every session that nothing was pushed.
- **Morning report.** Pictures of every body beside its hover card, what passed, what didn't, and how to open the workshop.

Before the run starts, the laptop needs a restart for a waiting Windows update. Windows may otherwise restart itself between 3 AM and 9 AM. The laptop must stay plugged in with its lid open and the Claude app running.

## Validation

- Create new or update existing regression tests as required.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the pitch tests, the new workshop tests and the browser type check.
- Compare the blocky teams' pictures and model files with `f436fe936`.
- Record one 20-second speed run with 22 custom players and the stadium.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- Speed and touch controls on the Android tablet, which needs the real device.
- The three art checks above, which are the maintainer's taste.

## Completion Notes

- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
- Refresh the private backup in `archive/` when the work is reviewed.
