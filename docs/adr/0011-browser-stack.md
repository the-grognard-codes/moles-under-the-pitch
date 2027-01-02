# Build the browser client with TypeScript, React and Vite

Status: accepted by the owner on 2026-09-06. Last changed on 2027-01-01. See [Changes](#changes).
Sources: [acceptance](../../.notes/overhaul-analysis/04-technology-and-decisions.md#adr-002-typescript-react-dom-interface-pixijs-board-vite) · [founding ADR consolidation](../specs/adr-founding-records.md) · [#610](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/610)

The browser client uses TypeScript, React and Vite. It draws the pitch's markings, controls and sprites with DOM and SVG, and the 3D pitch, players and ball with three.js.

## Decision

- **Code and interface:** TypeScript for browser code, React for forms, panels and roster editing, and CSS for layout. React was chosen for maintainability, because its component and state model fits the roster builder and panels.
- **Pitch:** DOM/SVG for the markings, controls and sprites. [ADR 0003](0003-coach-oriented-angled-pitch.md) defines the camera and targeting. Rendering stays behind a small board-view interface and never owns rules or connection state.
- **3D view:** three.js on WebGL 2, in two layers. The pitch is below the SVG ground markings, and the players and ball are above them. Input, focus and screen-reader text stay in the DOM.
  - The 3D code is a separate file, loaded only when a coach uses 3D.
  - Without WebGL 2, or after a model or 3D context fails, the match continues in sprites.
- **Model format:** binary glTF, with pictures as separate files. The hosted security rules block pictures stored inside the model file. Don't use compression that needs WebAssembly, because those rules block it too.
- **Tooling:** Vite on a supported Node release line. Node is not a game-server process.

[`package.json`](../../browser-client/package.json) holds the exact versions.

## Alternatives considered for the pitch

| Renderer | Strength | Why not |
| --- | --- | --- |
| PixiJS | Sprite and overlay scene graph with GPU rendering | The original choice. DOM/SVG passed the same review and live-match acceptance without a second renderer. Pixi needs a WebGL failure path and separate accessibility work, and it is a 2D renderer. |
| Phaser | Integrated 2D game framework | More framework lifecycle to coordinate with forms and server state |
| Canvas 2D | Small dependency surface | Needs its own hit testing, zoom, asset handling, redraw policy and accessibility bridge |
| One 3D layer for everything | One renderer and one picture | Markings drawn over it cross the players' boots and shirts. Moving every marking and control into 3D would repeat working code and lose its accessibility |

## Changes

### 2026-09-25T00:24:19-04:00 — Pitch renderer, provisional

- **Changed:** the owner provisionally selected DOM/SVG, pending integrated acceptance.
- **Previously:** PixiJS 8 with WebGL was preferred. DOM/SVG was kept for controls and an accessible companion view.
- **Why:** the renderer parity review.
- **Source:** [parity review](../../.notes/overhaul-analysis/m5-renderer-parity-review-2026-09-24.md). Local live-match acceptance followed on 2026-10-04: [report](../specs/coach-oriented-match-ui-acceptance.md)

### 2026-10-13T13:02:12-04:00 — Node version

- **Changed:** the frontend toolchain requires Node 26.
- **Previously:** Node 24 LTS.
- **Why:** local maintenance aligned every tool on one Node line.
- **Source:** [PR #272](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/272)

### 2026-11-23 — Pitch renderer, final

- **Changed:** DOM/SVG is the final renderer. The acceptance condition is closed.
- **Previously:** the choice was provisional.
- **Why:** integrated acceptance had passed.
- **Source:** [maintainer decision](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/612#issuecomment-7092566289)

### 2026-11-24T00:13:54-05:00 — PixiJS removed

- **Changed:** the client no longer includes PixiJS or the local parity route. Projected sprite review uses DOM images.
- **Previously:** the Pixi route was kept as comparison evidence.
- **Why:** the final renderer choice left it without a purpose.
- **Source:** [#615](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/615)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the body now states the current decision, and earlier text moved here. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0011-browser-stack.md)
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)

### 2027-01-01 — three.js for the 3D view

- **Changed:** three.js draws the 3D pitch, players and ball. DOM/SVG keeps the markings, controls and sprites.
- **Previously:** DOM/SVG was the only pitch renderer.
- **Why:** the maintainer chose 3D as the default angled view. In the sandbox, two 3D layers around the existing markings cost no more than one.
- **Source:** maintainer decisions recorded in [#899](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/899), based on the [sandbox outcome](../specs/pitch-3d-sandbox-outcome.md)
