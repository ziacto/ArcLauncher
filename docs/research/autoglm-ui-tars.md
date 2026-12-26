# AutoGLM and UI-TARS: what Andy should take from them

Research date: 2026-12-24. I read the source code shallow-cloned from `zai-org/Open-AutoGLM`, `bytedance/UI-TARS` and `bytedance/UI-TARS-desktop` (the `packages/ui-tars/*` and `multimodal/gui-agent/*` folders). I took model licences from the Hugging Face API. Benchmark numbers come from each repo's README. Where a number is my own recollection of a paper, I say so.

---

## 1. Licences

| Item | Licence | What Andy can do with it |
|---|---|---|
| Open-AutoGLM code (`phone_agent/*`, prompts) | **Apache-2.0** | Reuse code and prompt text with credit and the NOTICE |
| AutoGLM-Phone-9B / -9B-Multilingual weights | **MIT** (HF tag; base GLM-4.1V-9B-Base) | Can be called or hosted freely |
| UI-TARS code (`codes/ui_tars/*`, prompts) | **Apache-2.0** | Reuse with credit |
| UI-TARS-desktop (SDK, ADB operator) | **Apache-2.0** | Reuse with credit |
| UI-TARS-1.5-7B, UI-TARS-2B/7B/72B weights | **Apache-2.0** | Can be called or hosted freely |

Everything below can be ported, not just used as ideas. Add a line to `NOTICE`/credits when prompt text or code is copied.

---

## 2. Open-AutoGLM (Zhipu / zai-org)

**Architecture.** The agent runs on a host PC and drives the phone over ADB (with HDC for HarmonyOS and XCTest for iOS). The loop in `phone_agent/agent.py` is deliberately minimal: screenshot, then one VLM call, then one action, then repeat (`max_steps=100`).

- **Perception.** Screenshot only, plus a JSON "screen info" line `{"current_app": "..."}`. It does not read the accessibility tree.
- **Grounding.** Coordinates are normalised to **0–999** (`element=[x,y]`) and converted with `x/1000*width`. Element ids are not used.
- **Action space.** The action space is `do(action=...)` pseudo-code: `Launch(app)`, `Tap`, `Tap(..., message="...")` for sensitive taps, `Type` (auto-clears the field), `Type_Name`, `Swipe`, `Long Press`, `Double Tap`, `Back`, `Home`, `Wait(duration)`, `Take_over(message)`, `Interact` (ask the user to choose between several matches), `Note` and `Call_API` (record page content and summarise it later; these are stubs in the open-source build), and `finish(message)`.
- **Output format.** The model writes `<think>…</think><answer>one line of code</answer>`. Parsing uses `ast.literal_eval`, not `eval`.
- **Memory.** The full dialogue is kept, but **every past screenshot is removed** after use (`remove_images_from_message`). The model sees only the current image plus all of its earlier think/answer text. This is the main way it keeps context small.
- **Planning, reflection and verification.** No separate planner or checker exists. Everything sits in training (RL, see MobileRL) and in a **list of 18 operating rules in the Chinese system prompt** (`config/prompts_zh.py`). These rules are the most useful part for Andy (§2.1).
- **Pop-ups and errors.** The 18 rules handle these (Back first, then the top-left back arrow or the top-right X). No code-level handler exists.
- **Permissions, login, captcha and payment.**
  - `Take_over(message)` is a hand-off: the run blocks until the human finishes and presses Enter, then the loop continues with a fresh screenshot.
  - Sensitive taps carry `message=`, which triggers `confirmation_callback`. A "no" ends the task.
  - A failed `screencap` (a FLAG_SECURE payment or password screen) returns a **black image flagged `is_sensitive`**. The model is trained to answer that with `Take_over`.
- **Latency.**
  - `Launch` by app name goes straight to the package (`config/apps.py`), and rule 1 is "if not in the target app, Launch first".
  - Requests stream, with the time to the `finish(`/`do(` marker measured.
  - Settings are `temperature=0`, `frequency_penalty=0.2` (to stop repeated actions) and `max_tokens=3000`.
  - There is no batching of actions. Fixed 1 s sleeps after every action (`config/timing.py`) make it slow. Andy's event-based `settle()` is already better.
- **Models.** AutoGLM-Phone-9B (Chinese apps) and -9B-Multilingual. Both are GLM-4.1V-9B with RL. Hosted OpenAI-compatible endpoints exist at z.ai (`autoglm-phone-multilingual`), Novita and Parasail. vLLM needs about 24 GB of GPU memory. The prompt is tied to the model: a generic text LLM cannot use it as is, because it needs vision plus coordinate training.
- **Benchmarks.**
  - AutoGLM paper (arXiv 2411.00820): **AndroidLab 36.2%** success rate and about **89.7%** on common Chinese-app tasks. These are recalled from the paper.
  - MobileRL (arXiv 2509.18119), the RL recipe behind the 9B phone model: **AndroidWorld about 75.8%** and **AndroidLab about 46.8%**. These are also recalled from the paper.

Prompt structure (English version, abbreviated):

```
The current date: 2026-12-24, Thursday
# Setup  You are a professional Android operation agent ... Given a screenshot ... analyze, then plan ...
Your output should STRICTLY follow:  <think>[thought]</think>  <answer>[one line of code]</answer>
- Tap: do(action="Tap", element=[x,y])   (0..999 grid)   ... Launch / Back / Finish ...
REMEMBER: think first; only ONE LINE of action per response.
```

### 2.1 The 18 rules (from `prompts_zh.py`, paraphrased in English). Copy most of them.

1. Before anything else, check that the current app is the target app; if not, `Launch`.
2. On an irrelevant page, press Back. If Back does nothing, tap the top-left back arrow or the top-right **X**. This is the pop-up rule.
3. If the page is not loaded, Wait at most **3 times in a row**, then press Back and re-enter.
4. On a network error page, tap Reload.
5. If a target contact, item or shop is not visible, swipe to look for it.
6. If a price or time filter has no exact match, relax it.
7. to 10. App-specific rules for shopping carts and food delivery (for example, "clear an existing cart before ordering").
11. Search persistently. If "XX group" finds nothing, drop the word "group" and search again. Use filters, or a semantic search such as "salty coffee" leading to "sea-salt coffee".
12. In date pickers, if swiping moves away from the target date, **reverse direction**.
13. Go through multiple tabs one by one and **never search the same tab twice** (avoids loops).
14. **Before each action, check that the previous one took effect.** If not, wait, then tap at an adjusted position. If it still fails, skip the step and say so in `finish`.
15. If a swipe has no effect, start it elsewhere or make it longer. You may be at the end of the list, so reverse.
16. In games, enable auto-battle.
17. If search results are wrong, go up one level and search again. After 3 tries, `finish` with the reason.
18. **Before `finish`, check that the task is complete and exact (nothing wrong, missing or extra).** If it is not, go back and fix it.

---

## 3. UI-TARS (ByteDance Seed)

**Architecture.** UI-TARS is a native end-to-end GUI model: a VLM based on Qwen2-VL / Qwen2.5-VL. The agent code is thin. In `UI-TARS-desktop/packages/ui-tars/sdk/src/GUIAgent.ts`, the loop is: screenshot (retried; abort after 10 failures), then the model, then the parsed actions, then `operator.execute`. It can be paused, resumed or stopped, and it has `loopIntervalInMs`.

- **Perception.** Screenshot only. The README says it scores higher on ScreenSpot-Pro than any agent that uses the accessibility tree.
- **Grounding.** Coordinates.
  - v1 used `<|box_start|>(x,y)<|box_end|>`, then `start_box='[x1,y1,x2,y2]'`.
  - v1.5 and v2 use `<point>x y</point>`, in **absolute pixels of the image after `smart_resize`** (factor 28, max 16384×28×28 pixels). Those pixels must be scaled back to the device (`README_coordinates.md`). The desktop SDK instead uses factors of `[1000,1000]` (normalised).
- **Mobile action space (`codes/ui_tars/prompt.py`, `MOBILE_USE_DOUBAO`).** `click(point)`, `long_press(point)`, `type(content)` (a trailing `\n` submits), `scroll(point, direction)`, `open_app(app_name)`, `drag(start_point, end_point)`, `press_home()`, `press_back()` and `finished(content)`. Earlier and desktop prompts add `wait()` ("sleep 5 s and take a screenshot to check for changes") and **`call_user()`** ("when the task is unsolvable, or when you need the user's help"). The newest prompt says "user will answer your question in `user_resp`".
- **Prompt structure:**

```
You are a GUI agent. You are given a task and your action history, with screenshots. You need to perform the next action...
## Output Format
Thought: ...
Action: ...
## Action Space
click(point='<point>x1 y1</point>') ... finished(content='xxx')
## Note
- Write a small plan and finally summarize your next action (with its target element) in one sentence in `Thought` part.
## User Instruction
{instruction}
```

  The newer agent-sdk prompt (`multimodal/gui-agent/agent-sdk/src/prompts.ts`) adds:
  - "**You can provide multiple actions in one step, separated by \n\n**". This is the same burst idea Andy already has.
  - "record new rules or features you stumble upon in your Thought and utilize them later". This is in-context memory.
  - Few-shot "Thought Examples".
- **Memory.** The model gets the **last 5 screenshots** (`MAX_IMAGE_LENGTH = 5`, a sliding window) plus a text history of earlier Thought/Action pairs (trimmed with `getSummary`). The older remote API also chains `previous_response_id`.
- **Planning and reflection.** These are trained in through the "system-2" Thought (task decomposition, reflection, recovering from mistakes) and through DPO/RL on error-correction traces. No external planner or checker exists.
- **Pop-ups and permissions.** No special code. The model learns to handle them.
- **Human take-over.** `call_user` sets the status to `CALL_USER` and ends the loop. The desktop app shows the request, and the user can resume.
- **Captcha.** The README warns that 1.5 *can* solve captchas, as a misuse risk. Andy should not do this: hand over to the user instead.
- **ADB operator (`multimodal/gui-agent/operator-adb/src/AdbOperator.ts`).**
  - Screenshots fall back from appium-adb to `screencap` to `yadb`.
  - `long_press` is a swipe from a point to the same point lasting 1500 ms.
  - Chinese text input goes through the yadb keyboard.
  - `open_app` is **not supported** on ADB.
- **Latency.** Settings are `temperature=0` and `top_p=0.7`. The SDK has only a 500 ms loop interval and retries. Latency is dominated by the VLM call, so they rely on more than one action per step.
- **Models and size.** Models come in 2B, 7B and 72B (v1), then UI-TARS-1.5-7B (open), with 1.5 full and UI-TARS-2 kept closed. **Small models do work for grounding.**
  - On AndroidControl, the 2B scores about the same as the 72B for low-level actions (89.3 vs 91.3 success rate).
  - On AndroidControl-High (high-level planning), the 2B is clearly weaker: 68.9 vs 74.7 success rate.
- **Benchmarks (repo READMEs).**
  - **AndroidWorld:**
    - UI-TARS-72B-SFT: 46.6
    - UI-TARS-7B-SFT: 33.0
    - **UI-TARS-1.5: 64.2** (previous state of the art 59.5)
    - UI-TARS-2: about 73.3 (from the arXiv 2509.02544 paper, recalled)
  - **Grounding:** ScreenSpot-V2 94.2 and ScreenSpot-Pro 61.6 for 1.5, against 49.6 for the open 1.5-7B.
  - **Comparison points:** GPT-4o with Set-of-Mark scores 34.5 on AndroidWorld, and Claude Computer-Use scores 27.9. Text-only accessibility-tree agents such as AndroidWorld's T3A sit around 30%, recalled from the AndroidWorld paper. That is the ceiling Andy's current design faces without better grounding or prompts.

---

## 4. What this means for Andy

Andy already has several things neither project has:
- semantic element-id grounding from the accessibility tree (no pixel errors);
- streaming tool calls executed as they arrive;
- bursts of up to 5 actions, re-mapped locally;
- an event-based `settle()`;
- `open_app`;
- `SafetyPolicy` keyword confirmations and a blocklist;
- a pointer preview.

Its gaps are in **prompt know-how, verification, take-over and vision fallback**. Both projects get these from trained models, so Andy has to supply them through the prompt and through code.

**Dead tools found while reading Andy's code.** These matter more than anything from the research.
- `find`, `plan` and `draw` are advertised in `AgentTools.specs`, but `AndroidExecutor.perform()` falls through to `else -> "Nothing to do."` for them. The model is told that a find succeeded when nothing scrolled.
- `plan` is also routed through `SafetyPolicy.classify`, which can ask for confirmation when "always confirm" is on.
- The `expect` argument ("The agent verifies it.") is never parsed.
- `ScreenDiff` and `DispatchGuard` in `AgentSmarts.kt` are not used anywhere in `AgentRunner`.

---

## 5. Prioritised techniques for Andy

Effort: S < 1 day, M = 1–3 days, L = a week or more.

### P0. Make the advertised tools real: `find`, `plan`, `expect`, `ScreenDiff`, `DispatchGuard` (Andy-specific, S)

- **Where:**
  - In `AgentRunner.runStep`, handle `AgentAction.Plan` (store it in a `planState`, return "Plan saved", skip `act()`) and `AgentAction.Find` (loop scroll, `settle()` and snapshot up to 6 times, stopping when any node label contains the text).
  - Parse `expect` in `AgentTools.parse` and check it after `settle()` (see P2).
  - Wire `ScreenDiff.stabilize/changeSummary` and `DispatchGuard` into the loop.
- **Benefit:** stops the model from acting on false "success" results, and gives the loop memory and loop detection for free.
- **Licence:** Andy's own code.

### P1. Port AutoGLM's operating rules into the system prompt (S)

- **Where:** `AgentRunner.systemPrompt()`. Add a compact "Recovery rules" block using AutoGLM rules 2, 3, 11, 12, 13, 14, 15, 17 and 18 (§2.1), reworded for ids:
  - "If a pop-up, ad or irrelevant page appears: dismiss it (tap its X / Close / Not now / Skip, or `press back`). If back does nothing, tap the top-left back arrow."
  - "At most 2 `wait`s in a row, then press back and re-enter."
  - "If an action had no visible effect, don't repeat it identically: try the parent element, a different id, or `scroll`."
  - "Search fallback: drop words / try a synonym; after 3 failed searches, call done with the reason."
  - "Date/time pickers: if values move away from the target, scroll the other way."
  - "Before `done`, re-read the screen and check nothing is wrong/missing/extra."
  - Also add **today's date and weekday** at the top, as AutoGLM does. This is needed for calendar goals.
- **Benefit:** directly targets "stuck on pop-ups" and the loops. These rules carry the most weight in the prompt of a model that reaches 75% on AndroidWorld.
- **Licence:** Apache-2.0. Credit Open-AutoGLM in a comment.

### P2. Check the effect of each action locally, and gate `done` (M)

- **Where:**
  - `AgentRunner`: after each action and `settle()`, compare snapshots with `ScreenDiff.unchanged()`. If nothing changed, append to the tool result: "No visible change: the tap may not have registered." This is AutoGLM rule 14, done in code instead of costing a model call.
  - Implement `expect`: if the expected text is missing from the new snapshot, mark the result `isError=false` but add "Expected 'X' not on screen".
  - **Done gate:** when `done` arrives and the run had more than 3 screen actions, or the goal contains create, send, set or add, return "Check the screen proves the goal, then call done again" **once**, with the current screen attached. This is AutoGLM rule 18, enforced in code.
- **Benefit:** fewer wrong taps going unnoticed and fewer false "Done" results. It costs only about one extra model call on long tasks.
- **Licence:** idea only. Code is Andy's own.

### P3. Handle pop-ups and permission dialogs in code before calling the model (M)

- **Where:** a new `PopupGuard` in `data/agent/`, called at the top of each step in `AgentRunner.run()` before `client.chatStreaming`.
- **Logic:**
  - If the foreground package is `com.google.android.permissioncontroller` or `com.android.permissioncontroller`, or the window shows the "Allow … to …?" pattern:
    - If the goal needs the permission (camera, contacts, calendar, location, notifications), tap "While using the app" or "Only this time", with one compact confirm ("Let Calendar access contacts?").
    - Otherwise tap "Don't allow".
  - For known soft pop-ups (rate this app, What's new, cookie banners, "Not now" / "Skip" / "Maybe later" / "No thanks" / "Close" / "Got it" buttons on a small dialog-shaped window), tap the dismiss button with no model call.
  - Also take "allow" and "grant" out of `SafetyPolicy.risky` for the permission-controller package, and route them through this guard instead. Today every permission dialog triggers a generic confirmation that reads like a warning.
- **Benefit:** removes a whole model round trip (3–6 s) per pop-up and the most common way it gets stuck.
- **Licence:** idea only. Neither project has this in code; both leave it to the model.

### P4. A first-class `take_over` hand-off and secure-screen detection (M)

- **Where:**
  - A new tool `take_over(reason)` in `AgentTools`, distinct from `ask_user`.
  - In `AgentUi`, add `suspend fun takeOver(reason): Boolean`. It hides the pointer, shows "Your turn: log in / solve the code, then tap Continue", and waits until the user taps Continue or until a watched condition becomes true (package or window changed and no password field left).
  - In `AgentRunner.act()`, a password target currently returns `Verdict.Block` and the step fails. Change this to an automatic `take_over("Enter your password")`.
  - `AndroidExecutor.screenshot()`: treat `onFailure(ERROR_TAKE_SCREENSHOT_SECURE_WINDOW)` as "sensitive screen" and suggest `take_over`. This mirrors AutoGLM's black `is_sensitive` frame.
  - System-prompt line: "Logins, OTP codes, captchas and payment PINs: call take_over; never try them yourself."
- **Benefit:** login walls, OTPs and captchas stop being dead ends. Andy currently fails or loops at these points. This is AutoGLM `Take_over` and UI-TARS `call_user`.
- **Licence:** idea from Apache-2.0 code.

### P5. Tags from the model for sensitive actions (S)

- **Where:** add an optional `sensitive: string` argument to `tap`, `type` and `long_press` in `AgentTools`. In `SafetyPolicy.classify`, return `Confirm(sensitive)` when the argument is present, in addition to the English keyword map. The prompt says: "Set `sensitive` when the step pays, sends, deletes, shares or changes privacy."
- **Benefit:** the keyword map in `SafetyPolicy` only knows English words. The model's own flag covers **Arabic, Urdu and other labels**, plus icon-only buttons with empty labels. This is AutoGLM's `Tap(..., message=...)`.
- **Licence:** idea from Apache-2.0 code.

### P6. Running notes and an action log carried in context (S)

- **Where:**
  - `AgentRunner`: keep `plan` (from P0) and a `notes` list from a new `note(text)` tool, the same idea as AutoGLM's `Note`. Put both on the "Screen now:" header each turn, as `Plan: 2/5 Fill title · Notes: price A=…`.
  - In `shrinkOldScreens`, replace "(earlier screen omitted)" with the `ScreenDiff.changeSummary` one-liner, or the window title, for that step.
  - Prompt line from UI-TARS: "If you learn how this app works (where Save is, what a button does), note it."
- **Benefit:** long or multi-app tasks (compare prices, copy a code from SMS to an app) keep their facts after old screens are dropped. This matches how AutoGLM drops images but keeps all of its reasoning text.
- **Licence:** idea only, or Apache-2.0.

### P7. Speed: per-app playbooks and replayed routes (M to L)

- **Where:**
  - A new `AppPlaybooks.kt` holding a map from package to 2–5 hint lines, injected into the screen header when that package is in front. This is like AutoGLM's app-specific rules 7–10. Examples: Google Calendar ("+ FAB → Event; title field; Save top-right"), WhatsApp, Gmail, Settings.
  - Then make it learn: after a successful run, store `(package, normalised goal verb, [action signatures by role, label and viewId])` in Room. On a similar goal, offer the route as "Known route: …". The model can then burst the whole route in one or two turns, with each step re-resolved locally by label as `remap()` already does.
  - Also route calendar, alarm and reminder goals to the `DirectActions` content-provider and intent path before falling back to the UI agent. That bypasses the 37 s UI path entirely.
- **Benefit:** the 37 s calendar run is about 6–8 model turns. A playbook or route makes it 2–3 bursts, about 10–15 s, and the intent path takes about 1 s.
- **Licence:** idea only.

### P8. Decoding settings that stop loops (S)

- **Where:** `LlmClient` request for agent calls: `temperature=0`. If the OpenCode/DeepSeek endpoint accepts it, add `frequency_penalty` of about 0.2 (AutoGLM uses 0.2; the UI-TARS v1 example uses 1). Cap `max_tokens` (about 800) for agent turns.
- **Benefit:** fewer repeated identical actions, and shorter, faster turns.
- **Licence:** these are settings only.

### P9. Vision fallback through a coordinate-grounding model (L, optional)

- **Where:**
  - In `AgentRunner.maybeLook` / the `look` path: when `supportsVision` is false (the DeepSeek flash model), add a `point_at(description)` tool. It sends the screenshot plus the description to a **grounder** and gets back a point, which `AndroidExecutor` taps through `gesture(tapPath(...))`.
  - Grounder options:
    - **AutoGLM-Phone-9B-Multilingual** (MIT). It is hosted by z.ai, Novita and Parasail behind an OpenAI-compatible API, and its output is `do(action="Tap", element=[x,y])` on a 0–999 grid.
    - **UI-TARS-1.5-7B** (Apache-2.0). Use the `GROUNDING_DOUBAO` prompt. It outputs `<point>x y</point>` in smart-resized pixels, so port `smart_resize` from `codes/ui_tars/action_parser.py` to scale back.
  - A cheaper middle step for vision-capable models: draw each element's `[id]` on the screenshot (Set-of-Mark) so the model can still answer with ids. GPT-4o with SoM scores 34.5 on AndroidWorld.
- **Benefit:** image-heavy apps, canvases, web views and icon grids with empty labels become usable. The cost is about 1–2 s and one extra paid call, made only when the tree is thin (`actionableCount < 5`) or the model asks for it.
- **Licence:** Apache-2.0 / MIT for both code and weights.

### P10. Fix ScreenReader labels: inherit descendant text for unlabeled clickables (S, Andy-specific)

- **Where:** `ScreenReader.walk()`. When a node is actionable and `labelOf(n)` is blank, build its label from the text and content descriptions of its first few non-actionable descendants, and don't repeat those strings in "Visible text".
- **Benefit:** many list rows and cards are clickable containers whose text sits in child TextViews. Today they show as `item ""` and the model guesses the wrong id. This is a likely root cause of "wrong taps when ids are misread". Both projects avoid it only because they use pixels.
- **Licence:** Andy's own.

---

## 6. Suggested order

1. **Week 1:** P0, P1, P8 and P10. All small, all in prompt or runner code; they cut most of the stuck runs and wrong taps.
2. **Week 2:** P2, P3 and P4 (verification, the pop-up guard and take-over). These address reliability and the "stuck" complaints.
3. **Then:** P5 and P6, followed by P7 (speed) and P9 (vision), which are larger bets.

## 7. Sources (in the scratchpad clone)

- `Open-AutoGLM/phone_agent/agent.py`
- `Open-AutoGLM/phone_agent/actions/handler.py`
- `Open-AutoGLM/phone_agent/config/prompts_zh.py`
- `Open-AutoGLM/phone_agent/config/prompts_en.py`
- `Open-AutoGLM/phone_agent/model/client.py`
- `Open-AutoGLM/phone_agent/adb/screenshot.py`
- `Open-AutoGLM/phone_agent/config/timing.py`
- `UI-TARS/codes/ui_tars/prompt.py`
- `UI-TARS/codes/ui_tars/action_parser.py`
- `UI-TARS/README.md`
- `UI-TARS/README_v1.md`
- `UI-TARS/README_coordinates.md`
- `UI-TARS-desktop/packages/ui-tars/sdk/src/GUIAgent.ts`
- `UI-TARS-desktop/packages/ui-tars/sdk/src/constants.ts`
- `UI-TARS-desktop/packages/ui-tars/shared/src/constants/vlm.ts`
- `UI-TARS-desktop/multimodal/gui-agent/agent-sdk/src/prompts.ts`
- `UI-TARS-desktop/multimodal/gui-agent/operator-adb/src/AdbOperator.ts`
