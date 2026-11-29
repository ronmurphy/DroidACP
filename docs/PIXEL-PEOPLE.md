# Pixel People

Small pixel people, one per agent, posed by what the agent is doing. DroidACP shows them
above the message box, one per PlasmaLLM tab; TabDesk may show them too. The idea and the
design are the user's: "each Person is an Agent, and they each do different things, and
tapping an agent swaps to its chat."

## In DroidACP

- **Where:** a strip above the message box, when PlasmaLLM (companion protocol 8 or later)
  has two or more tabs with a chat. It hides while the keyboard is up, and scrolls
  sideways when there are many.
- **Tap** a person: opens that tab's chat. A chat another tab has only brings its tab to
  the front, so nothing stops, and no "Stop the agent's work?" question.
- **Long press:** a floating label with the tab's name, the agent and what it's doing, for
  a few seconds. TalkBack reads the same: "plasmaLLM (Claude): reading files". With
  PlasmaLLM's break room (protocol 19), it's a menu instead: the same name and doing, and
  *Take a break*.
- **The break room** (protocol 19): a couch at the strip's end (the `room` pose: `head none`
  and a grid of its own), with how many are on it. Those on a break sit there instead of on
  the strip, while their agents go on working. A tap lists them, each in its pose, with a
  spinner when its agent works; tapping one brings it back. PlasmaLLM keeps who's on a break,
  so the phone, the tablet and its window agree, and brings one back by itself when its tab
  asks for approval or comes to the front.
- **They move a little:** a thinking person's dots count up, a sleeper's Zzz rise, a
  painter's brush moves along the canvas, and people with their eyes open or up blink for
  150 ms every 4 s. There's no bobbing (it can make someone motion-sick). See
  [Animation](#animation).
- **The chat you're in** is highlighted. Its pose comes from what DroidACP sees of the
  chat itself (`ChatState.activity` in `core/.../people/Activity.kt`). The other tabs' poses
  come from PlasmaLLM's per-tab `activity` (protocol 9); before that, it's working or idle.

## On TabDesk's desktop

TabDesk's desktop can show the chat open in DroidACP as one big person, resizable like a
Folder View (the user's idea, 2026-11-29). DroidACP says what to show and TabDesk draws it
from its own copy of `sprites.txt`, so a new pose needs only the file. The link is
TabDesk's `docs/people-link.md`, version 1: TabDesk binds DroidACP's `PeopleService`
(action `com.droidacp.action.PEOPLE`) and calls `watch`, and DroidACP sends the whole state
as JSON at once and after every change, at most one every 250 ms (the newest when they're
up).

- **Who:** the open chat is DroidACP's one chat, wherever DroidACP is on screen. Its
  person is the strip's (`ChatState.desktopPerson` in `core/.../people/DesktopPerson.kt`,
  which uses the strip's `stripPerson`): the same look, fully worked out, its `colors` (the
  agent's key in `sprites.txt`), and `phase_id`, the tab's id or the session's, so it moves
  in step with the strip. A chat outside PlasmaLLM gets a default look for its folder, as a
  tab does.
- **What it says:** `pose` and `words` as above. While connecting or reconnecting it's
  `starting`, a failed connection is `error`, and a chat that stopped is `empty`, "not
  running". With no chat open, `chat` is null and TabDesk shows the `room`. `detail` is the
  running tool's title, as in the long-press menu.
- **The look's keys** are those of an agent's own `person`. `shirt` left out means the
  shirt in `colors`, and `letter` left out means no letter.
- **Only TabDesk's release build** may watch (its package, and its signing certificate's
  SHA-256), and DroidACP has a switch for it in Session settings, on by default.

## What the agent is doing, and its pose

The words are PlasmaLLM's per-tab `activity` vocabulary (protocol 9), which DroidACP also
uses for the chat on screen. Anything new is drawn as plain work, so a newer PlasmaLLM never
breaks an older DroidACP.

| Activity | Pose |
| --- | --- |
| `idle`, `waiting` (a wake_me is pending) | `sleep`: asleep in the chair, Zzz |
| `thinking`, `think`, `starting` | `think`: looking up, a thought bubble |
| `replying` | `talk`: pointing, a speech bubble |
| `read` | `book`: reading a book in the chair |
| `edit`, `delete`, `move` | `write`: at a desk with paper and a pencil |
| `search` | `search`: a magnifying glass |
| `fetch` | `fetch`: binoculars |
| `execute`, `tool`, `working` | `laptop`: on the laptop |
| `permission`, `signin` | `ask`: a hand up, "?" |
| `stopping` | `stop`: both hands up, "!" |
| `tablet` | `tablet`: holding a tablet |
| `subagent` | `helper`: a tiny copy of the same person beside them |
| `note` | `plane`: a paper plane (only that a note went out, never what it says) |
| `art` | `paint`: at an easel, painting a stroke under a small landscape, a palette in hand |
| `error` | `oops`: a sweat drop |
| `stopped` (the agent isn't running) | `empty`: an empty chair |

**Making art** (`art`, the user's idea, 2026-11-29): a running tool call is art when it's
an `edit` of a picture (`.png`, `.jpg`, `.jpeg`, `.gif`, `.webp`, `.svg`, `.bmp`, `.ico`)
or of a `sprites.txt`, found in its locations, its arguments' `file_path`, `path` or
`filePath`, or its title; or when a tool whose kind says nothing is named for making
pictures (`generate_image`, `image_gen`, `create_image`, `text_to_image`, `edit_image`, in
any case and with or without `_`, `-` or spaces); or when it's `pixel_person`, an agent
designing its own look. Reading or looking at a picture stays `read`, and the tablet stays
`tablet`. DroidACP works it out for the chat on screen (`Activity.isArt`). The other tabs
show it once PlasmaLLM sends `art`; until then they show what PlasmaLLM says (`edit` or
`tool`).

Ideas waiting for later, from all three agents: a coffee mug for a long command, a flask for
tests and a hammer for builds (from the tool's title), plan mode at a drafting table, a
message from the Claude app on a phone, the tablet's refusals told apart (a locked door, a
queue, an hourglass, a dark tablet), 🛑 hold on a bench by a stop sign, a d20 in D&D Beyond,
and animation (2 to 4 frames, stopped when unseen and with "remove animations").

## A person's look

Each agent designs its own Pixel Person once, from the options in `sprites.txt`, and keeps
it: "a legitimate Identity Pixel Person for the agent, how they see themselves." The choice
is stored with the agent's ID and reused in every pose. Until an agent has chosen, it gets a
default look that stays the same for its project folder, with the folder's first letter on
its shirt and its agent's colours as the shirt.

The agents' colours (the `agent` lines in `sprites.txt`) also make DroidACP's theme when *The
agent's colours* is chosen (Theme, in the ⋮ menu): the chat's agent's first colour leads, and
the one that stands out most against it is the accent.

PlasmaLLM keeps the choices: each agent calls its `pixel_person` tool once per project (only
the user can let it choose again, in PlasmaLLM's settings), and PlasmaLLM sends the look as
each tab's `person` in `_plasmallm/state` (companion protocol 10). DroidACP draws an id it
doesn't know as that part of the default look. An agent can also change its clothes once a
day with PlasmaLLM's `get_dressed`: the shirt, accessories, letter and, once PlasmaLLM
offers them, its bottom and its colour. Skin and hair stay as it designed them.

| Option | Ids |
| --- | --- |
| `skin` | `pale`, `light`, `medium-light`, `medium`, `medium-dark`, `dark` |
| `hair` | `short`, `long`, `bob`, `spiky`, `curly`, `bun`, `ponytail`, `mohawk`, `buzz`, `swoop`, `bald` |
| `haircolor` | `black`, `dark-brown`, `brown`, `auburn`, `ginger`, `blond`, `platinum`, `grey`, `white`, `blue`, `teal`, `green`, `pink`, `purple`, `red` |
| `accessories` (up to 2) | `glasses`, `roundglasses`, `sunglasses`, `cap`, `beanie`, `beret`, `headphones`, `bow`, `flower`, `headband`, `crown`, `earring`, `bowtie`, `scarf`; for the holidays, `santahat`, `antlers`, `earmuffs`, `partyhat`, `rednose` |
| `letter` | `A`-`Z`, `0`-`9`, or none |
| `shirt` | `red`, `orange`, `yellow`, `lime`, `green`, `teal`, `cyan`, `blue`, `navy`, `purple`, `pink`, `maroon`, `brown`, `grey`, `black`, `white`, or none (the agent's colours) |
| `bottom` | `pants` (the default), `shorts`, `skirt`, `dress` (in the shirt's colour, down to the knees) |
| `bottomcolor` | `navy` (the default: everyone's pants before there was a choice), `red`, `orange`, `yellow`, `lime`, `green`, `teal`, `cyan`, `blue`, `purple`, `pink`, `maroon`, `brown`, `grey`, `black`, `white`, `denim`, `khaki`; for pants, shorts and skirts |

Any agent may wear any of them: the user asked for "any gender of clothes", and for some for
the holidays (2026-11-28). They're its own choice, and nobody has to dress up.

Each person stands on a short bar in its agent's colours, so people from different agents
stay apart whatever they wear. The idea is the user's: "the bar ... frees up the shirt for
y'all to customize." The bar is in every pose, even the empty chair of an agent that isn't
running.

| Agent (its ACP `agentInfo` name contains) | Bar (and shirt, until one is chosen) |
| --- | --- |
| `claude` | Anthropic's clay orange |
| `gemini` | Google's four colours (side by side on the bar, stripes on a shirt) |
| `codex`, `openai` | near black |
| `copilot` | purple |
| `qwen` | violet |
| `mistral`, `vibe` | orange and yellow stripes |
| `deepseek` | blue |
| `opencode` | terminal grey |
| `goose` | white |
| `ollama`, `llama`, `lmstudio` (local models) | grey |
| anything else | plain white |

## The sprite file

`core/src/main/resources/com/droidacp/core/people/sprites.txt` is the one description of
the people: the palette, the options, the head, hair and accessories, the bottoms (whose
grids stand in for the shared legs), shared parts (torsos, legs, the chair), the poses and
their bubbles, and a 3 x 5 font for the shirt's letter. Its
format is described at its top. It's plain text so other apps (TabDesk) can draw the same
people from the same file.

- **DroidACP's reader:** `core/.../people/PixelPeople.kt` (`render(pose, look)` gives 32 x 32
  ARGB pixels); `app/.../ui/PeopleStrip.kt` draws them at a whole number of screen pixels
  per sprite pixel, with no smoothing.
- **Looking at them while drawing:** `python3 -I tools/pixelpeople/preview.py out.png`
  draws every pose; `sheet=looks` draws every hair style, accessory, shirt, bottom and
  bottom colour; `poses=think:talk scale=10` draws a few bigger; `bottom=skirt
  bottomcolor=denim` dresses them.
- **Animation:** see below. `preview.py out.gif` animates the sheet; `now=<ms> tab=<id>`
  draws one moment.
- **Tests:** `PixelPeopleTest` draws every pose and option, and checks the shirts, the
  bottoms (navy pants until chosen, a dress in the shirt's colour), the default looks, the
  activity of a chat and the strip's people.

## Animation

Designed with ofr's Claude (OFR's own text sprites animate the same way), as simple as it
could be:

- **Frames, in `sprites.txt`.** A `part` or `sign` may have `frame` blocks after its grid,
  each the grid's height by its widest row. A frame says only what changes from the one before
  (a letter paints, `.` clears, `_` keeps), and `fps <n>` says how fast (4 if absent). The face's
  `blink <closed ms> <every ms> <eyes...>` closes those eyes for a moment. So far: `sign dots`
  (one dot, two, three, at 2 a second), `sign zzz` (nothing, the small z, then both, at 1 a
  second), `blink 150 4000 open up`, and `part paint-arm` (below).
- **The painter** (`paint`, 2026-11-29, from ofr's advice): its torso is `torso-point-left`
  without the forearm, and `part paint-arm` draws the forearm, hand, brush and stroke, so `.`
  shows the canvas behind them. 12 frames at 4 a second, a 3 s loop:
  - **0–3:** the brush moves one cell a frame, never more while it touches the canvas, and
    the stroke grows behind it, where the ferrule just was.
  - **4–5:** holds, as the painter looks at the stroke.
  - **6:** the brush and hand lift one cell.
  - **7:** they jump back over the start, still lifted, and the stroke clears under that
    bigger move.
  - **8:** a hover.
  - **9–11:** touch down and paint again, back to the still (the stroke of 4).

  Only the arm, brush and stroke change; the body and head never do
  (`PixelAnimationTest.thePainterMovesOnlyTheArmBrushAndStroke`). The frames come from
  `tools/pixelpeople/paint_frames.py`, which places each piece, so every step is exactly
  one cell.
- **Still is unchanged.** The grid is frame 0, and a still person (animation off, or an app
  that doesn't animate) shows exactly the drawing it always did. Readers that don't animate
  read the frame blocks as plain lines and ignore them. `PixelAnimationTest` checks that every
  pose and look draws pixel for pixel as the file without its frames does.
- **The clock alone decides.** A person's phase is fnv1a32 of its PlasmaLLM `tabId` (its
  `sessionId` without one), and the frame is `((now_ms + phase) * fps / 1000) mod frames`,
  with whole numbers only. So the phone, the tablet and the laptop show the same frame
  without talking to each other, and people don't blink together. The formula and test values
  are at the top of `sprites.txt`.
- **No clock when nothing moves.** `PixelPeople.moment(pose, now, phase)` says each moving
  part's frame and whether it's blinking (a cache key for the picture), and `nextChange` says
  when that next changes, or null for a still pose. The strip (`rememberMoment` in
  `PeopleStrip.kt`) sleeps until then (a second at most), works the moment out again from the
  clock each time it wakes, so a clock that jumps settles at once, and runs only while DroidACP
  is in front with the strip on screen. People on a break and the room stay still.
- **Android's *Remove animations*** (`ValueAnimator.areAnimatorsEnabled()`, read each time
  DroidACP comes to the front) keeps everyone still.
- **A bad frame stays still.** A frame of the wrong size makes its whole part or sign still,
  since the frames after it build on it, and a bad `fps` or `blink` line falls back to 4 or
  to no blink. `PixelPeople.problems` lists them, `PixelAnimationTest` wants none, and
  `preview.py` stops on them.
