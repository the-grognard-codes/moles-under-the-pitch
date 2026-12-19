# Match event emblems

These assets are used in the #565 match splashes. The existing mole referee from Argue the Call is reused for Get the Ref. Weather cards soften the edges of the existing condition sprites over the animated effects. Half-time and End of Match share a metal sports whistle and starburst animation.

`whistle.png` was created with the built-in ImageGen tool and exported to a transparent 192×192 canvas. The generation prompt follows.

Create a single original emblem for a fantasy sports match event card: a recognizable normal modern metal referee pea whistle, a handheld sports whistle, with a straight short mouthpiece and rounded resonator body showing the rectangular air opening, and a small metal attachment ring. Three-quarter side view, diagonal with mouthpiece toward upper right, readable blocky silhouette at 42 pixels. Brushed silver and pale cool highlights with dark navy pixel outlines and a hint of warm reflection. Chunky hand-placed 16-bit pixel art, crisp block pixels, compact centered composition with a generous transparent perimeter, on true alpha transparent background. No text, no letters, no logo, no lanyard, no sound lines, no framing or scenery.

## Kickoff art export

The nine transparent kickoff PNGs are original assets created with the built-in ImageGen tool. The runtime exports are fitted to 192×192 canvases with alpha preserved and mirrored to the browser assets by the existing sync script. Brilliant Coaching uses the base tactics sheet. Solid Defence, Quick Snap and Charge adapt its play diagram.

Shared generation prompt:

An original transparent PNG emblem for a fantasy sports game's event splash. Chunky hand-placed 16-bit pixel art with wide shapes and a dark navy 1-2 pixel outline, limited palette, compact silhouette, clean edges readable at 44 pixels. Single centered subject group entirely inside the square canvas, generous transparent perimeter. True alpha, no background panel, no text, no border around the canvas, no logos.

- `kickoff-stopwatch.png`. A mechanical sideline stopwatch shown straight on, brass crown and brass bezel, pale cream face and a single dark hand angled up, with two tiny amber click marks. Icon unmistakable as a stopwatch.
- `kickoff-tactics.png`. An overhead football coach's play-planning sheet. Small warm parchment clipboard with dark pitch lines, a few distinct bold blue X and O marks, two clear directional arrows showing planned movement. Large diagram symbols, no written words, no tiny decoration.
- `kickoff-high-kick.png`. Side-view flat silhouette of one helmeted fantasy football player, waist-up, hands raised to catch one descending brown oblong football. Big readable separation between the falling ball and waiting hands, a pair of short downward gold motion ticks. Slate-blue silhouette with light edge accents.
- `kickoff-dodgy-snack.png`. An unappetizing ballpark hot dog in a sagging pale bun, wrinkled greenish-brown sausage and a sloppy dab of mustard, in a slightly greasy paper tray. Cartoon ickiness, no gore, only one hot dog.
- `kickoff-pitch-invasion.png`. A compact group of three rowdy adult fantasy-football supporters seen from waist up spilling forward. One broad bare-chested fan wears a horned helmet and has a painted gold stripe across his chest. The two companions raise a wooden mug and a dark green glass bottle. Exaggerated cheering faces, lively messy shapes, warm stadium colours, no injury or violence.
- `kickoff-cheering-fans.png`. Two cheerful adult fantasy sports supporters lifting a short blue and gold fan scarf high overhead, both fully dressed, shoulder-up, broad smiles. A united chant gesture. Scarf has simple colored bands, no letters or text. Readable crowd icon focused on the raised scarf.

Shared edit prompt for the remaining diagrams:

Preserve the reference image's exact centered clipboard scale, warm parchment, brown board, silver clip, pitch markings, dark navy outline, chunky 16-bit pixel art, and transparent surrounding canvas. Same palette except the specified arrows. No written text or logo. This is an original game UI emblem.

- `kickoff-solid-defence.png`. Change only the inked play on the paper. Show a tight horizontal four-X defensive line below the middle stripe, with two short amber inward-pointing arrows and two small blue O attackers above. The center space stays open; defensive re-formation should be easy to see at icon size.
- `kickoff-quick-snap.png`. Change only the inked play on the paper. Show three blue O players just below midfield, with three short amber arrows starting beside the O marks and ending one square to the left, one square forward and one square to the right. Show three blue X players held in a line above. The short, one-square routes should be easy to see at icon size.
- `kickoff-charge.png`. Change only the inked play on the paper. Show two blue X players at bottom and their long upward amber arrow routes cutting toward the opposing line, with two blue O players held above. One arrow straight up, the other diagonally in. Emphasize the long advance with thick legible arrowheads.

High Kick follow-up edit:

Edit only the player figure of this existing original pixel-art High Kick emblem. Render the entire helmet, torso, arms and gloved hands as one flat solid readable slate-blue player silhouette. Use at most one lighter slate-blue edge highlight, with zero interior detail, zero visible skin color, and no colored jersey stripes. Preserve the player outline and its reaching pose, hands silhouette and clear spacing to the ball. Keep the small brown football and gold downward motion marks as they are. Keep the centered square framing, crisp block pixels, and truly transparent background. No text or new objects.

## Changing Weather (#647)

`kickoff-changing-weather.png` combines a rising sun, a cloud, rain and a snowflake in one neutral emblem. The [approved review image](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/808#issuecomment-7861851296) was already a transparent 192×192 PNG. We used it unchanged and mirrored it with `npm run assets:sync`. The separate weather card uses the resulting condition’s sprite.

Burst and weather masks are shared geometric pixel assets. CSS tints them and animates transform and opacity.
