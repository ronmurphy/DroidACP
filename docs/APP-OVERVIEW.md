# DroidACP: how it works, what works, what's next

A briefing for another developer (or another Claude) who wants to understand
DroidACP, connect a desktop app to it, or improve it. It describes the code on
`main` as of late November 2026. Where this document and the code disagree, the
code wins.

## What it is

DroidACP is an Android app for chatting with coding agents. It speaks the
**Agent Client Protocol** (ACP, <https://agentclientprotocol.com>), the same
protocol editors such as Zed use to talk to Claude Code, Codex or Gemini CLI.
The app is the ACP *client*; the agent is something else.

It is meant to stay light: a chat screen, tool-call cards, diffs, permission
prompts and a home-screen widget, not an IDE.

## The ways to reach an agent

Every saved agent ("profile", `core/.../chat/Profile.kt`) has a kind. All of
them end up speaking the same ACP to the same chat screen; only the transport
differs.

| Kind | Where the agent runs | Login / billing | Status |
| --- | --- | --- | --- |
| **On a computer (bridge)** | Any ACP agent on a PC, started by `bridge/acp-bridge.js` | Whatever the agent uses, e.g. a Claude subscription in Claude Code | **Tested end to end** on a phone over Tailscale to CachyOS with Claude Code |
| **On this device** | A coding agent built into the app (`core/.../agent/`) | The user's Anthropic API key | Unit-tested; **not yet tried on a device** |
| **Cloud** | Claude Managed Agents: Anthropic hosts the agent loop and a Linux container per session (`core/.../cloud/`) | The user's Anthropic API key (tokens + container time) | Unit-tested against fakes; **not yet tried against the real service** |
| **PlasmaLLM on a computer** | PlasmaLLM's own agent process; the phone is a second screen for the chat open there | Whatever PlasmaLLM's agent uses | PlasmaLLM's side tried with an unchanged DroidACP; DroidACP's companion side unit-tested against a fake PlasmaLLM (`PlasmaLlmTest`), and used every day on a phone and a tablet |
| *(Termux)* | A bridge running inside Termux on the same phone | As for the bridge | Not a separate kind: a bridge profile pointing at `ws://127.0.0.1:8765` |

Bridge mode is the main path for people without an API key. The two in-app
agents exist so the app also works with no computer at all.

## Architecture

```
 app/ (Android, Jetpack Compose)                 core/ (plain Kotlin, no Android)
┌──────────────────────────────┐   StateFlow   ┌───────────────────────────────────┐
│ ChatScreen, ProfilesScreen,  │ ◀──────────── │ AgentController                   │
│ widget, service, notifications│ ──actions──▶ │   └ AcpClient (JSON-RPC 2.0)      │
└──────────────────────────────┘               │        └ Transport (one per kind) │
                                               └───────────────┬───────────────────┘
                     ┌──────────────────────────┬──────────────┴───────────────┐
              WebSocketTransport         LocalTransport                 CloudTransport
              (OkHttp, ws/wss)           (in-memory pipe)               (in-memory pipe)
                     │                          │                               │
              acp-bridge.js on a PC      LocalAgent + AgentSession       CloudAgent
                     │                   (agent loop, tools,             (Managed Agents
              ACP agent over stdio        Claude Messages API)            sessions + events)
```

Two modules, deliberately split:

- **`core/`** has no Android imports at all, so the protocol, the chat state and
  both built-in agents can be unit-tested on any JVM (`./gradlew :core:test`).
- **`app/`** is the Android shell: Compose UI, a foreground service that keeps the
  connection alive in the background, notifications, the home-screen widget, and
  storage of saved agents (encrypted with an Android Keystore key).

The key seam is `Transport` (`core/.../acp/Transport.kt`): `connect()`,
`send(text)`, `close()`, plus a listener for `onOpen`, `onMessage`, `onClosed`.
One message = one JSON-RPC object. `AgentController` gets a `TransportFactory`
and never knows which kind of agent it is talking to. Adding a new way to reach
an agent (SSH, a desktop gateway, Bluetooth...) means writing one `Transport`.

### Chat state

`AgentController` owns one connection and exposes an immutable `ChatState`
(`core/.../chat/ChatState.kt`). Every ACP `session/update` is folded into it by
pure functions in `Transcript.kt`, which is why most UI behaviour is testable
without Android. Compose redraws from the `StateFlow`.

### Themes

*Theme* in the ⋮ menu (`ui/ThemeSheet.kt`, on the agents list and in a chat) sets two things,
kept in `ViewSettings` (`themeMode`, `themeColours`) for every chat on the device:

- **Light or dark** (`ThemeMode`): as the device, light or dark. `DroidAcpTheme` (`ui/Theme.kt`)
  also makes the system bars follow it (`enableEdgeToEdge` with DroidACP's light or dark), and
  hands Compose a `LocalConfiguration` whose night mode is DroidACP's, so
  `isSystemInDarkTheme()` (the bottom sheets' windows ask it) agrees.
- **The colours** (`ThemeColours`): *Android's* (Material You's `dynamicColorScheme`, from
  Android 12, the default there, as before themes), *From the wallpaper*, *The agent's*, or
  *DroidACP orange* (the icon's colours, the default before Android 12; its unnamed roles are
  filled with warm greys rather than Material's lavender ones). Each falls back to the orange
  when it has nothing to go on.

The two DroidACP builds itself are in `core/.../theme/` and tested in `ThemeColorsTest`:

- **Colours as they look:** `Oklch` (Björn Ottosson's Oklab, polar), so a lightness looks the
  same in any hue; a colour too vivid for sRGB loses chroma, never hue or lightness.
- **Two seeds** (`Seeds`): the wallpaper's (`data/WallpaperColours.kt`, Android's
  `WallpaperColors` from 8.1, watched for changes) main colour is its first colourful one, and
  the accent is the colourful one furthest round the hue wheel from it, else its hue turned
  60 degrees. An agent's are its `agent` colours in `sprites.txt`, its own first (Gemini: blue,
  with yellow). The agent is the open chat's (`ChatState.agentColorsKey`, as the strip picks
  it), and the last one stays with no chat open, also after a restart (`DroidAcpApp.themeAgent`).
- **Every Material 3 role** (`SchemeColors.build`): the main colour gives the primary and,
  quieter, the secondary and the greys; the accent the tertiary; a grey main colour (Codex's
  near-black) a grey theme. Tones are set by Oklch lightness, then each text colour is moved
  away from what it's shown on until WCAG's contrast holds: 4.5 to 1 for text, 3 for outlines
  and large text, checked for every agent and dozens of other colours, light and dark.

### Voice: the microphone and "Read aloud"

The user's design (2026-12-01). The box has one button at its end (`ActionButton` in
`ui/Composer.kt`), whose face (`Face`) is Send or the microphone while the agent waits,
red while recording, and, while the agent works, Stop with the box empty or Send once
there's something to send into its turn. A long press while it works opens a menu: Stop
the reply, Halt (only where `canHalt`; nowhere else, so it's never pressed by accident)
and Record a message. Otherwise a long press opens a small menu, Send or Microphone.
While the agent works a ring turns inside the button, whatever its face. A tap on Stop
within 600 ms of it appearing is ignored (`STOP_GUARD_MS`), so a double tap on Send
doesn't stop the turn it started. The first time an agent works where Halt is offered, a
tip (`TooltipBox`, `HoldTip` in the `tips` prefs) points at the long press until "Got it"
or a long press, once per device. The button sits 8 dp above the box's bottom, so its
middle lines up with +'s. In microphone mode a tap starts recording
and the next tap stops it; then the button is Send again, and a long press picks the
microphone again to say more. `Dictation` (`ui/Voice.kt`) uses Android's `SpeechRecognizer`
in the app (RECORD_AUDIO, asked at the first tap) and listens again after each pause, so a
long message can be said in parts; six quiet stretches in a row (about half a minute) end
it. On Android 13 and later it asks for punctuation and capitals (`EXTRA_ENABLE_FORMATTING`,
which Google's recognizer gives only with `EXTRA_PREFER_OFFLINE`); a language error then
means no on-device pack, and it listens the plain way. What's heard so far shows above the
box (`ListeningLine`), and each final part goes at the end of the box's text
(`Dictated.join`, in core: a capital where a sentence starts; tests in `DictatedTest`). Without a recognizer, or with the permission refused, Android's
own speech screen (`RecognizerIntent`) takes one message instead.

Each agent message (not while it's coming in) ends with a speaker button (`AgentMessage`'s
`onRead`). `ReadAloud` reads it with Android's `TextToSpeech`, one message at a time; a tap
while it reads stops it. `SpeakableText` (core) skips code blocks and Markdown's marks, and
cuts long text into pieces the voice takes (`chunks`); tests in `SpeakableTextTest`. The
icons (`ui/VoiceIcons.kt`) are Material's paths, since the app has only the core icon set.

The voice and speed are chosen in Session settings › Read aloud (`ReadAloudSection` in
`ui/VoicePicker.kt`), for every agent on the device: SharedPreferences `read_aloud`
(`ReadAloudPrefs`: the voice's name, its label, the speed from 0.5 to 2 in quarter steps).
`ReadAloud` applies them each time it starts a message, and falls back to Android's default
voice if the chosen one is gone. The list (`VoiceSampler.choices`) has the installed voices
in the device's language, grouped by accent with the device's own country first; Google's
"-local" and "-network" copies of one voice show as one row, the on-device one when there is
one. Picking a voice, or letting go of the slider, plays a sample with the sheet's own
`TextToSpeech`.

### The home-screen widget

`app/.../widget/`. A launcher draws widgets from RemoteViews, so no Compose and no
text field; the widget gets as close to the whole app as that allows:

- **The chat as a list** (`AgentWidgetService`, a `RemoteViewsService`): your
  messages, the replies and one line per tool call, newest at the bottom.
  `core/.../chat/ChatDigest.kt` turns `ChatState.items` into those plain-text rows
  (thoughts left out, a long run of tool calls cut to its last three) and is unit
  tested. A bigger widget shows more of it.
- **Stop** while a turn runs, and **Allow / Deny** when the agent asks
  (`WidgetActionReceiver`). Each button carries the chat's `sessionId` (and the
  question's id) it was drawn for, and does nothing if that has changed.
- **Ask** opens `QuickAskActivity`: a see-through activity in its own task, so the
  app doesn't come up behind it, with a text box, voice input (Android's speech
  recognizer, when the device has one; the widget's mic button starts it straight
  away) and Send. It sends with `AgentController.sendReply`, like the notification's
  Reply, and closes; the reply arrives in the widget. When nothing is connected it
  offers to connect to the last agent. If the chat is already on screen (a floating
  window, or split screen), Ask and the mic bring that window to the front with its
  message box ready instead: some tablets (ZUI) keep floating windows above the
  full-screen box, which would hide it.

`DroidAcpApp` redraws the widget about once a second from `ChatState`; the rows
are saved, so the last chat stays on the home screen after the app is closed.

### Check for updates

`app/.../update/`, after TabDesk's updater (its `Updates.kt`), with what its agent
learned on real devices. **Check for updates** is in both ⋮ menus (the chat's
and the agents screen's). It updates only when asked: there is no automatic
check.

1. **Check.** `Updater.check()` asks GitHub's `releases/latest` (with a
   User-Agent; 403/429 means "GitHub is busy"). `core/.../update/Releases.kt`
   (unit tested) reads the tag, the `.apk` asset, its size and its `digest`
   (sha256, optional), and compares versions number by number.
2. **What's new.** This comes from `compare/v<this>...v<newest>`: each merged
   branch's summary ("Merge branch x: what"), newest first. Changes marked
   `[skip ci]` are left out.
3. **Can it update?** A copy not signed with the release key (a debug build) is
   told it can't. Android would refuse a release over it.
4. **Download** with Android's `DownloadManager`, into the public Download
   folder (DroidACP's own folder before Android 10, which needs no storage
   permission there). The ids are kept, so the next update or `UpdatedReceiver`
   deletes them again. Its notification shows progress only (see 6).
5. **Check** a copy in `cacheDir/update`, then delete the copy:
   - the SHA-256 must match GitHub's digest;
   - the APK must be `com.droidacp`, with a higher versionCode;
   - it must have the same signer as this copy.
   A download that fails a check is deleted.
6. **The user installs it.** **Open Download folder** opens Files at
   `primary:Download` (`ACTION_VIEW`, `MIME_TYPE_DIR`). Tapping the APK there
   starts Android's installer, which asks "Update this app?". Play Protect may
   scan it first.
   - DroidACP has no `REQUEST_INSTALL_PACKAGES`, on purpose. Play Protect scans
     on the A16 emulator gave:

     | Build | Verdict |
     |---|---|
     | 0.1.113: that permission, a quiet `PackageInstaller` self-update with `UPDATE_PACKAGES_WITHOUT_USER_ACTION` | "Harmful app blocked" (also on the user's phone) |
     | The same, always asking first | "Harmful app blocked" |
     | The same with only the permission removed | "This app looks safe" |
     | 0.1.112's code, rebuilt as an unseen APK | "This app looks safe" |

   - Without the permission, two ways to open the download fail. Android's
     installer drops it, logging "Requesting uid N needs to declare permission
     REQUEST_INSTALL_PACKAGES":
     - the "Download complete" notification;
     - the file in Files' Downloads list.
     Both hand the installer the downloading app's uid. Opened from the folder
     (Internal storage › Download), the caller is Files, and it installs. So
     the download has no completion notification, and the button opens the
     folder.
7. **Afterwards.** Android stops the app to replace it. `UpdatedReceiver`
   (`MY_PACKAGE_REPLACED`) runs in the new version:
   - it deletes the download, from Downloads too;
   - after an update from Check for updates, it posts "DroidACP updated to X".
     A tap reconnects to the last chat. Android doesn't let an app open itself
     from there.
   - it connects the tablet's relay again, as after a reboot (plan D15).
   The version being installed is saved with `commit()`, not `apply()`, because
   the process can die before `apply()` writes.

Tested on the TabDesk_A16 emulator (Android 16), from a release-signed 0.1.100:
- check, download, and the checks;
- Open Download folder, Android's prompt, and the update to GitHub's 0.1.113;
- "DroidACP updated to" after it;
- the download deleted after the next update;
- a debug build refused.

## ACP: what the client supports

`AcpClient.kt` (client → agent) and `AcpTypes.kt` (parsing, deliberately
forgiving: unknown fields and update types are ignored, never fatal).

**Requests the app sends:** `initialize`, `authenticate`, `session/new`,
`session/load`, `session/resume`, `session/list`, `session/prompt`,
`session/set_mode`, `session/set_config_option`; notification `session/cancel`.

**Agent → client requests handled:** `session/request_permission` only. The app
advertises **no** `fs` or `terminal` capabilities: a bridge agent uses its own
computer's files, and the built-in agents have their own tools. Anything else is
answered "method not found".

**`session/update` kinds shown:** agent / thought / user message chunks, tool
calls and updates (content, diffs, locations, raw input/output), plans (legacy
`plan` and `plan_update`/`plan_removed`), available commands (slash commands),
current mode, config options (select and boolean), session info (title), usage
(context meter and cost), notices, compaction progress.

**Sessions and resume:** tapping a saved agent continues its last session with
`session/load`: the agent replays the conversation as `session/update`s and the
app redraws it, in the folder that chat runs in (saved with it, so it can be
another than the agent's). The card's ⋮ menu has "Start a new session". If
loading fails, the app starts a new session and says so. For a reconnect after a
dropped connection the app keeps its own transcript and uses `session/resume`
when the agent offers it.

**The Chats panel** (`app/.../ui/ChatsSheet.kt`) opens from the chat's title,
which shows the chat's name, the agent, its folder and mode, so it costs no
space. It lists one folder's chats (`session/list` with that `cwd`); the folder
comes from the ones used before or the bridge's folder browser (PlasmaLLM
answers the same `/droidacp/folders`). "New chat in this folder" is
`session/new` with it; opening a listed chat is `session/load` with the chat's
own `cwd`. Bookmarks (`core/.../chat/ChatBookmark.kt`, stored per saved agent by
`app/.../data/BookmarkStore.kt`) keep the session id, folder and title, and the
title follows the chat's (for PlasmaLLM, `_plasmallm/state`'s `title`; an empty
one is ignored). Before a bookmark opens, `AgentController.chatExists` looks for
it in the agent's `session/list` for its folder: a chat that's gone would make
PlasmaLLM close the chat open on the computer and start a new one (see "Moving
between chats" in PlasmaLLM's `docs/companion-protocol.md`). If it's gone, the
panel offers to remove the bookmark. Newer PlasmaLLM builds also refuse such a
load themselves (reason `not_found`, which names the chat asked for) and stay
on their chat; DroidACP then shows that chat again with a note, and doesn't
take the named chat for one PlasmaLLM opened instead. Switching while a turn runs asks first,
since it stops the turn (for PlasmaLLM, even one started on the computer, and
the old chat's `wake_me`). The panel also warns against opening a chat that's
still running in a terminal, since the list is Claude Code's own.

PlasmaLLM (protocol 3) also refuses to open a chat another Claude has open, a
terminal one say, with reason `open_elsewhere` (or `close_failed`, below). It
stays on its chat, which the error's `sessionId` names, so older DroidACP
builds just show that chat again. The error's `requested` is the chat asked
for, and `elsewhere` gives the other Claude's name, whether it's idle or busy,
its tmux window, and whether the Claude app can reach it (`OpenElsewhere` in
`PlasmaLlm.kt`). DroidACP shows the computer's chat again, and asks
(`OpenElsewhereDialog` in `ChatScreen.kt`):
- while that Claude is idle: "Close that one and open here", "Open here
  anyway" or "Cancel";
- while it's busy: only "Try again" or "OK", since closing it is refused and a
  second Claude would fork the chat.

The answer (`AgentController.answerOpenElsewhere`) retries the load with
`_meta.plasmallm.openElsewhere` set to `close` or `anyway`, or with no choice at
all for "Try again". If the other Claude doesn't close, PlasmaLLM answers
`close_failed`, and DroidACP asks again.

PlasmaLLM 4 has tabs, each a project with its own agent, and devices follow
the tab in front. Bringing another tab to the front ends the old tab's turn
for devices only: `_plasmallm/turn` `ended` (`cancelled`) carries
`stillRunning: true`, and so does the `_meta.plasmallm` of a device's own
prompt answered `cancelled` for that reason (`PlasmaLlm.stillRunning`). DroidACP
then shows no "Stopped." and posts no "finished" notification. The note about
moving adds that the chat left is still working in its tab. Without the flag,
"cancelled" keeps its old meaning: the turn stopped. Opening a chat from the
Chats panel that's in a back tab brings that tab to the front, so the
"Stop the agent's work?" question says so when PlasmaLLM speaks protocol 4.

PlasmaLLM 8 lists every tab's chat in `_plasmallm/state`'s `tabs`
(`PlasmaTab` in `PlasmaLlm.kt`: `sessionId`, `cwd`, `title`, `busy`, `front`),
kept in `PlasmaHello.tabs`. `ChatState.switchStopsWork(sessionId)` is the rule
from "A chat another tab has" in PlasmaLLM's protocol doc: a chat a tab has
only brings that tab to the front and stops nothing; any other chat, or a new
one (null), replaces the front tab's chat, so it asks only then, while this
chat or the front tab is busy. Without `tabs` (another agent, or PlasmaLLM
before 8) every switch mid-turn asks, as before. The Chats panel lists
`ChatState.otherTabs` first ("In PlasmaLLM's other tabs", a spinner on the
working ones), and marks those chats in the folder list and bookmarks
(`tabWith`).

PlasmaLLM 15 runs other agents than Claude, one per tab (Codex, GitHub
Copilot, the ACP Registry's others, the user's own). `PlasmaAgent` is an entry
of `_plasmallm/agents`, asked again each time the Chats panel opens
(`AgentController.refreshAgents`, into `ChatState.plasmaAgents`). "New tab
with…" (`AgentPicker.kt`) lists them in PlasmaLLM's order, greys out the ones
that can't start with their `why`, and for one PlasmaLLM downloads (npx, uvx)
asks once per agent and version (`AgentApprovals`). `newAgentTab` sends
`session/new` with `PlasmaLlm.newTabMeta`: the chat shown goes on in its own
tab, so nothing is cancelled and nothing asks, and the screen says "Starting
Codex…" (`ChatState.startingAgent`) until the answer, which can take minutes
on a first download. Each of `tabs` now has `agentId`, `tabId` and
`tabletTools`. A state whose chat is empty (a tab starting its agent) still
updates the tabs. An error after the tab opened carries its `tabId`. The tab
stays open on the computer, in front, so the phone shows `TabProblem` (sign in
on the computer, or Close) and sets `host` to null, so it doesn't load the old
chat back, which would bring Claude's tab to the front. An error before a tab
opened (`agent_unavailable`) leaves the computer where it was: the phone goes
back to that chat with a note. `closeTab` returns `TabClose` (`Busy` is asked
about, then sent with `force`), and `showTab` brings a tab to the front. Each
agent keeps its own chats, and `session/list` and `load` go to the front tab's
agent. So the Chats list is listed again when that agent changes
(`relistIfAgentChanged`). A bookmark keeps its `agentId` (none: Claude's), and
`ChatState.agentNeededFor` sends a bookmark of another agent's chat to that
agent's tab first, instead of having the wrong agent call it gone.
`ChatState.agentName` names the chat after its own tab's agent (`chatTab`: the
tab shown, else the front one), never `initialize`'s `agentInfo`, which is
whichever agent was in front when the device connected. So it's "Message
Codex…" only in Codex's chat. Claude's tabs read as before.

PlasmaLLM 17 shows a project folder's to-do list, TASKLIST.md, the one its To
do tab keeps (`offersTodo`). ⋮ → "To do list" opens `TodoSheet` for the open
chat's folder: `_plasmallm/todo {cwd}` answers `TodoList`, its `rows` the
headings and items as PlasmaLLM reads them (an item's first line is its title,
the rest its notes, shown on a tap). Open items show first, with headings left
empty hidden. "Done" shows the rest, and "The file" shows the Markdown as it
is. Read only. While the sheet is open, `_plasmallm/todo_changed {cwd}` for
its folder reads it again (`AgentController.refreshTodo`), as does a
reconnect. A list over 256 KB (`too_big`), one that couldn't be read
(`unreadable`) and a folder PlasmaLLM won't open (`no_folder`) each say so.
Ticking items is for a later protocol.

PlasmaLLM 19 has the people strip's break room (`offersBreak`). Each of `tabs`
may say `onBreak` (`PlasmaTab.onBreak`, then `StripPerson.onBreak`), and
`PeopleStrip` shows those people in the room at the strip's end (the `room`
pose in sprites.txt) instead of on the strip. The long press's menu offers
"Take a break", and the room's list brings one back, both through
`AgentController.setBreak`, which sends `_plasmallm/break {tabId, onBreak}`.
With `close_tab` (protocol 15, `offersAgents`), the room's list has ✕ beside each person
and the long press offers "Close the tab" (`PeopleStrip`'s `onClose`, i.e.
`AgentController.closeTab`), never for this chat's own tab, asking first when it works
(`TabClose.Busy`), as the Chats panel's ✕ does (the user's idea, 2026-12-02).
Nothing changes on the phone until PlasmaLLM's next state, which it sends every
device, so all of them and its window agree. PlasmaLLM keeps breaks across its
restarts and brings a person back by itself when its tab asks for approval or
comes to the front. A break only moves the person: its agent goes on working,
with a spinner in the room's list. Errors (`no_tab`, `unsupported` in
PlasmaLLM's widget) come up as a toast.

PlasmaLLM 20 adds more clothes to each tab's `person`: `bottom` (pants,
shorts, skirt, dress) and `bottomcolor`, read into `PlasmaPerson` and drawn
from sprites.txt's `bottom` sections, plus holiday accessories. PlasmaLLM 21
adds its own "Always allow … in this chat" option to a permission request
whose agent offers none (`optionId` `plasmallm-allow-in-chat`). The approval
dialog shows it like any other option and answers with its id. 21 also brings
agents like Antigravity, which title an MCP tool "Run mcp_<server>_<tool>"
where Claude writes `mcp__<server>__<tool>`. `ToolNames.parse` reads both, so
the cards' names, the tablet's actions in words (`TabletActions`) and the
people's tablet pose work for either.

PlasmaLLM 5 passes on turns from outside it, for a chat with Remote Control
on: a message typed in the Claude app, or a turn Claude starts by itself. They
come as any turn sent from elsewhere (`started`, maybe no prompt chunk, the
updates, `ended`), so DroidACP shows them as running and sends nothing into
them. A message from the Claude app during a turn this device started comes as
a `user_message_chunk`; since PlasmaLLM never sends a device its own prompt,
`Transcript` shows it, where for other agents a user chunk during our own turn
is dropped as an echo.

PlasmaLLM 6 marks such messages, typed in the Claude app or claude.ai, with
`_meta.plasmallm.remote: true` on each of their `user_message_chunk`s, live and
in a loaded chat's history. `ChatItem.User.remote` keeps it (one marked chunk
marks the message), and `UserBubble` shows it as PlasmaLLM does: a "You – remote
message" header and Claude's orange (#d97757) edge, with a faint orange fill.

PlasmaLLM 7 gives the agent's answer to `/remote-control` (sent by its Remote
Control switch) the messageId `plasmallm-remote-control-<uuid>`, new for each
command. `Transcript` shows chunks with that prefix as one note
(`PlasmaLlm.REMOTE_CONTROL_MESSAGE`), as PlasmaLLM does, and a remote turn that
showed only notes posts no "finished" notification.

PlasmaLLM's tabs' agents send each other notes, delivered as a prompt by
"app" starting `[Note from <tab>] ` or `[Notes from <tab>, …] `. They're for
the agents, not the user: `ChatItem.User.agentNote` keeps such a message in
the transcript, the chat and the widget leave it out, and its turn posts no
"finished" notification. The agent's answer still shows.

What the chat list shows is `ChatView.shown`, in one of two views kept per
device (`ViewSettings`, chosen under the gear): the developer view shows every
item; the standard view leaves out thinking and tool cards, except that a
tool's pictures (`ChatView.picturesOf`: a screenshot, an image it read) show on
their own (`ToolPictures`), and hides the plan bar; a running tool's progress
line goes in the "working" row instead of its card. Notes between PlasmaLLM's
agents never show. A device with agents saved when `ViewSettings` first runs
keeps the developer view; a new install starts with the standard one.

Opening a chat (`session/load`): the history arrives as `session/update`s
before the load's answer, and `ChatState.replaying` is true until then. The
chat screen shows `ChatView.openingText` ("Opening the chat… N so far") instead
of the list, then the list once, at its end. Composing and scrolling the list
for each update was most of a switch's cost (about 40% of the processor time
for a 1,800-update chat, measured on an emulator with a release build). The
title is the chat's own from the start when PlasmaLLM named it (the open chat,
or one of its tabs).

Tool cards (`ToolCallCard.kt`): `ToolSize.detailLines` counts what an open card
would show, a long line counting as one per 100 characters. Over 20 lines, the
card stays closed, its header says "N lines" (or "+A −R" for edits, from
`ToolSize.diffStat`), and a tap opens `ToolDetailsSheet` full screen, which
follows the call live and can wrap or scroll sideways. Lines over 2,000
characters are cut (`ToolSize.clipLine`) in cards, the sheet and code blocks,
since one line of minified code is no use sideways and costly to lay out; the
permission dialog passes `whole = true` and shows them in full. A text box
shows 6,000 characters in the chat and 100,000 full screen. A command's input
(`kind` "execute") shows as the agent wrote it, not as JSON (`ToolInput`):
its description, the command with real line breaks, and every other field
after it, in cards and the full-screen view. Claude Code's fields are
`command` and `description`, Antigravity's `CommandLine` and `toolSummary`.

The permission dialog (`Dialogs.kt`) scrolls everything between its question
and its buttons, so the buttons stay on screen whatever the agent sends. A
command shows the agent's description in bold, then its first 5 lines
(wrapped ones count) with "Show all N lines"; its other fields fold into
Details. `CommandRisk` adds two warnings: "Further down: rm, git push…" when
the folded lines hold a risky word (from the last line shown on, since "…" may
cut it), and "Runs in X, outside this chat's folder" when the command's
working folder (`Cwd`, `cwd`, `workdir`) isn't in the chat's. The words are a
hint, not a check. Other kinds show their title, folded the same way, then
paths, input and diffs in full.

Leaving a chat for another (`AgentController.leave`) unloads it: a running turn
is cancelled (not PlasmaLLM's, which is the computer's call), its permission
questions are answered `cancelled`, its later `session/update`s, permission
requests and PlasmaLLM turn notices are ignored (they can arrive while the next
chat is still starting, before its id is known), and with
`sessionCapabilities.close` the agent gets `session/close`. PlasmaLLM doesn't:
its chats stay open on the computer. Both built-in agents support `close`, which
stops the turn and drops the conversation from memory (it stays saved). Images
picked for one chat are dropped too.

Claude Code's adapter (`@agentclientprotocol/claude-agent-acp`, checked at
v0.111) supports `loadSession`, `session/list`, `resume`, `close`, `fork` and
more, and reads its own transcripts from `~/.claude/projects/...`. So **the app
does not need to read `.claude` files itself**; doing it in the adapter also keeps
Codex and Gemini working.

## The bridge (`bridge/acp-bridge.js`)

One Node file, no dependencies, Node 18+. It is effectively the spec for anything
that wants to sit between the phone and an agent:

1. **HTTP server on a port** (default 8765, all interfaces). `--tls-cert/--tls-key`
   for `wss://`.
2. **WebSocket upgrade** on any path. Auth: `Authorization: Bearer <token>` or
   `?token=<token>`; wrong token → HTTP 401. The token is generated once and
   saved in `~/.config/droidacp/bridge-token`.
3. **Each WebSocket connection spawns its own agent process** (the command after
   `--`, in `--cwd`) and stops it when the connection closes. Max 4 at once.
4. **Framing:** one JSON-RPC message per WebSocket text frame on the app side;
   one JSON message per line on the agent's stdin/stdout. The bridge converts.
   The agent's stderr is printed to the terminal, never sent to the app.
5. **`GET /droidacp/folders?path=<dir>`** (same token) returns
   `{path, parent, home, cwd, separator, folders[], truncated}`, folder names only,
   hidden folders skipped. Without `path` it lists the home folder. Errors are
   JSON `{error}` with 401/403/404. The app uses it for its folder picker.

`bridge/mock-agent.js` is a fake ACP agent (streaming, tools, diffs, a plan,
permission prompts, modes, config options, session list/load, cancel) for
testing without spending tokens.

### Writing a different gateway (e.g. in a Qt desktop app)

Anything that implements points 2–4 above works with the app unchanged; point 5
is optional (without it, the folder picker says the bridge is too old). In Qt:
`QWebSocketServer` for the socket, `QProcess` for the agent, a line splitter on
the process's stdout.

The real design question is **one session per phone connection** (what the
bridge does now; simple) versus **sharing a live session with the desktop UI**
(a hub that forwards one agent's updates to both screens and serialises prompts
from both; much more work). Because Claude Code persists sessions to disk, a
middle ground is cheap: separate agent processes, but the phone can
`session/load` a session the desktop created (it shows up in `session/list` for
the same folder), and vice versa, as long as both don't write to it at once.

PlasmaLLM went the shared-session way: see [PlasmaLLM companion](#plasmallm-companion).

## PlasmaLLM companion

PlasmaLLM (a Qt desktop ACP client, a separate repository) hosts DroidACP on port
8766, over Tailscale only, letting in devices of the computer's own Tailscale
account (no token). The link between the two apps is a written spec in
PlasmaLLM's repository, `docs/companion-protocol.md` (DroidACP speaks version 24);
changes go through it, with a version bump. DroidACP's side:

- `ProfileKind.PlasmaLlm`: the user types the computer's Tailscale name;
  `PlasmaLlm.url()` makes it `ws://name:8766`. The folder is optional (empty =
  PlasmaLLM's open folder) and only used for "Start a new chat".
- `initialize` carries `_meta: {plasmallm: {protocol: 1}}`. PlasmaLLM answers with
  `_meta.plasmallm` (protocol, version, the open chat's `sessionId`, `cwd`, `title`,
  `busy`). Without it, DroidACP treats the other end as plain ACP.
- On every connect and reconnect, DroidACP `session/load`s the chat PlasmaLLM has
  open, with that chat's `cwd` (never the phone's saved last session: loading
  another chat would switch the computer's window to it). Loading the open chat
  costs no agent call.
- **A shorter history** (protocol 22, PlasmaLLM's item 34): a long chat used to come
  whole, tens of MB over mobile data. Now `session/load` asks for its last N messages
  (`_meta.plasmallm.history`, Session settings › "When a chat opens": 25, 50 by
  default, 100, 250, or the entire conversation, with a warning). PlasmaLLM sends the
  latest state from before the cut, then whole turns, and the answer says how many
  messages came earlier (`ChatState.history`). The "Load earlier (N more)" row at the
  top asks `_plasmallm/history {sessionId, before}`: that page's updates, marked
  `earlier`, are built apart (`Link.earlier`, never live, so no 🛑 is taken from
  them, and their old state isn't applied), then put above the chat with keys below
  its own (`Transcript.prependEarlier`), and the list keeps the message that was
  first in view. A cursor PlasmaLLM no longer knows (`not_found`) opens the chat
  again. The entire conversation comes as before, with its total for "Opening the
  chat… 340 of 1,200 messages". An older PlasmaLLM is never asked. Tests:
  `ShorterHistoryTest` (a fake PlasmaLLM 22).
- **A message while the agent works** (protocol 23, PlasmaLLM's item 41): while
  `busy`, the box's button is Send once there's something to send (`ChatState.canSteer`;
  Stop with the box empty), and `AgentController.steer`
  sends `_session/steering {sessionId, prompt}`. The message is shown at once as a
  steered bubble (`ChatItem.User.steered`, purple, "You – while it worked"), and
  the answer's outcome (`SteerOutcome`) says what became of it:
  - `injected`: it went into the running turn, and the bubble stays.
  - `started`: it went as a new turn (`_plasmallm/turn started` follows), so it's an
    ordinary message.
  - `waiting`: PlasmaLLM sends it at the turn's end, to every device including this
    one. The bubble turns grey (`waiting`) until then, and is dropped when that turn
    starts (`Link.remoteStarts`), since the prompt comes back as a turn from elsewhere.
    If it's still there `WAITING_GRACE_MS` after the turn ends, it was taken off on
    the computer, so it goes back into the box (`AgentEvent.PromptFailed.unsent`).
    The link remembers it by chat (`Link.keptForTurnEnd`), even when this screen moves to
    another chat meanwhile, so the turn it goes in isn't labelled "sent from another
    screen" (`ChatState.turnSentHere`).
  - `promptRequired`: no turn was running any more. After the turn's end (up to
    `WAITING_GRACE_MS`) it goes as `session/prompt`, or is steered once more if a new
    turn started meanwhile.
  - An error, a closed connection or a switch to another chat puts it back in the
    box with a note.
- **What blast radius found** (PlasmaLLM's item 50, its `docs/blast-radius.md`): after
  a turn, PlasmaLLM checks what the changes may have broken, and shows a card. The
  phone shows the same card in both views (`ChatView.shown`), in `ui/BlastCard.kt`.
  - **Protocol 24** (designed with plasmaLLM; PlasmaLLM 6733b25):
    `_plasmallm/blast` brings the card (`BlastReport.parse`, a `ChatItem.Blast`, once
    per `id`), with each finding's `code`, the lines around it, shown when its place is
    tapped. *Not a problem* and *Undo* send `_plasmallm/blast_not_a_problem {sessionId,
    key, notAProblem}` (`AgentController.blastNotAProblem`), and the card changes at once.
    `_plasmallm/blast_marked`, for a mark made on any screen, goes into
    `ChatState.blastMarks`, which wins over what the card said, for the chat and for
    others in its folder. A refused mark goes back, with PlasmaLLM's reason.
    A card from an earlier page of the history has `_meta.plasmallm.earlier` in its
    params, and goes into that page.
  - **The message to the agent** (`[From Plasma LLM] Plasma LLM checks what each of your
    turns changed (blast_radius)…`, `ChatItem.User.blastTold`) folds to one line with
    PlasmaLLM's badge, as in its window. With no card before it with its findings (an older PlasmaLLM, or
    a history without cards), the phone reads one from the message's own list
    (`BlastReport.fromMessage`, `ChatView.toldCards`), with "Not a problem" only from 24,
    by the key PlasmaLLM documents (file, name and reason). Tests: `BlastTest`, and two
    in `PlasmaLlmTest`.
- **A suggested switch of model** (protocol 30, `PlasmaLlm.MODEL_SWITCH`; PlasmaLLM's
  TASKLIST 68, e7f144d, its doc's "The agent's suggested switch of model (version 30)").
  The agent calls compact_after_turn with `model` (and `effort`, `why`); PlasmaLLM asks
  with a card, the same in its window and on every device.
  - `_plasmallm/model_switch` brings the card (`ModelSwitch.parse`) when it's added and on
    every change of `state`: `ask` (three buttons), `compacting`, `waiting` (Cancel), and
    `switching`, then a final one (`done`, `kept`, `replaced`, `failed`) with PlasmaLLM's
    words in `outcome`. `Transcript.addSwitch` keeps one `ChatItem.Switch` per `key`,
    updated in place; a card with `_meta.plasmallm.earlier` goes into the earlier page.
    Drawn in `ui/SwitchCard.kt`, in both views.
  - The buttons send `_plasmallm/model_switch_answer {sessionId, key, choice}` (`now`,
    `later`, `keep`; `AgentController.answerSwitch`). PlasmaLLM sends the new state before
    its answer, so the card changes by itself. `not_pending` (answered elsewhere first) is
    quiet; another refusal is shown.
  - In the background, `AgentEvent.SwitchAsked` posts a silent notification
    (`Notifications.showSwitch`, its own id), and `SwitchSettled`, any later state of
    that card, takes it away. Nothing waits on the phone. Tests: `ModelSwitchTest`, and
    one in `PlasmaLlmTest`.
- **The prompt-cache meter** (protocol 26, `PlasmaCache`; the user's go, 2026-12-03, in
  PlasmaLLM's design). Each Claude tab in `_plasmallm/state`'s `tabs` has `cache {coldAt,
  ttl, tokens}`, left out for other agents and before a chat's first request (and, before
  protocol 27, after a compaction; from 27 a compacted chat's comes cold, `compacted: true`,
  which the phone needs nothing for). `StripPerson.cache` carries it; `CacheMeter.of` says how many of the six
  10-minute blocks are lit, or cold, and `nextChange` when to look again, so the phone counts
  down from `coldAt` on its own clock with no new state. PeopleStrip draws it over the bar's
  top row (`drawCacheMeter`): spent blocks `#3e3e46`, a device pixel's gap `#26262c` between
  blocks, and once cold the row `#c8e6ff` with three plus-shaped sparkles `#6fb7ec` 3 sprite
  pixels above it (clear of the seated poses' chair legs). TalkBack hears it too. Tests:
  `CacheMeterTest`.
- **Messages to other tabs** (protocol 29, `PlasmaLlm.TAB_MESSAGES`; the user's idea, step 1
  of their combination "F", 2026-12-03). `_plasmallm/state`'s `tabs[].name` is each tab's
  name. A typed `/msg …` or `/all …` goes through `AgentController.sendToTabs`: a plain
  session/prompt even while this tab works (never steering), no bubble, and the answer's
  `_meta.plasmallm.sent.text` as a note; an error (`unknown_tab`) puts the text back in the
  box. Composer suggests names after `/msg ` (`PlasmaLlm.msgQuery`: case-insensitive, longest
  name first, a colon ends the list; `ChatState.msgTabs` gives each its person), in a list that
  scrolls past about five, each tab shown by its head only (`PixelPeople.head`: PlasmaLLM's
  `head 4 5`, `eyes open`, `@head` pose cropped to 20×18, so antlers or a crown fit, at a whole
  number of screen pixels per sprite pixel; the user's pick, as in the window). The "Sent to…"
  line has the typed text quoted under it. Step 2 (the window's rules, plasmaLLM 6b496bf and
  faa80f3): `MsgChips` (core/acp) holds the tabs as chips in the box's "To:" row. Names typed
  after `/msg` become chips (`absorb`), only while `/msg` is being typed; chips from the To
  button or a person's "Send a Message to …" (`picked`) leave the text alone. While there are
  chips the list (`offered`) opens only for a name begun after `/msg`. Send sends
  `/msg a, b: text` (`message`), but a typed `/msg …` or `/all …` goes as typed; chips clear
  after sending. ChatScreen keeps the chips (rememberSaveable), so the strip's menu can add one
  and focus the box. Backspace in an empty box takes the last chip only where the key reaches
  the app (a hardware keyboard): on-screen keyboards keep it, so × is the dependable way. A
  picture with chips isn't sent (a toast says so). A
  user_message_chunk with `_meta.plasmallm.to` (`{all}` or `{tabs}`) becomes
  `ChatItem.User.to`, its "[To …] " prefix dropped, and UserBubble heads it "You – to …" in
  blue. Step 2 (later): chips in a "To:" row, a To picker, and "Send a message to …" on a
  person's long press. Tests: `TabMessagesTest`.
- **The Claude plan's use** (protocol 28, `PlanUse`; the user's request and pick, option B,
  2026-12-03). `_plasmallm/state` has `plan {session, sessionResetsAt, week, weekResetsAt}`
  (percents, ms), the whole account's; a Claude reply's `usage_update` has the same in
  `_meta["_claude/rateLimit"].unifiedWindows` (`five_hour`, `seven_day`: fractions, seconds),
  which works with any Claude agent and an older PlasmaLLM. Both merge into `ChatState.plan`
  window by window (a window not reported keeps the last); it stays across chats and goes
  with another profile. Composer's `UsageBar` shows "Chat N%", "5 h N%" and "Week N%" side by
  side (labels can be switched off in the context panel, `ViewSettings.usageLabels`), each in
  `usageColor` (option A, the user's pick: the theme's colour, amber from 80%, or 60% for
  Chat, red from 95%); with the plan known, each keeps its slot, a Spacer where one is missing.
  The context panel's switches (`SwitchRow`) turn on a tap anywhere on their line; past its `resetsAt` a window counts as 0
  (`PlanWindow.percentAt`, redrawn at the reset by `rememberResetClock`). The context panel
  has a "Claude plan" section with the reset times. Tests: `PlanUseTest`.
- **Each device follows its own tab** (protocol 25, `PlasmaLlm.OWN_TAB`; PlasmaLLM's
  docs/device-own-tab.md, the user's wish of 2026-12-02 to watch one chat on the laptop and
  another on the phone). Only when both ends say 25 (`ChatState.ownTabs`); before, devices
  follow the laptop's front tab as described above. `_plasmallm/state` is this device's: its
  chat is its own tab's, `PlasmaChat.tabId` names that tab, and `ChatState.followedTab` (the
  front tab before 25) is the tab whose agent `session/list` and `session/load` go to
  (`followedAgentId`); `otherTabs` are all the others, the laptop's front one included, and
  `switchStopsWork` is false, as nothing stops. A load of another agent's bookmarked chat
  names that agent (`loadAgentFor`, `_meta.plasmallm.agent`), and PlasmaLLM opens it in a tab
  of its own in the back; an answer with `newTab` adds "Opened in a new tab on the computer".
  The screen moves only when its own tab changes under it (`AgentController.onHostState`
  sets `MoveReason`: the tab closed, i.e. its `tabId` is gone from `tabs`, or another chat
  was opened in it; `noteMoved` says which). After a dropped connection, and on Connect
  (the profile's last chat, `resumeSessionId`), it loads the chat it showed if a tab still has
  it, else the front tab's, saying the chat is no longer in a tab. The Chats panel marks the
  laptop's front tab among the other tabs "in front".
  Every tab's `_plasmallm/turn` comes with its `tabId`: only the shown chat's sets
  `turnByUser`, any person's still lets the tablet go on after a Stop (`userTurn`). The
  tablet's connection gets `_plasmallm/person_message` for a person's message in a chat it
  doesn't show, checked by `holdIfAsked` and `releaseIfAsked`, so a 🛑 in any tab holds the
  tablet. Tests: `OwnTabTest`.
- **PlasmaLLM's own messages** (docs/companion-protocol.md, "How PlasmaLLM shows its own
  messages"; the user's option C, 2026-12-01): what PlasmaLLM sends the agent by itself,
  often steered into its turn, never shows as the user's. `PlasmaNote` knows each by how it
  starts, as the window's `fromApp` and `tour` do, and `ChatItem.User.plasmaNote` marks it
  (read again as its chunks come in, as "[From Plasma LLM] " alone is already one):
  - folded to one line (`ToldFold`, ui/AppMessages.kt), a tap opening its words: the
    warnings at 80% of the chat's compaction point or of the Claude plan's 5-hour session
    or week (its item 45: `CONTEXT`, `[From Plasma LLM] This chat's context is at about `,
    and `PLAN`, `[From Plasma LLM] The Claude plan's `), that Linux stopped a program of the
    agent's for its memory (from 2026-12-28: `MEMORY`, `[From Plasma LLM] Linux stopped a
    program `, after the others when due together, "a program ran out of memory and was
    stopped" in the line), the code map's answer to the
    agent's second search for a name (its item 56: `SEARCH`, `[From Plasma LLM] You
    searched for `) and the tour (`TOUR`, `[Welcome to Plasma LLM] `). `PlasmaNote.line`
    gives the window's words after the badge: "told the agent: this chat is 84% full ·
    the plan's 5-hour session is at 85%" (its `usageFacts`), "code_map's answer:
    save_store · store.py:1 · 3 uses in 2 files" (its `searchFacts`; the tag of what came
    of it stays on the laptop), "gave the agent a short tour";
  - whole (`AppMessage`), under the badge and "sent automatically": `WAKE` (`Plasma LLM
    woke you, as you asked with wake_me`), `RESTART` (`Plasma LLM restarted, as you asked
    with restart_app`) and `OTHER`, the rest of its `[From Plasma LLM] ` messages.

  Each carries the window's badge (`AppBadge`: "Plasma LLM" on `#a580e0`, its words
  `#1b1530`) and a border in that violet; the user's purple stays for their own message
  sent while the agent worked. blast_radius's message keeps its card and folds the same
  way. `PlasmaNote.title` is the line without the badge, for the widget ("Plasma LLM told
  the agent: …", "Plasma LLM gave the agent code_map's answer: …", or a whole one's words).
  Text matching only, so any PlasmaLLM, and only in a PlasmaLLM chat. Tests:
  `PlasmaNoteTest`.

  Steered chunks from PlasmaLLM (`_meta.plasmallm.steered`, live and in the
  history) are shown the same way (`UserMessageChunk.steered`). Without PlasmaLLM,
  Claude's adapter is called directly when its `initialize` says
  `_meta.steering.supported` (`AgentCapabilities.steering`), with
  `_meta.steering.idleBehavior: "promptRequired"`, so it answers `injected` or
  `promptRequired`. A 🛑 typed during a turn goes to `halt()` (Stop, then the
  hold message) when the chat may use the tablet. An older PlasmaLLM, or (without
  PlasmaLLM) an agent that doesn't offer steering, keeps the button on Stop while it works. Tests: `SteeringTest`.
- `_plasmallm/state` naming another chat → load it (states with an empty
  `sessionId` are ignored). `_plasmallm/turn` started/ended → `ChatState.remoteTurn`
  and `busy` for turns sent elsewhere, plus the background notification.
  `_plasmallm/permission_resolved` → close the prompt (answered "cancelled", which
  PlasmaLLM ignores). So the prompt's "Cancel the turn" sends `session/cancel`
  (`AgentController.cancelTurnFromApproval`), as ACP wants before a "cancelled" answer;
  PlasmaLLM then answers the agent and sends `permission_resolved`. Tests:
  `PlasmaLlmTest.cancelTheTurn…`.
- Errors carry `error.data.plasmallm.reason`: `not_open_chat` makes the phone follow
  the open chat; a failed load doesn't start a new chat of DroidACP's own (PlasmaLLM
  already did, and names it).
- Prompts typed elsewhere arrive as `user_message_chunk`s with a `messageId`;
  consecutive user chunks are only merged when their ids match.
- The "finished" notification has a Reply button (Android direct reply,
  `service/ReplyReceiver.kt` → `AgentController.sendReply`). The reply only goes to
  the chat the notification came from: if the phone has followed PlasmaLLM to
  another chat, or a turn is running, it isn't sent and the notification says why.
  A prompt PlasmaLLM refuses (`busy`, `not_open_chat`, `no_chat`, ...) becomes
  `AgentEvent.PromptFailed` with the text kept, and tapping that notification puts
  it back in the message box. This works the same for bridge and built-in agents.

All of this lives in `core/.../acp/PlasmaLlm.kt` and `AgentController.kt` (the
`plasma` parts of `Link`). Not built yet: a side chat, and the PlasmaLLM-style side
panel on tablets.

### The tablet relay (TabDesk)

A PlasmaLLM agent can let PlasmaLLM's agent use this tablet through TabDesk
(`Profile.useTablet`, shown only where TabDesk is installed). Three parties, each
with its own spec: PlasmaLLM's `docs/companion-protocol.md` (the tablet extension,
version 2), TabDesk's `docs/agent-control.md` (its Binder interface, version 1), and
the shared plan the three were built from. DroidACP passes MCP messages through and
reads only their envelope; TabDesk decides what's allowed.

- **Offering.** The tablet is offered when PlasmaLLM's `initialize` answer has
  companion protocol ≥ 2 and `agentCapabilities.mcpCapabilities.acp`, the profile's
  switch is on, and TabDesk says DroidACP is approved. It's declared as
  `mcpServers: [{type: "acp", name: <tablet's name>, serverId: "droidacp:<uuid>"}]` in
  every `session/new`, `load` and `resume`; when the offer changes mid-chat (TabDesk
  approves DroidACP, the switch goes on), a `session/resume` with
  `_meta.plasmallm.declareOnly` declares it again without reloading the chat.
- **Calls.** PlasmaLLM sends `mcp/message {serverId, requestId, method, params,
  sessionId, toolCallId}`; `TabletRelay` checks it (switch on, this serverId, a valid
  message, a free requestId), sends the MCP request to TabDesk under the Binder id
  `c<n>:<requestId>` (`<n>` numbers DroidACP's connections to PlasmaLLM), and answers `{result: {result | error}}`. Errors of its own:
  -33001 when the tablet isn't available (with why, in words that follow PlasmaLLM's
  "The tablet isn't available right now: "), -33002 when the call failed on the way,
  -32800 when cancelled, -32602 for a malformed or duplicate call.
  `$/cancel_request` cancels a running call, at TabDesk too.
- **TabDesk.** `app/.../tablet/TabDeskLink.kt` binds `dev.tabdesk.action.AGENT` only
  while the switch is on for the agent in use (so TabDesk's "wants to use this tablet"
  comes only when asked), checks `version()` is 1, `connect()`s its callback, and
  reads answers from `reply` or a `replyStream` pipe (up to 12 MiB, under the WebSocket's 16 MiB send limit). TabDesk's process
  dying fails the running calls with -33002; Android binds again by itself.
- **Files** (plan D17, with TabDesk's T13 and PlasmaLLM's P11, companion protocol 14,
  `PlasmaLlm.FILES`). PlasmaLLM's own `get_file`/`put_file` move a file in chunks of at
  most 1 MiB (`folder_read`, `folder_write`), sent only to a tablet whose DroidACP says
  14, which pass through like any call. A message over 32 Ki characters
  goes to TabDesk as `sendStream`: `TabletRelay.checkSize` first refuses it with -33002
  if TabDesk's `status()` hasn't `send_stream: true` (`TabletStatus.streams`; the
  interface version stays 1), and with -32600 over 2 MiB of UTF-8. `TabDeskLink.stream`
  then writes it into a pipe on a writer thread; a failed write means TabDesk closed its
  end (a stall, a cancel, too big) and won't answer, so the call ends with -33002. An
  answer over 1 MiB (a chunk read, a screenshot) waits until the WebSocket's queue holds
  under 1 MiB (`Transport.queuedBytes`, OkHttp's `queueSize()`), for up to 30 s, so
  answers can't pile up to the 16 MiB at which OkHttp closes the connection.
  `_plasmallm/tool_progress {sessionId, toolCallId, text}` ("Copying report.pdf to the
  tablet: 3 of 8 MB") is kept in `ChatState.toolProgress` for the chat shown, and shown
  under the running tool's card (`progressOf`) and in the ongoing notification in place
  of "Working…" or after "The agent is using this tablet:" (`toolProgressNow`), never on
  the lock screen's version. PlasmaLLM also sends the tablet another tab's progress; that
  chat isn't shown, so its line is kept in `ChatState.tabletProgress` for the notification
  only, and goes 5 s after the last one (`PROGRESS_TIMEOUT_MS`). It never enters the chat's history, and goes when the call
  or the turn ends, the chat changes or the connection closes.
- **Stop.** Stop on the tablet bar calls TabDesk's `stop()` and cancels the turn; Stop
  on TabDesk's notification arrives as `onControlState("stopped", "tabdesk")` and
  cancels the turn of the chat the last tablet call came from: the chat on screen, or,
  from PlasmaLLM's protocol 13, a back tab's (protocol 12 names the tab that made a
  call; before 13, PlasmaLLM cancels only the front tab's chat). Either way
  TabDesk refuses calls until `resume()`, which DroidACP calls on the user's next
  message (`_plasmallm/turn` with `by: "user"`, or a prompt sent here), never on a
  turn the app started by itself.
- **Pause** (plan D11, TabDesk's tool list 2). A real touch on the screen while the agent
  is acting arrives as `onControlState("paused", "touched")`: TabDesk drops the running
  calls and answers none, so `TabDeskLink` fails them with `PausedOnTablet`. `TabletRelay`
  answers a `tools/call` with TabDesk's own `paused` refusal (`TabletStatus.pausedRefusal`,
  an MCP result the agent reads) and any other method as cancelled (-32800). The turn
  that used the tablet is cancelled as for Stop. The bar says "Paused because you touched
  the screen…" (or only "Paused on the tablet…" for another reason), and the user's next
  message calls `resume()`.
- **Action cards** (plan D12). `TabletActions` puts the acting tools' arguments in words
  for the card, the widget and the ongoing notification: `Tap “Send”`, `Type 12 characters
  into “Message”`, `Press Back`. The text to type is never in these words, only its
  length; the card's arguments, shown when it's opened, still hold it as the agent sent
  it. The notification's public version leaves the action out, for a lock screen set to
  hide sensitive content; otherwise Android shows the whole notification there.
- **🛑 Hold** (plan D20). `AgentController.holdTablet()` saves the hold first
  (`Tablet.held`, kept in the app's `tablet` preferences by `TabDeskLink.saveHeld`),
  ends the running calls refused and stops TabDesk; it cancels the turn only if the
  agent is using the tablet at that moment. While held, `TabletRelay` refuses every `mcp/message`
  itself with -33001 and its `HELD` reason, including calls already running, and the
  user's next message calls no `resume()`. Only `releaseTablet()` (the bar's or the
  menu's "Let it go on", after one confirm dialog) lifts it, and calls `resume()` whenever
  TabDesk is connected. The refusal's reason travels with the cancel (`Refused`), so a
  hold lifted at once still answers the cancelled call -33001. The tablet
  stays declared meanwhile, so lifting it works in the same chat; TabDesk's own
  Continue doesn't lift DroidACP's hold.
- **🛑 by message** (plan D21). A user message that `TabletRelay.isHoldMessage` (starts
  with 🛑, or is just "stop/hold the tablet/device") holds the tablet on the device that
  offers it: typed here (`sendPrompt`, before `userTurn()`), or typed elsewhere and seen
  as a `user_message_chunk`, but not one replayed by `session/load` (`replaying`), nor a
  note from another tab's agent. It doesn't cancel the turn, which is usually the
  message's own.
- **Lifting by message** (plan D23). `TabletRelay.isReleaseMessage` ("let the tablet go
  on", "release the tablet", whole) lifts a hold on the device that offers the tablet,
  through `Link.releaseIfAsked`: typed here, or seen as a `user_message_chunk` while
  `turnByUser`, set from the turn's `_plasmallm/turn` `started` `by: "user"` and cleared
  when it ends. So never one PlasmaLLM or Claude sent (`by: "app"`: wake_me, notes,
  Claude's own turns), one in a turn not said to be a person's, a replayed one, or an
  agent's note. `ChatState.offersRemoteRelease` puts "Let the tablet go on…" in the menu
  of a device without the tablet; it sends `RELEASE_MESSAGE` after a confirm.
- **Halt, in the box's button's menu** (plan D22; a button of its own until 0.1.134).
  `ChatState.canHalt`: while a turn runs in a PlasmaLLM chat whose `tabletTools` isn't
  off, on any device, a long press on the button offers it (`ActionButton` in
  `ui/Composer.kt`), so it's never pressed by accident. `AgentController.halt()`
  holds this tablet at once if it offers one (`holdIfAsked`), cancels the turn, then sends
  `HALT_MESSAGE` (🛑) as soon as the chat is idle: PlasmaLLM refuses `session/prompt`
  while a turn runs (`busy`), so a phone can only reach the tablet after the turn. The
  tablet's DroidACP holds on that message by D21. `halting` hides Halt meanwhile;
  if the connection closes first, a note says the 🛑 wasn't sent.
- **Approval elsewhere.** `_plasmallm/permission_elsewhere` marks a tool call as
  waiting for an answer on the phone or laptop (the tablet is the device being
  driven), until `permission_resolved`.
- **Reconnecting.** An agent that uses the tablet connects again by itself after a
  drop (2 s, 5 s, 10 s, ... up to 5 minutes, the wait starting again once a chat has
  opened), and the foreground service stays up meanwhile. A refusal (HTTP 4xx, such as
  a rejected token, or an invalid address: `ConnectionRefusedException`) ends it. A drop
  it recovers from raises no alert; one it gives up on does. An edit of the agent saved
  while connected is used from the next connection on, a reconnect too. Disconnect
  while a reconnect waits ends the failed connection as `Disconnected`.
- **Busy (HTTP 503, protocol 36).** PlasmaLLM answers the upgrade with 503 and
  `{"error": "…"}` when Tailscale couldn't check the device in time (before, a 403).
  `WebSocketTransport` shows the other end's `error` as the reason, for any HTTP
  answer (up to 200 characters; else "HTTP 503 …" or "The bridge rejected the token"),
  and ends a 503 with `ServiceUnavailableException`. A device without the tablet (a
  phone) then tries again after 2 s, 5 s and 10 s (`BUSY_DELAYS_MS`), then stops with
  the reason and no alert; one with the tablet keeps its own schedule above.
- **After a reboot** (plan D15). `AfterReboot.change` decides from the state which agent
  to connect after a reboot: one that uses the tablet while its connection is wanted
  (connecting, connected or waiting to reconnect). Another agent, or Disconnect, forgets
  it; a failure that gave up, or the app starting with no agent, leaves it. `DroidAcpApp`
  keeps it in `ProfileStore.afterRebootId`, and `service/BootReceiver` (on
  `BOOT_COMPLETED`, sent after the first unlock) calls `connectAfterBoot()` and starts
  the foreground service while Android allows it. Android 15 doesn't allow a `dataSync`
  service from `BOOT_COMPLETED`; `AgentService` is `remoteMessaging` from Android 14 on.
  A first connection that fails because the network isn't up yet is tried again as for
  a drop.
- **Battery** (plan D14). `service/Background` asks with Android's
  `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` dialog (else the list of apps): when the
  tablet setting goes on, and from the "With the screen off" card on any agent's form,
  shown until DroidACP is left out of battery optimisation.
- **UI.** `ui/TabletBar.kt` (over the message box) and `ui/TabletSettings.kt` (on the
  agent's form, with "Quiet on this device", `Profile.quietHere`, which drops this
  agent's event notifications on the tablet).

Tests: `TabletRelayTest` runs the relay and the controller against a fake
PlasmaLLM and a fake TabDesk; the Binder side was tried on an emulator against
TabDesk's build.

### The people link (TabDesk's desktop)

TabDesk's desktop can show the open chat's Pixel Person, big (TabDesk's
`docs/people-link.md`, version 1). This is apart from the tablet relay: no approval, and
it works for every chat.

- **`app/.../people/PeopleService.kt`**, exported with the action
  `com.droidacp.action.PEOPLE`, serves `IPeopleService` (`watch`, `unwatch`) and calls
  `IPeopleCallback.onChanged(json)` (one-way), from `app/src/main/aidl/com/droidacp/people/`,
  the same files as TabDesk's. TabDesk binds without `BIND_AUTO_CREATE`, so it never
  starts DroidACP; `DroidAcpApp.onCreate` binds the service to DroidACP itself
  (`PeopleService.keepUp`), so it's there whenever DroidACP's process is.
- **The caller:** `watch` checks `Binder.getCallingUid()`: its packages must be exactly
  `dev.tabdesk`, signed with TabDesk's release key (`hasSigningCertificate` with
  `CERT_INPUT_SHA256`, which follows its v3 lineage; on Android 8.0 and 8.1, the SHA-256 of
  `GET_SIGNATURES`). Anyone else gets a `SecurityException`.
- **Sending:** the watchers are in a `RemoteCallbackList`. A new one gets the state at once.
  While any watch, the controller's state and the switch are turned into JSON
  (`DesktopPerson.json`), and sent only when it differs, at most one every 250 ms, the
  newest when they're up (`conflate` and a delay).
- **The switch** is `ViewSettings.showOnTabDesk` ("Show the open chat on TabDesk's
  desktop" in Session settings, shown where TabDesk is installed, on by default). Off,
  only `{"v":1,"chat":null,"sharing":false}` is sent.

Tests: `DesktopPersonTest` (the JSON, and that it's the strip's person).

## The built-in agent ("On this device")

`core/.../agent/`. A small coding agent in the spirit of Claude Code:

- **Loop** (`AgentSession.kt`): send the conversation to the Claude Messages API,
  run the tool calls in the reply, append results, repeat until the model stops
  (capped at 200 requests per turn). Streaming, adaptive thinking (summarised and
  shown), prompt caching, effort setting, server-side fallback on refusals.
- **Model client** (`AnthropicModelClient.kt`) on Anthropic's official Java SDK;
  the loop itself only sees a small `ModelClient` interface (so tests use a fake,
  and other providers could be added as more implementations).
- **Tools:** Read (with line numbers), Write, Edit (exact unique match, shown as a
  diff before approval), Glob, Grep (both in pure Kotlin), Bash (Android's
  `/system/bin/sh`, timeout, output cap), TodoWrite (shown as the plan bar), and
  Anthropic's server-side web search/fetch (toggle).
- **Permissions** (`Permissions.kt`), modes named after Claude Code's: Ask first,
  Accept edits, Plan (read-only, edits/commands refused), Don't ask. Reads inside
  the project are free; edits and commands ask; "always allow" can be remembered
  per session for edits or per command word (`ls`, `git`), never for compound
  commands (`&&`, pipes, redirection).
- **Context:** system prompt plus the project's `CLAUDE.md` or `AGENTS.md`;
  `/init` writes a `CLAUDE.md`.
- **Sessions** saved as JSON in app storage (API-format messages plus the ACP
  updates for replay).
- **Limits:** no git/compilers unless the device has them; no MCP, subagents,
  hooks or context compaction yet.

## Cloud mode

`core/.../cloud/`. Wraps Claude Managed Agents (beta) as an ACP agent:

- First use creates one Managed Agents *agent* and *environment* named
  "DroidACP" in the user's account (ids remembered per API key); each chat is a
  Managed Agents *session*, created with that session's model/effort/tools as
  overrides. An optional GitHub repository is mounted, with the token kept on
  Anthropic's side.
- `session/prompt` → send `user.message`, then relay the session's event stream
  until it goes idle. Tool calls that need approval become ACP permission
  prompts (`user.tool_confirmation`). Stop → `user.interrupt`. A dropped stream
  is reopened and the gap filled from the event history, de-duplicated by id.
- Modes: Auto (the server judges each call), Ask first, Don't ask. Model, effort
  and web search apply to the next new session.
- History lives on Anthropic's side; `session/load` replays it from the events.

## Testing

```sh
./gradlew :core:test            # ~120 tests: protocol, transcript, markdown, diff,
                                # both built-in agents (scripted fake model / fake
                                # cloud), SDK adapters against a local fake server,
                                # the PlasmaLLM companion against a fake PlasmaLLM,
                                # the tablet relay against a fake PlasmaLLM and TabDesk,
                                # moving between chats against a fake ACP agent
node bridge/acp-bridge.js --port 18765 --token test -- node bridge/mock-agent.js &
DROIDACP_BRIDGE_URL=ws://127.0.0.1:18765 DROIDACP_BRIDGE_TOKEN=test ./gradlew :core:test
                                # adds end-to-end tests through the real bridge
```

The end-to-end tests also run against PlasmaLLM's phone access (with
`node bridge/mock-agent.js` as its agent): leave `DROIDACP_BRIDGE_TOKEN` empty and
set `DROIDACP_BRIDGE_CWD` to the folder PlasmaLLM has open.

GitHub Actions runs both on every push, builds a signed release APK, and
publishes it as a GitHub Release for pushes to `main` (`DroidACP-0.1.<run>.apk`).
Releases are signed with a private key from the repo's secrets
(`DROIDACP_RELEASE_KEYSTORE`, `DROIDACP_RELEASE_PASSWORD`); locally it comes from
`~/.gradle/gradle.properties`. The key in `keystore/` is a public development key
for debug builds only.

## Known gaps and good next steps

Roughly in order of value:

1. **Try the two in-app agents on a real device** and fix what turns up. The
   riskiest part is the release build's code shrinking around the Anthropic SDK.
2. **Try the tablet relay on the real tablet** (after review), then its next
   phases in the shared plan: TabDesk's tools that act, not just read, and the
   phone's part in approving them. Then a side chat and a PlasmaLLM-like side panel
   on tablets.
3. **Answer agent-side `fs/*` requests** when the agent and app share files, and
   show the agent's `terminal` output: currently declined by design.
4. **Other model providers** for the built-in agent (an OpenAI-compatible client
   would cover many; Gemini has a free tier) behind the existing `ModelClient`.
5. **SSH transport**: start an ACP agent over SSH, so a PC needs nothing but an
   SSH server. Another `Transport` implementation.
6. **Context compaction** for the built-in agent's long sessions.
7. **File transfer**: download a build artefact from the PC or the cloud
   container to the phone.
8. UI polish for parity with a desktop client: per-message copy/retry, search in
   the conversation, a richer slash-command picker.

## Where to look

| To change... | Look at |
| --- | --- |
| What the chat screen shows | `app/.../ui/ChatScreen.kt`, `MessageViews.kt`, `ToolCallCard.kt`, `AppMessages.kt` (PlasmaLLM's own messages), `BlastCard.kt`, `SwitchCard.kt` |
| How updates change the chat | `core/.../chat/Transcript.kt` (+ `TranscriptTest`) |
| Protocol requests / parsing | `core/.../acp/AcpClient.kt`, `AcpTypes.kt` |
| Connection lifecycle, resume | `core/.../chat/AgentController.kt` |
| The tablet relay (TabDesk) | `core/.../tablet/TabletRelay.kt`, `TabletLink.kt`, `app/.../tablet/TabDeskLink.kt` |
| The PlasmaLLM companion | `core/.../acp/PlasmaLlm.kt`, the `plasma` parts of `AgentController.kt` (+ `PlasmaLlmTest`) |
| Picking a transport per agent | `app/.../DroidAcpApp.kt` (`transportFactory`) |
| The add/edit agent form | `app/.../ui/ProfilesScreen.kt`, `FolderPicker.kt` |
| The message box, its one button (Send, microphone, Stop, Halt) and the usage bars (context, plan) | `app/.../ui/Composer.kt` |
| The microphone and "Read aloud" | `app/.../ui/Voice.kt`, `VoicePicker.kt` (the voice and speed), `VoiceIcons.kt`, `core/.../chat/SpeakableText.kt` |
| Pictures full screen, zoomable; Save and Share | `app/.../ui/ImageViewer.kt`, `PictureActions.kt`, `core/.../chat/PictureFile.kt` |
| The Pixel People | `core/.../people/` and `sprites.txt`, `app/.../ui/PeopleStrip.kt`, `tools/pixelpeople/preview.py` (see `docs/PIXEL-PEOPLE.md`) |
| Colours and typography | `app/.../ui/Theme.kt`, `app/src/main/res/values/colors.xml` |
| The bridge | `bridge/acp-bridge.js`, `bridge/README.md` |
