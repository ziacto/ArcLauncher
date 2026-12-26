# DroidRun / Mobilerun and Google Voice Access: what Andy can learn

Research date: 2026-12-24. Sources: source code (DroidRun and its Portal app), Google help pages, and memory where marked.
Andy files referenced are in `app/src/main/java/dev/arc/launcher/data/agent/` unless stated.

## 0. Licences (read this first)

| Project | Repo (current name) | Licence | What we may do |
|---|---|---|---|
| DroidRun Python framework (agents, prompts, filters, macros, MCP) | `droidrun/droidrun` now redirects to `droidrun/mobilerun` | **MIT** (c) 2025 Niels Schmidt | Copy code or prompts with the MIT notice; credit in `ui/overlay/LicensesScreen.kt` |
| DroidRun Portal (Android accessibility app) | `droidrun/droidrun-portal` now `droidrun/mobilerun-portal` | **AGPL-3.0** | **Ideas only.** Copying any Kotlin from it into Andy would make Andy AGPL. Re-implement from the Android SDK docs |
| `mobilerun-agents` (new home of the LLM agent loop from v0.7 on) | not public | proprietary | Nothing. The agent code below comes from the MIT tag `v0.5.9` |
| Google Voice Access, Camera Switches, Project Activate | closed | proprietary | UX ideas only. Command phrasing is not protected, but don't copy assets or strings wholesale |

Note: since v0.7, `pip install droidrun` is a thin shim. The planner, executor and fast-agent code lives only in git tags up to `v0.6.x` (MIT). We studied `v0.5.9`.

## 1. DroidRun: findings from the source

**Architecture (v0.5.9, `droidrun/agent/`)**
- `DroidAgent` orchestrates two modes:
  - **Reasoning mode**: a `ManagerAgent` (planner) feeds an `ExecutorAgent`. The executor performs one atomic action per subgoal, then control returns to the manager.
  - **Direct mode**: `FastAgent` uses XML tool calls, with `parallel_tools` letting it batch several actions when "targets are visible and won't move". Andy's 5-action burst is the same idea and already better, because it remaps targets between actions.
- Each role can use a different LLM (`llm_profiles.manager/executor/fast_agent`). The suggested setup is a strong model for the manager and a cheap or fast one for the executor.
- **Planner prompt** (`config/prompts/manager/system.jinja2`):
  - The manager rewrites `<plan>` every turn, keeping the current subgoal first.
  - `<add_memory>` is append-only memory with step context ("At step 5 I obtained X from Y"). The prompt says to keep facts in memory, not on the clipboard.
  - `<request_accomplished success=…>` is allowed "ONLY after … concrete actions".
  - A `<potentially_stuck>` block is injected with the last *k* failed actions.
- **Stuck escalation** (`droid_agent.py: handle_executor_result`): 2 consecutive executor failures (`err_to_manager_thresh=2`) set `error_flag_plan`. The manager then sees the error history and must revise the plan.
- **Executor prompt** (`config/prompts/executor/system.jinja2`):
  - It is deliberately "a dumb robot": parse the subgoal, pick one atomic action, and never repeat a failed one.
  - Pop-up policy, verbatim: *"For any pop-up window, such as a permission request, you need to close it (e.g. `Don't Allow` or `Accept & continue`) before proceeding. Never choose to add any account or log in."*
  - It also carries text recipes: clear a field by long-pressing backspace; copy and paste via long-press then the action bar.
- **App cards** (`config/app_cards/*.md` plus `app_cards.json` mapping package to file): short per-app guides, for example where Gmail's compose button is and its search operators. They are injected into the planner and executor prompts when that app is in front. This is cheap, effective domain knowledge.
- **Live corrections**: an `<external_user_message>` block lets the user steer a run in progress ("treat as newest guidance, keep completed progress").
- **Verification / done**: no separate checker in v0.5.9. The manager judges completion from the screenshot plus the tree. Newer mobilerun adds `expect`: a read-only "check, without changing anything, whether: {condition}; passed=true only if clearly true" (`mobilerun/assets/prompts/devices/expect.jinja2`).
- **State formatting**:
  - `tools/formatters/indexed_formatter.py` emits a header (`App`, `Keyboard: Visible/Hidden`, `Focused Element: '…'`) and then `index. className: resourceId; checkedState, text - bounds`.
  - `ConciseFilter` drops off-screen nodes and nodes of 5 px or less.
  - Newer versions offer **normalized 0–1000 coordinates** so screenshots can be resized freely.
- **State fetch robustness** (`tools/ui/provider.py`): retries with backoff, and restarts the accessibility service once mid-retry if the tree comes back empty.
- **Macros** (mobilerun `macro/`, MIT):
  - A successful run becomes a JSONL of actions, each with **before/after structural screen fingerprints**.
  - Replay needs no LLM. It waits up to 5 s for the guard (similarity ≥ 0.85, polled every 0.5 s) and raises `MacroMismatch` with the failing phase (`before` / `action` / `after`).
- **MCP**:
  - Mobilerun ships a hosted MCP server (`mobilerun mcp install --agent claude-code|codex|cursor`) that drives cloud phones.
  - The older `droidrun/mcp/adapter.py` is the reverse direction: it pulls external MCP tools *into* the agent as custom tools.
  - Neither runs on the phone. The phone side is the Portal's local API (below).
- **Credentials**: `type_secret(secret_id, index)` lets the model type a password by ID without ever seeing it.

**Portal (AGPL, ideas only), `mobilerun-portal/app/src/main/java/com/mobilerun/portal/`**
- **Multi-window tree** (`core/AccessibilityRootResolver.kt`): it starts from `rootInActiveWindow`, then also collects every `TYPE_APPLICATION` window whose **layer is above** the active window, sorted by layer. If there is no active root, it collects `TYPE_APPLICATION` and `TYPE_SYSTEM` windows. **This is how it sees dialogs, permission prompts and bottom sheets that live in their own window.** Andy reads only `rootInActiveWindow` (`AndroidExecutor.snapshot`), although `flagRetrieveInteractiveWindows` is already enabled.
- **Numbered overlay** (`ui/overlay/OverlayManager.kt`, `MobilerunAccessibilityService.collectVisibleElements`):
  - Every visible element larger than 5 px gets a sequential `overlayIndex` (DFS order, starting at 1), shared by the LLM prompt and the overlay.
  - Each box is drawn in one of 8 rotating colours, with the number in a filled tag at the top-right corner.
  - The overlay refreshes every 250 ms while visible and is hidden for screenshots.
  - Element display text falls back in order: text, then contentDescription, then resource-id tail, then class name.
- **Snapshot reuse**: the cached element list is reused when it is under 750 ms old *and* the package, activity and screen size are unchanged (`shouldReuseVisibleElementsSnapshot`). This is a cheap latency win.
- **Tree JSON** (`core/AccessibilityTreeBuilder.kt`) exports far more than Andy:
  - `hint`, `stateDescription`, `paneTitle`, `tooltipText`, `error`
  - `rangeInfo` (sliders), `collectionInfo` / `collectionItemInfo` (row/col)
  - `isDismissable`, `isHeading`, `textSelectionStart/End`, `liveRegion`
  - It also has a depth guard and a cycle guard.
- **Typing**:
  - `inputText` uses `ACTION_SET_TEXT` and respects the selection (it inserts at the cursor rather than replacing) and the hint text.
  - `skydive/Typist.kt` (Android 13+) uses **`AccessibilityService.onCreateInputMethod()`**, so the service gets its own `InputConnection`. It types, sends Enter, Tab, arrows and Delete into the focused field **without switching the user's keyboard**, and refuses password inputTypes.
- **Local control API** (`docs/local-api.md`):
  - HTTP on :8080 and WebSocket JSON-RPC on :8081, both requiring a **per-install auth token**. A ContentProvider serves adb.
  - Methods: `state`, `tap`, `swipe`, `global`, `app`, `keyboard/input|clear|key`, `screenshot`, `packages`, `clipboard/*`, `app/deep-links` and others.
  - A foreground notification is shown while a server is running ("Portal local server running"), and a reverse WebSocket option exists for cloud use.
- **"Skydive"** (`skydive/`): a ChatGPT realtime-voice co-pilot.
  - The model sees streamed frames and drives `DeviceHands` (tap/swipe/type/key, plus a drawn pointer and annotations).
  - The TTS queue drops stale replies, and **the microphone rests while the phone speaks** so the model doesn't hear itself.
  - Each command gets exactly one result. Queued input from an interrupted turn is discarded (`Device.interrupted()`).

## 2. Google Voice Access: findings

From the help pages ([commands](https://support.google.com/accessibility/android/answer/6151854), [settings](https://support.google.com/accessibility/android/answer/6151843), [get started](https://support.google.com/accessibility/android/answer/6151848)); items marked *(memory)* are from my own knowledge.

- **Three ways to target something**:
  1. Say its text ("Tap OK", or just "OK").
  2. **"Show numbers"**, then "Tap 7" or just "7". Settings option: *Number labeling* applies to **all items, or only items without text labels**.
  3. **"Show grid"**, then "Tap 7", with "More squares" / "Fewer squares" to change density, plus "Swipe left on 12", "Long press 8", "Drag 10", "Pinch out 11". The grid handles anything the accessibility tree misses (games, canvases, maps).
- "Show labels" draws names. *Recognize common icons* adds labels such as "Back" to unlabeled icons. Duplicate or hard-to-say labels fall back to numbers. *(memory)* When "Tap Reply" matches several items, Voice Access numbers only the matches and asks which one.
- **Help / discoverability**: "What can I say?", "Show all commands", "What is 7?", "Show commands for [label or number]", "Open tutorial".
- **Gestures**:
  - "Scroll down on [item]", "Scroll to top/bottom", "Swipe left edge"
  - "Check / Uncheck / Switch on [item]", "Expand / Dismiss [notification]"
  - "Increment / Decrement [slider]", and magnification commands
- **Text editing grammar**:
  - "Type …", "Insert X after Y", "Insert X between A and B"
  - "Replace X with Y", "Replace everything between A and B with C"
  - "Delete X", "Delete 3 words", "Delete the next 5 sentences", "Delete from A to B", "Delete to the end"
  - "Select X", "Select from A to B", "Select 5 sentences", "Unselect all text"
  - "Move after X", "Left 6 words", "Go to the end"
  - "Capitalize / Uppercase X", "Add a comma / period / question mark / new line"
  - "Undo", "Redo", "Cut", "Copy", "Paste", "Format email", "Show / Hide keyboard"
- **Chaining**: "Open Gmail and then search for invoices". Natural phrasing is accepted in places.
- **Activation and staying hands-free**:
  - "Hey Google, start Voice Access" and "Stop listening".
  - *Time out after no speech* (30 s).
  - *Listening behaviour on screen wake* (always / unless I said stop / never).
  - *Activate for incoming calls* (on by default); *Active during calls* (off by default, since the other person hears you).
  - *Cancel on touch*.
  - *Activation button*, or a physical key or switch (USB/Bluetooth, tap-to-toggle or hold).
  - *Require verbs*: only "Tap X" counts, not bare "X", which cuts false triggers.
  - *Feedback sounds* and *Verbosity* (all / errors / none); *Label contrast*; *Show borders*.
  - *Gaze detection* (Android 13+, beta): the front camera **processes commands only while you look at the screen**, so you can talk to people without triggering anything ([AbilityNet](https://mcmw.abilitynet.org.uk/how-to-use-gaze-detection-to-improve-voice-access-in-android-13)).
  - Password entry by voice on the lock screen ([9to5Google](https://9to5google.com/2021/06/15/voice-access-on-android-gains-password-input-and-gaze-detection-improvements/)).
- **UX lessons**:
  - Each command is one deterministic step with instant feedback, and there is no LLM in the hot path.
  - Numbers are a universal escape hatch, and the grid is the escape hatch for the numbers.
  - Users discover commands from the screen, not from memory.
  - False triggers are controlled with verbs, gaze and a timeout.

**Camera Switches / Project Activate** ([Camera Switches help](https://support.google.com/accessibility/android/answer/11150722), [Google blog](https://blog.google/outreach-initiatives/accessibility/making-android-more-accessible/)):
- **Gestures**: open mouth, smile, raise eyebrows, look left, look right, look up.
- **Settings**: a per-gesture **Gesture size** dial (with a small or big variant of each gesture) and a **Gesture hold time**. The face must return to neutral before the next gesture is recognised.
- **Actions**: gestures map to Switch Access actions (Next, Select, Previous, Pause). Scanning is *linear* or *point scan*, where lines sweep across to choose x then y.
- **Constraints**: the camera is exclusive (no other camera apps), and the phone should be mounted and charging.
- **Project Activate**: one gesture triggers a custom action, such as speaking a phrase, playing audio, sending a text or calling.

## 3. Prioritised techniques for Andy

Effort: S ≤ 1 day, M = 2–5 days, L = 1–2 weeks.

| # | Technique | Change in Andy | Benefit | Effort | Licence |
|---|---|---|---|---|---|
| 1 | **Read all interactive windows, not just the active one** | `AndroidExecutor.snapshot()`: build roots from `service.windows`. Use the active window plus `TYPE_APPLICATION` windows with a higher `layer` (dialogs, sheets, permission prompts) and `TYPE_SYSTEM` (system dialogs; skip `TYPE_INPUT_METHOD` unless typing). In `ScreenReader.snapshot`, accept `List<root>`, put the top-most window's nodes **first** under a `Dialog on top:` header, and add `paneTitle`. Also send `TYPE_WINDOWS_CHANGED` to `onEvent()` for `settle()` | Fixes "stuck on pop-ups": dialogs living in their own window are invisible to Andy today. Biggest reliability win for least code | S | Idea from AGPL Portal; re-implement from SDK (`AccessibilityWindowInfo.getLayer`) |
| 2 | **"Show numbers" overlay plus instant "tap 7" / "7"** | New `NumberOverlay` in `ui/agent/AgentOverlay.kt` draws `SnapNode.id` tags (colour-cycled, high contrast, ≥ 18 sp) from the same `ScreenSnapshot` the agent uses, so voice and LLM share one numbering. Run `ScreenDiff.stabilize` on refresh so numbers don't jump. Add to `InstantCommands.parse`: `show/hide numbers`, `(tap\|click\|press)? <n>`, `long press <n>`, `scroll down on <n>`, `type <text> in <n>`, `what is <n>` (speak the label). Settings: numbers on all items or only unlabeled; auto-show numbers after "tap X" is ambiguous (numbers on matches only) | Gives users a reliable "tap that one" when labels are missing, with zero LLM latency. The overlay also shows the LLM's numbering, which makes debugging wrong taps easy | M | Voice Access UX (idea) |
| 3 | **Grid mode for unlabeled UI** | Extend `VoiceMouse.kt` with `show grid` (3×3, then "more/fewer squares" for 4×4 or 6×6), and "7" to zoom into cell 7 recursively (a sub-grid inside the cell, like point scan), then "tap", "long press", "swipe left on 7". Reuse the existing pointer to show the cell centre. Optional: send the cropped cell to the vision model to name its icons | Covers games, maps, WebViews and canvases with no a11y nodes. Faster than up/down/left/right mouse steps | M | Idea (Voice Access) |
| 4 | **Stuck escalation plus a verify step** | In `AgentRunner.run`: (a) after **2** failed steps, or 2 turns with "No visible change" from `ScreenDiff.changeSummary`, inject a `<potentially_stuck>` block (last failed actions with errors) and require a `plan` update before the next action. (b) Before accepting `done`, run a cheap check call: "Without acting, is '<goal>' clearly complete on this screen? yes/no + evidence", using a screenshot when `supportsVision`; on "no", continue. (c) Port the manager's rule "call done only after concrete actions". Keep the existing `plan` tool as the plan store and re-show it each turn | Fewer false "done" results, faster recovery from loops, closes the planning/verification gap | S–M | DroidRun MIT (prompts and threshold logic reusable with credit) |
| 5 | **App cards** | `app/src/main/assets/app_cards/<package>.md` plus a JSON index. `AgentRunner.systemPrompt()` appends the card for `snap.packageName` (≤ 600 chars). Seed WhatsApp, Gmail, Phone, Messages, Maps, YouTube, Settings, Camera. Add a tiny "learned" card written by the agent after successful runs (opt-in) | Fewer exploratory steps and wrong taps in the apps people use most | S | DroidRun MIT (format and idea; write our own content) |
| 6 | **Pop-up policy, deterministic first** | New `Interstitials.kt`, run after `settle()` and before calling the model. Match known patterns (runtime permission dialog `com.android.permissioncontroller`, "Rate this app", cookie banners, "Not now", "Skip", "Got it", onboarding coach marks) and either auto-dismiss or ask the user via `ui.confirm` for permission grants. Add DroidRun's executor rule to the system prompt ("close pop-ups first; never add accounts or log in") | Removes whole LLM turns for common blockers | S | Idea; prompt line from DroidRun MIT |
| 7 | **Live voice corrections mid-run** | Wake word or push-to-talk during a run feeds `AgentController` a `ChatMsg.User("<user_correction>…</user_correction>")` before the next turn, instead of cancelling. "Stop" / "cancel" still abort. In the prompt: "corrections override earlier assumptions, keep completed progress" | Hands-free users can say "no, the other Sarah" without restarting a long task | S–M | DroidRun MIT (idea) |
| 8 | **Routines: record once, replay without the LLM** | New `Routines.kt`: after a successful run, save the actions as JSONL with a **structural fingerprint** per step (package, title, multiset of role+label+viewId). Target elements by label/viewId plus bounds fallback, not by number. Replay: wait ≤ 3 s for fingerprint similarity ≥ 0.85 before each step; on mismatch, hand over to `AgentRunner` with the remaining goal. Voice: "save this as 'call mum'"; "call mum" then replays | Repeated tasks become near-instant and deterministic, cutting the "slow multi-step" pain where it matters most | M | Mobilerun macros MIT (design reusable with credit) |
| 9 | **Voice text-editing grammar** | New `TextCommands.kt` parsed in `InstantCommands` while a field is focused: `select X`, `delete X`, `delete last word / sentence`, `delete all`, `replace X with Y`, `insert X after Y`, `move after X`, `add period / comma / question mark / new line`, `capitalize X`, `undo`, `send`. Implement with `ACTION_SET_SELECTION` + `ACTION_SET_TEXT` on the focused node (selection-aware insert, ignore hint text as Portal does). On API 33+, add an `onCreateInputMethod()` connection for Enter / Tab / Delete / undo key events without switching keyboards; refuse password inputTypes | Dictating and fixing messages fully by voice; today Andy can only "type" whole strings | M | Voice Access grammar (idea); `InputMethod` approach is public SDK API (Portal is AGPL, so don't copy `Typist.kt`) |
| 10 | **On-device MCP server ("Andy as a phone for other AIs")** | New `data/mcp/` foreground service. Streamable-HTTP MCP endpoint on `127.0.0.1` by default (LAN opt-in), with a **per-install bearer token** shown as a QR code plus a persistent notification while listening (as Portal does). Tools: `get_screen` (= `ScreenSnapshot.text`, numbered), `tap(id\|x,y)`, `type(id,text)`, `scroll`, `swipe`, `global(back/home/recents/notifications)`, `open_app`, `screenshot`, `run_task(goal)` (delegates to `AgentRunner`), `run_routine(name)`. **Route every action through `SafetyPolicy.classify` + `ui.confirm`**, keep the blocklist redaction, and add a "pause remote control" voice command. Use Kotlin MCP SDK (`io.modelcontextprotocol:kotlin-sdk`, Apache-2.0) | Lets Claude, Codex and others drive the phone via Andy's richer snapshot; Andy's numbered tree is already MCP-ready | L | Portal API shape is an idea only (AGPL); MCP SDK Apache-2.0 |
| 11 | **Latency trims** | (a) Reuse the last snapshot if < 750 ms old with the same package, title and size (`AndroidExecutor`). (b) Two model profiles: a fast model for burst steps, escalating to a strong model on stuck/verify (#4). (c) Optional normalized 0–1000 coordinates when sending screenshots, so images can be downscaled. (d) Add a `Keyboard: shown/hidden, Focused: "…"` header line in `ScreenReader` so the model skips "tap field first" steps | 10–30% fewer and smaller model calls | S | DroidRun MIT / idea |
| 12 | **Better labels for icon-only buttons** | In `ScreenReader.labelOf`, add fallbacks: `stateDescription`, `tooltipText`, viewId tail ("btn_send" → "send"), then the label of a child or neighbour text. Optional "recognize icons" pass: one vision call per new screen labels nodes whose label is blank, cached by `(package, viewId, bounds-bucket)` | Fewer "item \"\"" rows, so fewer wrong taps, and more nodes become speakable as "tap Send" | S–M | Idea (Voice Access "Recognize common icons"; Portal fallback chain) |
| 13 | **Discoverability and activation UX** | "What can I say?" shows a contextual card: the top 6 commands for this screen plus the label list. Settings to add, mirroring Voice Access: *require verbs*, *listen after screen wake*, *pause after N s silence*, *active during calls* (off by default), *cancel on touch*, earcons already in `Earcons.kt`, verbosity. Mute the mic while TTS speaks (Skydive pattern) if not done already | Fewer false triggers and easier learning for people who can't read long help text | S | Idea |
| 14 | **Face-gesture control (planned)** | New `data/face/` using **MediaPipe Face Landmarker** (Apache-2.0) blendshapes: `jawOpen`, `mouthSmile*`, `browInnerUp`, `eyeLook*`. Per-gesture **size threshold plus hold time** calibration, with a neutral-return requirement (Camera Switches model). Default map: eyebrows = start listening (wake without a wake word), smile = select / tap the highlighted number, look left/right = previous/next number (scan through #2's overlay), open mouth = back. Add **gaze gating**: only accept voice commands while a face is looking at the screen (optional, Voice Access "gaze detection"). Pause the camera while another app uses it, and tell the user | Gives non-speaking or noisy-environment users a full control path that reuses the numbers overlay | L | Idea from Google (closed); MediaPipe Apache-2.0 |

### Suggested order
1, 6, 4, 5 (cheap reliability fixes) → 2, 3 (the "tap that one" story) → 9, 8 → 11, 12, 13 → 10 (MCP) → 14 (face).

### Things not to copy
- Portal's Kotlin (AGPL): `AccessibilityRootResolver`, `OverlayManager`, `Typist`, the API handler. Re-implement from the SDK instead.
- DroidRun's "act as though you are the user, make reasonable assumptions" instruction. For Andy's users, ask (`ask_user`) rather than guess when the choice is consequential.
- The executor's "dumb robot, don't look at the screen" split. With Andy's burst plus remap, one capable actor and an occasional planner/verifier is faster than a manager→executor round trip on every action.
