# Mobile-Agent family and AppAgent: what Andy can take from them

Research date: 2026-12-24. Sources were read directly from GitHub (`X-PLUG/MobileAgent@main`, `TencentQQGYLab/AppAgent@main`, `Westlake-AGI-Lab/AppAgentX@HEAD`). Benchmark figures are as the authors report them; I did not re-run them.

## TL;DR

- These systems are research code. They run Python on a PC driving the phone over ADB, and their per-step budget is very large: 3–4 vision-LLM calls, OCR, icon detection and fixed sleeps of 3–10 s. **Andy's single streamed call with bursts is already faster.** Do not copy their loop shape.
- Three ideas are worth taking:
  1. **Classify each action's outcome** as success, wrong page or no change. Mobile-Agent-E's ActionReflector does this; Andy can do it locally, without an LLM.
  2. **Escalate to re-planning after 2 failures**, and stop when the same action repeats.
  3. **Self-evolving memory.** Mobile-Agent-E stores *Tips* (prose lessons) and *Shortcuts* (parameterised action macros with a precondition). AppAgent keeps per-app element documentation keyed by resource-id. AppAgentX turns repeated chains into high-level actions that replay without reasoning.
- Mobile-Agent v2 and E use a **text-only perception trick**: they turn the screenshot into a list of `(x,y); text` / `(x,y); icon: caption` entries. That would give Andy's text-only DeepSeek access to WebView, canvas and image-heavy screens through on-device OCR.
- **Licences:** MobileAgent is MIT (its `android_world_v3/` subfolder is Apache-2.0, from Google). AppAgent is MIT. The GUI-Owl / GUI-Owl-1.5 weights are MIT (HF cards). **AppAgentX has no licence file, so treat it as ideas only.**

### Andy's current state (as of this reading)

`AgentSmarts.kt` already contains `RouteMemory`, `PlanState`, `DispatchGuard`, `ScreenDiff` and `Verify`, but **none of them is referenced by `AgentRunner.kt`** (grep finds no other usage, and no tests).

`AgentTools.kt` tells the model that the `expect` argument is verified ("The agent verifies it."), but `AgentTools.parse` drops it. `plan` and `find` parse into `AgentAction.Plan`/`Find`, but `AgentRunner.runStep` sends them to `act()` → `AndroidExecutor.perform()`, which returns `"Nothing to do."`.

Several techniques below are therefore mostly *wiring what exists*. Re-check this before implementing: the code may be in flux.

---

## 1. Mobile-Agent family (X-PLUG / Alibaba), licence MIT

| Version | Roles | Perception | Model(s) | Memory |
|---|---|---|---|---|
| v1 (2024) | single agent | screenshot + OCR + GroundingDINO icon detection + CLIP | GPT-4V | none |
| **v2** (NeurIPS'24) | Planning agent (text-only "completed contents"), Decision agent, Reflection agent | screenshot + OCR (ModelScope DBNet + ConvNeXt) + GroundingDINO "icon" boxes + qwen-vl-plus icon captions → `(x,y); text` list | GPT-4o / GPT-4-turbo for planning | "Memory unit": an `insight` (task-relevant content) updated per step |
| **E** (arXiv 2501.11733) | **Manager** (plan + subgoal, every step), **Operator** (one action or shortcut), **ActionReflector** (A/B/C outcome + progress), **Notetaker** (important notes), **ExperienceReflector ×2** (Tips, Shortcuts) and optional **ExperienceRetriever ×2** | same as v2 (`Perceptor.get_perception_infos`) | GPT-4o / Claude 3.5 Sonnet / Gemini 1.5 Pro (+ MiniMax now) | **Tips + Shortcuts persisted across tasks** (`tips.txt`, `shortcuts.json`) |
| **v3** (arXiv 2508.15144) | Manager, Executor, ActionReflector, Notetaker (optional) | raw screenshot only; the model grounds natively and outputs absolute or 0–1000 coordinates | **GUI-Owl-7B/32B** (Qwen2.5-VL base), served via vLLM | `add_info` (manual knowledge); the OSWorld variant adds a RAG "experience.json" + web knowledge to the Manager |
| v3.5 (Feb 2026) | single end-to-end agent or the same roles | screenshot | **GUI-Owl-1.5** 2B/4B/8B/32B, Instruct and Thinking (Qwen3-VL base), MIT | the model itself has built-in "long-horizon memory"; it also does tool/MCP calling |

### How a Mobile-Agent-E step works (`inference_agent_E.py`)

1. **Perceptor** (screenshot → OCR, icon boxes, captions).
2. **Manager** call. It gets a screenshot, the plan, progress, notes, a "Potentially Stuck!" block and the shortcut list, and returns the plan and current subgoal.
3. **Operator** call. It gets a screenshot plus the perception list, keyboard state, tips, shortcuts and the last 5 actions with their outcomes. It returns one JSON action or one shortcut.
4. Execute, then sleep: Tap 5 s, Enter 10 s, Open_App 10 s, plus 5 s between steps.
5. Re-perceive. The **ActionReflector** call compares the before and after screenshots and element lists and returns
   `A` (success or partial), `B` (wrong page), `C` (no change), an error description and the updated progress.
6. **Notetaker** call, only on `A`.

Guards in this loop:
- `max_consecutive_failures=3` (B/C) stops the run.
- `max_repetitive_actions=3` stops the run on an identical action, except Swipe/Back.
- `err_to_manager_thresh=2`: two B/C outcomes set `error_flag_plan`. The Manager then receives the failed attempts with feedback and is told to revise the plan.
- The Operator prompt adds: *"If multiple Tap actions failed to make changes to the screen, consider Swipe or another way."*
- The `Type` action is hidden while the keyboard is off.

When the Manager writes "Finished", two **ExperienceReflector** calls run over the full action history:
- **Shortcuts:** `{name, arguments, description, precondition, atomic_action_sequence:[{name, arguments_map}]}`. Rules: only atomic actions, few arguments, and *"all coordinate arguments must be visible on the current screen – imagine that when you start executing the shortcut you are essentially blind."* Duplicates by name are rejected. The seed shortcut is `Tap_Type_and_Enter`.
- **Tips:** concise general lessons, merged into the existing list.

The Operator then executes a shortcut **open-loop**: its sub-actions run back to back with no re-perception. A failure is reported to the Reflector as "error in step i". Before the next task, an optional retriever step uses an LLM to filter the shortcuts and tips relevant to the new instruction.

The seed tips (`INIT_TIPS`) are the pop-up recipe: *"Close any pop-up windows when opening an app… If asked to sign in, ignore it or sign in as a guest… Do not add any payment information."*

### Verification and recovery

- **v2 / E:** recovery is the before/after reflector classification described above. v2 auto-presses Back on `B`; E removed the auto-back and lets the Operator recover from the failure description.
- **v3:** reflection works the same way. An invalid action format skips the Manager and retries. It also does `time.sleep(8)` after the first step, *"maybe a pop-up when first open an app"*.

### Latency and cost (from the code)

| Version | Per step |
|---|---|
| E | 4 LLM calls with images (Manager, Operator, Reflector, Notetaker), 1 caption-VLM batch, OCR + GroundingDINO on GPU, and 8–15 s of sleeps. That is roughly 30–60 s per step with GPT-4o-class APIs. |
| v3 | 3 calls (Manager, Executor, Reflector) plus a 2 s sleep, against a self-hosted 7B/32B model. |

The paper's own claim for evolution is that Shortcuts mostly cut steps and time, while Tips mostly lift success.

### Benchmarks (as reported)

| Version | Result |
|---|---|
| v2 | ~30 % higher task completion than v1 on their real-device eval |
| E | Mobile-Eval-E (25 multi-app tasks, 5 scenarios; in repo `data/Mobile-Eval-E`): ~22 % absolute satisfaction-score gain over prior SOTA, with evolution adding further gains and fewer steps |
| v3 | AndroidWorld 73.3, OSWorld 37.7 |
| GUI-Owl-7B (standalone) | AndroidWorld ~66 |
| GUI-Owl-1.5 | claims SOTA on AndroidWorld, OSWorld-Verified, ScreenSpot-v2/Pro, MemGUI-Bench |

---

## 2. AppAgent (Tencent, CHI 2025), licence MIT, plus AppAgentX (no licence)

### Perception

- AppAgent gets the screenshot **and** the `uiautomator dump` XML.
- It collects `clickable` and `focusable` nodes, deduplicated by a centre distance of `MIN_DIST=30` px.
- It draws numeric tags on the screenshot (set-of-marks).
- It gives each element a stable id built from `parent_id + resource-id | class_w_h + short content-desc + index`. That id is the key for documentation.
- **Grounding** is by tag number. When an element is untagged, `grid()` overlays a grid, and the model picks `area` plus one of 9 sub-positions.

### Phase 1: Exploration (`learn.py` → `self_explorer.py`, or human demo → `step_recorder.py` + `document_generation.py`)

1. The agent attempts a task in the target app.
2. After each tap, long-press or swipe, a reflect call compares the before and after labeled screenshots and returns one of:
   - `BACK`: wrong page, so press Back, record the element's documentation and add it to `useless_list`
   - `INEFFECTIVE`: nothing changed, so add it to `useless_list`
   - `CONTINUE`: something changed but no progress, so document it and mark it useless
   - `SUCCESS`: document it
3. Documentation is saved to `apps/<app>/auto_docs/<element_id>.txt` as `{tap, text, v_swipe, h_swipe, long_press}` → one-sentence function descriptions ("Never include the numeric tag… focus on the general function").
4. With `DOC_REFINE=false`, an existing doc is never regenerated.

### Phase 2: Deployment (`task_executor.py`)

1. For every element on screen, the agent looks up `docs/<uid>.txt`.
2. It injects *"Documentation of UI element labeled '7': This UI element is clickable. <doc>"* and tells the model to *"always prioritize these documented elements."*
3. The output is `Observation / Thought / Action / Summary`. The running `Summary` replaces history, so context stays constant.

There is no per-step verification at deployment, and there are no plans or shortcuts.

### Results and cost (as reported)

- 50 tasks across 10 apps with GPT-4V. Success rate:
  - raw GPT-4V: ~2 %
  - AppAgent without docs: ~49 %
  - auto-exploration docs: ~73 %
  - docs from human demos: ~84 %
  - hand-written docs: ~96 %
- The README estimates about $0.03 per request (GPT-4V era), with a `REQUEST_INTERVAL` of 10 s between calls.

**Takeaway:** per-app element documentation was the biggest single lever.

### AppAgentX (Westlake, 2025): no licence, ideas only

- Every run is stored as a page → element → action chain in Neo4j, with visual embeddings in Pinecone and OmniParser for parsing.
- `chain_evolve.py` asks an LLM whether a successful chain is "templateable":
  - The check looks for clear start and end steps, business logic, reusability and parameterisable parts, and returns a confidence score.
  - A templateable chain becomes a **high-level action node** with `preconditions`, an `element_sequence` and `template_pattern.parameter_fields`.
- At deployment, `match_task_to_action` asks the LLM whether the new task matches a stored action (match threshold 0.7).
- During replay, each stored element is re-found on the live screen:
  - first by visual-embedding cosine similarity (≥ 0.6)
  - then by semantic match if the visual match fails
  - if both fail, control returns to step-by-step reasoning
- The authors report roughly halving steps and time on repeated tasks.

---

## 3. Prioritised techniques for Andy

Effort: S ≈ ≤1 day, M ≈ 2–5 days, L ≈ 1–2 weeks. "Reuse" means code or prompt text may be copied with an MIT notice. "Idea" means re-implement from scratch.

### P1. Local outcome classifier (A/B/C), with `expect` actually wired

- **Source:** Mobile-Agent-E `ActionReflector`, AppAgent `INEFFECTIVE/BACK/CONTINUE/SUCCESS`.
- **Change:**
  - `AgentTools.parse`: read `expect` into the actions.
  - `AgentRunner.act()`: after `settle()`, take a snapshot, then call `ScreenDiff.stabilize`, `ScreenDiff.unchanged` / `changeSummary` and `Verify.met(expect)`.
  - Classify without an LLM:
    - **C** = `unchanged()`
    - **B** = package or window changed *and* `expect` was given but not met, or an unexpected package came to the front
    - **A** = otherwise
  - Append `Outcome: no visible change` / `Outcome: landed on <title>, expected "<expect>" not found — consider back` to the tool result.
  - On B/C, break the burst. This replaces today's "only on exception" `burstBroken`.
  - Send `changeSummary` as the diff instead of the full screen when the window is the same. That gives smaller prompts and a faster TTFT.
- **Benefit:** wrong taps from misread ids are caught on the very next step, at zero extra LLM latency. It also matches what the tool schema already promises.
- **Effort:** S. **Licence:** idea (the code is trivially re-implemented); MIT anyway.

### P2. Stuck escalation, repeat guard and re-plan

- **Source:** Mobile-Agent-E `err_to_manager_thresh=2`, `max_repetitive_actions=3`, the "Potentially Stuck!" block and the Tap→Swipe hint.
- **Change:**
  - In `AgentRunner`, keep an `outcomes` list.
  - After 2 consecutive B/C outcomes, prepend a user message: `Potentially stuck. Last attempts: <action | why | outcome | feedback>. Revise your plan with the plan tool before acting; if taps keep failing, scroll/find or go back.`
  - Wire `DispatchGuard.check/record` before `executor.perform`. Wire `PlanState` so `plan` calls are handled in `runStep` (not passed to `perform`) and `PlanState.render()` rides on every "Screen now".
  - Stop with `Failed("repeating the same action")` after 3 identical non-scroll/back actions.
  - Implement `find` (scroll until the text is visible), or remove it from `AgentTools.specs`.
- **Benefit:** fewer loops on pop-ups and dead buttons, long tasks keep a visible plan, and futile retries end sooner.
- **Effort:** S. **Licence:** idea / MIT.

### P3. Learned Shortcuts with preconditions, replayed locally ("replay learned tasks")

- **Source:** Mobile-Agent-E `ExperienceReflectorShortCut` + Operator shortcut execution; AppAgentX high-level actions and replay-with-fallback.
- **Change:** replace `RouteMemory` (goal-gist → label list, needs 2 identical runs, never wired) with a `ShortcutStore` in `AgentSmarts.kt` or a new `data/agent/Shortcuts.kt`, persisted per package as JSON in app storage.
  - **Record.** In `AgentRunner`, log each executed step as `{action, target selector = (package, viewId, role, label, relative position), typed text, expect, outcome}`.
  - **Learn.** After a **verified** `done` (final screen satisfies the goal, user didn't cancel), run one background, text-only DeepSeek call with Mobile-Agent-E's prompt adapted. It returns at most one new shortcut:
    `{name, params:[...], description, precondition:{package, mustSee:[labels]}, steps:[{action, selector, argFrom:"param|literal", expect}]}`.
    Keep the "blind execution" rule: every step must be locatable by selector, not by coordinates. Reject duplicates and shortcuts over 12 steps.
  - **Use.** At `run()` start, pick candidates locally by current or likely package (from `open_app` intent) plus keyword overlap, with no extra LLM call. Inject them into the first user message as `Shortcuts: name(params): description | precondition`, and add a `run_shortcut(name, args)` tool.
  - **Replay.** Replay runs locally:
    - Each step is resolved via selector. Reuse `remap` / `ScreenContext.resolve`, matching viewId first, then label + role, then the nearest box.
    - Every step passes through `SafetyPolicy.classify`, so confirmations still fire.
    - After each step, run `settle` and check `Verify.met(expect)`.
    - On the first mismatch, stop and return `Shortcut stopped at step i: <reason>. Screen now: …` so the LLM continues (AppAgentX fallback).
  - **Lifecycle.** Count successes and failures per shortcut, and demote one after 2 failures. Let the user name, rename or delete shortcuts in settings. "Replay" can also be voice-triggered directly ("do my standup event again") with no LLM planning call.
- **Benefit:** this is the big latency win. A repeated calendar-event creation becomes 1 model call (choose shortcut + args) plus local replay, estimated 37 s → ~8–12 s. It also improves reliability on known flows.
- **Effort:** L (M for record + replay only, with manual "save this as a routine").
- **Licence:** Mobile-Agent-E prompt and JSON schema reusable (MIT, credit X-PLUG). AppAgentX: idea only.

### P4. Per-app Tips (self-evolving lessons) and seed pop-up tips

- **Source:** Mobile-Agent-E `ExperienceReflectorTips`, `INIT_TIPS`, retriever.
- **Change:**
  - After every run (success **or** failure), make one background call with the step log and outcomes. It returns updated tips for the involved package(s), capped at about 8 bullets per app and about 600 chars, and stored next to the shortcuts.
  - In `systemPrompt()`, append general tips. When `snap.packageName` changes, append `Tips for <app>:` to that turn's tool result. Retrieval is by package, with no LLM.
  - Seed the general tips:
    - close onboarding and promos with Skip / Not now / ×
    - never sign in or pay
    - type straight into a field, then press the IME action instead of tapping search first
    - permission dialogs: prefer "While using the app" only when the goal needs it, else "Don't allow"
  - Show the tips in settings so the user can edit them. This also guards against prompt injection from app text: never write raw screen text into tips.
- **Benefit:** fewer repeated mistakes per app, and a cheap fix for "stuck on pop-ups".
- **Effort:** S–M. **Licence:** reuse prompt (MIT).

### P5. AppAgent-style element documentation keyed by resource-id

- **Source:** AppAgent `auto_docs/<uid>.txt` + deployment injection + `useless_list`.
- **Change:**
  - In `ScreenReader` / `AgentRunner`, key every successful tap (outcome A from P1) as `package|viewId|role|label-or-contentDesc`. Store a short local doc without an LLM: `opens "<new window title>"` or `shows <top added labels>`. Optionally, have a background LLM call rewrite it as a one-sentence function.
  - Record elements with outcome C as "no effect".
  - When rendering an element line, append `— opens "New event"` or `— no effect last time` when a doc exists.
- **Benefit:**
  - Disambiguates icon-only and unlabeled buttons (a `#fab` with no label becomes "creates new event").
  - Reduces wrong taps on look-alike ids.
  - Gives passive "exploration" with no separate learning phase. AppAgent's data shows docs were worth +25–45 pts SR.
- **Effort:** M. **Licence:** idea / MIT.

### P6. Text-only "visual" perception via on-device OCR

- **Source:** Mobile-Agent v2/E Perceptor, which turns a screenshot into `(x,y); text`.
- **Change:**
  - When `snap.actionableCount < 5`, or for a WebView / canvas package, or on `look` with a non-vision model, take `executor.screenshot()`.
  - Run ML Kit Text Recognition v2 on-device (bundled model, ~100–300 ms).
  - Merge the text blocks into the element list as `[1xxx] text "Buy now" @x,y (ocr)`. Tapping one uses a coordinate gesture on its box.
  - Today `look` simply returns "Screenshots aren't available with this model". OCR gives DeepSeek something to act on.
  - Icon captioning (GroundingDINO + Qwen-VL in the papers) is too heavy on-device. Skip it, or use P5 docs instead.
- **Benefit:** image-heavy apps, Flutter/Unity/canvas UIs and websites in WebViews become operable without switching to a vision model.
- **Effort:** M. **Licence:** idea. ML Kit is free under Google APIs ToS (not OSS), so check that it is acceptable.

### P7. Persistent important notes across trimmed screens

- **Source:** Mobile-Agent-E `Notetaker`, v2 memory unit.
- **Change:**
  - `shrinkOldScreens` deletes earlier screens, so facts read 5 steps ago (a price, a code, a name) are lost.
  - Add an optional `note` argument on any tool, or a `note(text)` tool. Keep a `notes` string in `AgentRunner` that rides with every "Screen now". Do not make an extra LLM call; fold it into the actor, unlike the paper.
- **Benefit:** fixes multi-app "find X then do Y with it" tasks.
- **Effort:** S. **Licence:** idea.

### P8. Plan only when the goal needs it

- **Source:** Mobile-Agent-E (Manager every step, the costly part) vs v3 (skip the Manager after an invalid action).
- **Change:**
  - Do not add a separate planner call. Instead, require a `plan` tool call in the first turn only when a cheap heuristic fires: more than one verb or app in the goal, or more than 25 words. Do the same when P2 escalation fires.
  - Have `done` check plan completion. If plan steps remain unchecked, reply `Plan step k not done — confirm on screen first` once.
- **Benefit:** long-task coherence without the 1-call-per-step tax.
- **Effort:** S. **Licence:** idea.

### P9. Regression suite from published task sets

- **Source:** Mobile-Eval-E (`data/Mobile-Eval-E/*.json`, MIT repo; the HF dataset card should be checked) and AppAgent `assets/testset.md`.
- **Change:** pick about 15 tasks that fit Andy's installed apps and add them as a manual and ARTEMIS-driven eval list under `docs/` or the test assets. Track success, steps, seconds and model calls before and after P1–P5.
- **Benefit:** shows whether each change actually helps.
- **Effort:** S. **Licence:** reuse with credit.

### P10 (later). Optional grounding model for `look`

- **Source:** GUI-Owl-1.5-2B/4B (MIT weights, Qwen3-VL base).
- **Change:** when a11y and OCR both fail, send the screenshot plus "where is <target>" to a hosted GUI-Owl or another small VLM endpoint, which returns a 0–1000 coordinate. That becomes a coordinate tap with the pointer overlay. Keep DeepSeek as the brain.
- **Benefit:** handles icon-only canvas UIs.
- **Effort:** L (hosting, latency, privacy review). **Licence:** MIT weights; check the Qwen base licence terms for the specific size.

### Explicitly not recommended

- Per-step LLM reflector or notetaker calls. That adds 2–3 extra round trips per step; P1 and P7 get most of the value locally.
- Fixed sleeps. Andy's event-debounced `settle()` is better.
- ADB Keyboard. Andy's `ACTION_SET_TEXT` is better.
- AppAgent's numbered screenshot marks (they need vision).
- Neo4j / Pinecone (AppAgentX). Plain JSON per package is enough on-device.

## Credits

If code or prompts are copied, add to `NOTICE` / about screen:

- *Mobile-Agent / Mobile-Agent-E, © 2022 mPLUG (X-PLUG), MIT*
- *AppAgent, © TencentQQGYLab, MIT*
