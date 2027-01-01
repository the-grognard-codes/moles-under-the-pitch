# Feature: Full 3D crowds for Old World Classic and Badlands Brawl

Issue: [#898](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/898)

**Tier: complex.** The size standard, the way heads are built and the texture budget apply to every later race and stadium.

## Abstract

Build complete 3D crowds and stadiums for two leagues, Old World Classic and Badlands Brawl. Each crowd gets bodies in three sizes, heads made for those sizes with three expressions, and things to hold: mugs, food, banners and foam fingers.

This is the next checkpoint for the 3D modeling work. It follows the sandbox in #873 and the player models in #875.

## Objective

The 3D spike has reached its first usable stage: six Human and six Orc positions that move, a stadium, and a crowd on both sides. The crowd is a sample, though. This item records what a finished one needs, so the work can be picked up without working it out again.

## Context / Existing Behavior

All of this is in the local pitch lab, committed on the local `spike/3d-meshy` branch. It is not pushed yet, and no production code uses it.

- **Crowd today:** 710 fans, drawn from six Human bodies with seven heads and three Orc bodies with three heads. Each body has seven poses: three standing and four seated. Every head has one expression.
- **Heads are the wrong size on many bodies.** Heads and bodies are mixed freely within a race. Only the neck is stretched to fit, and the head keeps the size it was modeled at. Necks differ by up to 2.5 times within a race, so small heads land on big bodies and the other way around.
- **No secondary races.** There are no Goblin, Halfling or Dwarf fans yet.
- **Empty hands.** The older blocky fans had tankards, scarves and a drummer. The new ones hold nothing.
- **Old World Classic:** the wall and torch columns are finished in the new style. The stands, gate, stairs, benches, banners and barrels are still the earlier scripted versions.
- **Badlands Brawl:** there is no 3D stadium and no approved concept picture. The four [round-three concepts](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/main/assets/game/references/stadiums/concept-round-3/README.md) cover Old World Classic, gothic, elven and jungle venues. #198 holds the written art direction.
- **Speed today:** 592,551 triangles and about 5 ms a frame at 1920 × 1080 on the Windows laptop, against about 2 ms with the earlier stadium. The Android tablet has not been measured.

### What we know about building heads

| Route | Result so far |
| --- | --- |
| Meshy, one picture per piece | Good bodies and heads. Meshy's list price is 40 credits for a painted low-poly model |
| Meshy, one picture with four heads stacked in a column | Failed. The heads merged into one head on a long pole |
| Meshy, one picture with separate heads spaced out on a sheet | Not tried |
| TRELLIS.2 on the laptop | Works for heads, 112 to 247 seconds a piece. Colors come out dark and the facets soft |
| Pixal3D on the laptop | Closer to the drawing than TRELLIS.2 on both pieces tried, and faster at 66 to 96 seconds |

Both laptop routes need one picture per head, and a face on a whole body comes out rough. Thinning a head to about 300 triangles has to protect the face, because one test head lost most of its mouth.

## In Scope

### Models for each race

| | Main race (Human, Orc, Elf and so on) | Secondary race (Goblin, Halfling, Dwarf and so on) |
| --- | --- | --- |
| Body sizes | Small, medium, large | Small, medium, large |
| Outfits for each size and sex | 3 | 1 |
| **Bodies** | 3 sizes × 3 outfits × 2 sexes = **18** | 3 sizes × 1 outfit × 2 sexes = **6** |
| Heads for each size and sex | 6 | 3 |
| Expressions for each head | Cheering, watching, angry | Cheering, watching, angry |
| **Heads** | 6 × 3 sizes × 2 sexes × 3 expressions = **108** | 3 × 3 sizes × 2 sexes × 3 expressions = **54** |

A crowd with one main and one secondary race needs 24 bodies and 162 heads. The two crowds in this checkpoint need 48 bodies and 324 heads.

### Everything else

- Crowd items: mugs of beer, stadium food, banners, big foam fingers and similar.
- A repeatable way to build many heads at once.
- Old World Classic with its remaining pieces in the new style.
- A Badlands Brawl stadium from modular pieces.

## Out of Scope

- Player models. #875 covers them.
- Use in live matches, and which match events change the crowd's mood.
- The decision for or against 3D. That stays with #873 and its ADR.
- Crowds and stadiums for other leagues.
- The full intellectual property review, which happens before any model is published.

## Functional Requirements

### Sizes and heads

- Write down one standard for small, medium and large, for each race and sex: body height, head size and neck size.
- Every head belongs to one race, sex and body size. The crowd never puts it on another size.
- All heads of one size fit all bodies of that size without stretching the neck.
- The three expressions of a head are clearly the same person, with the same hair, skin and size. Changing expression changes nothing else.
- The outfits for one size and sex differ in shape, not only in color. Jersey, tunic, vest, and shirt with pants are all in use already.
- Shirts, trim, hair and skin can be recolored separately. Team colors apply without a separate file for each color.

### Poses and items

- Every body keeps the seven poses, and sits, stands and climbs on the bench without cutting into it.
- Most fans sit, about 10% stand, and one or two in each section stand on the bench.
- Each pose marks where a hand can hold something. Items attach there and follow the arm.
- Items suit the pose. A banner or foam finger goes with a raised arm, and a mug works in a resting hand.
- Banners and foam fingers take the team's colors. All designs are original, with no real team or brand marks.

### Crowds and stadiums

- Old World Classic has a Human main crowd. Badlands Brawl has an Orc main crowd.
- Secondary fans sit among the main race in the same team colors.
- Each stadium keeps the shared layout, so the pieces can be swapped for another league.
- The pitch stays easy to read against the crowd in every view.

## Acceptance Criteria

- [ ] The maintainer has chosen how heads are built, based on a small test.
- [ ] A size standard exists for each race and sex, and a check reports any head or body that breaks it.
- [ ] Humans and Orcs each have 18 bodies and 108 heads.
- [ ] The secondary race of each crowd has 6 bodies and 54 heads.
- [ ] No fan in either stadium wears a head made for another size, sex or race.
- [ ] The lab can switch the whole crowd between cheering, watching and angry, and every fan stays the same person.
- [ ] Mugs, food, banners and foam fingers appear in the crowd, held in a hand.
- [ ] Nobody cuts into a bench, step or wall, and neighbors only touch lightly.
- [ ] The maintainer has approved a Badlands Brawl concept picture.
- [ ] Both stadiums are complete in the lab, each with its own crowd, and the maintainer approves the look.
- [ ] Frame times are recorded on the Windows laptop and the Android tablet. The floor is 30 frames a second.
- [ ] A short guide records the steps, time and cost for each race, so the next league can follow it.

## Constraints

- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. In a dispatched run, the dispatcher owns Git and all GitHub writes. It creates the branch, commits, pushes, and opens the PR. Do not merge the PR or enable auto-merge. The maintainer merges after review.
- Do this work in an interactive session with the maintainer. It needs Blender, outside modeling tools and frequent visual feedback, which the automated worker doesn't have.
- Get the maintainer's approval before every paid build.
- Keep the approved faceted look: flat planes, with colors that change on sharp edges.

## Implementation Guidance

### Settle first

- **Secondary races:** which one joins each crowd? Goblins are the natural choice for Badlands Brawl. Old World Classic could take Halflings, Dwarfs or both. A second secondary race adds 6 bodies and 54 heads.
- **Existing models:** decide which of the nine bodies and ten heads fit a size and can stay.

### Heads

Test one small set before building anything in bulk, for example the medium male Human heads. Compare:

1. **A sheet in Meshy.** Draw the heads side by side like parts on a model kit frame, with wide gaps and nothing touching or stacked. One build then gives several heads, and a script separates them.
2. **The laptop route.** Improve TRELLIS.2 or Pixal3D, mainly by matching colors part by part and protecting the face when thinning. A crowd's 162 heads would take about 3 to 4.5 hours with Pixal3D, going by the two pieces timed.
3. **Expressions from one head.** Build each head once and reshape its mouth and brows for the other two expressions. This cuts a main race from 108 head builds to 36, and keeps the face the same by design. It can be combined with either route above.

Building every piece separately in Meshy would take about 7,440 credits for one crowd and 14,880 for both. That is why the head route comes first.

### Textures and speed

- Triangles depend on the number of fans, so more variety does not add many. Textures and draw calls do grow with variety.
- Today each fan file has its own two 512 × 512 pictures, about 2.8 MB of graphics memory. With a set for every body and head, one crowd would need about 520 MB. Put heads and bodies on shared sheets before building in bulk.
- Measure the tablet early, with the current crowd.

### Suggested order

1. Size standard and head test.
2. Humans, then the first secondary race, then crowd items.
3. The remaining Old World Classic pieces.
4. Badlands Brawl concept picture, stadium pieces, Orcs and their secondary race.

### Smaller leftovers from the current crowd

- The big Orc's vest stretches toward his raised arms.
- Some collars have ragged edges up close.

## Validation

- Create new or update existing regression tests as required.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the applicable checks: `mvn test` for Java, `npm test --prefix browser-client` for browser unit tests, `npm run test:browser --prefix site` for headless browser suites, and the Static delivery CI checks for assets and Hosting artifacts.
- Before handing this back for visual review, check affected live-play, replay, and recovery paths, and update assertions tied to the changed appearance or timing.
- Check every fan for cutting into benches, steps and walls, and for the right head size.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- Approve the look of each set of bodies and heads, each stadium and the Badlands Brawl concept picture. These are art decisions.
- Run the frame-time measurement on the Android tablet. It needs the real device.

## Completion Notes

- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
