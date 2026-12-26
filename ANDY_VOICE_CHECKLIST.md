# Andy voice-only checklist

What Andy can do with **voice alone** (no touching the phone), and a place to mark what works on a real device.

**How to use:** say each command on the test phone, watch for the pointer and status pill, then fill in **Result** (✅ works · ⚠️ partly · ❌ broken) and **Notes** (what went wrong, how long it took).

- **Device:** TECNO KM9, Android, ArcLauncher release build
- **AI:** OpenCode Go · `deepseek-v4.1-flash`
- **Tester / date:** ______________________

## Before testing (one-time setup, needs hands once)

| # | Step | Where | Result |
|---|---|---|---|
| 0.1 | ArcLauncher accessibility service on | Android Settings → Accessibility → ARC (double-tap lock & Andy Agent) | ✅ on |
| 0.2 | Andy Agent on | ARC Settings → AI & ANDY → AGENT | ✅ on |
| 0.3 | AI provider and key set | AI & ANDY → PROVIDER: OpenCode Go, model `deepseek-v4.1-flash` | ✅ set |
| 0.4 | Wake-word model downloaded (41 MB) | AI & ANDY → VOICE · HANDS-FREE → DOWNLOAD MODEL | ☐ |
| 0.5 | Hands-free mode = **WAKE WORD ALWAYS** | AI & ANDY → VOICE · HANDS-FREE | ☐ |
| 0.6 | "Andy is listening" notification visible | Notification shade | ☐ |
| 0.7 | Screen lock is face unlock or none (a PIN can't be entered by voice) | Android Settings → Security | ☐ |

Every command below starts with **"Hey Andy, …"**. After Andy answers, it keeps listening for about 6 seconds, so a follow-up doesn't need "Hey Andy" again.

## 1. Instant phone control (no AI, under a second, pointer shown)

| # | Say | Expected | Result | Notes |
|---|---|---|---|---|
| 1.1 | "Open Drive" | Pill shows "Open Drive", pointer pulses, Drive opens, pill shows "✓ Opened Drive" | | |
| 1.2 | "Open WhatsApp" | WhatsApp opens with the pointer | | |
| 1.3 | "Scroll down" | Current app scrolls down | | |
| 1.4 | "Again" / "A little more" | Repeats the last scroll | | |
| 1.5 | "Scroll up" | Scrolls up | | |
| 1.6 | "Go back" | Back button pressed | | |
| 1.7 | "Go home" | Home screen | | |
| 1.8 | "Recent apps" | App switcher opens | | |
| 1.9 | "Show notifications" | Notification shade opens | | |

## 2. Tasks inside apps (DeepSeek plans, Andy Agent taps with the pointer)

| # | Say | Expected | Result | Notes |
|---|---|---|---|---|
| 2.1 | "Add a meeting with Zia tomorrow at 3 pm to my calendar" | Calendar opens, pointer fills title, date, time, taps Save; pill shows "✓ Created and saved" | ✅ 24 Dec, ~70 s | Asked an unneeded "Confirm date (OK)?" — fixed since |
| 2.2 | "Remind me to call Mom on Friday at 6 pm" | Reminder or event created and saved | | |
| 2.3 | "Message Sara on WhatsApp that I'm running late" | Chat opened, text typed, **asks "Send?"** → say "yes" | | |
| 2.4 | "Email Zia saying I'll send the report tonight" | Gmail compose filled, **asks before Send** | | |
| 2.5 | "Add a contact Ali, number 050 123 4567" | Contact created and saved | | |
| 2.6 | "Call Zia" | Dialler opens, **asks before calling** | | |
| 2.7 | "Navigate to Dubai Mall" | Maps opens with directions started | | |
| 2.8 | "Search Amazon for wireless headphones" | Amazon opens, search typed and run | | |
| 2.9 | "Turn on dark mode in YouTube" | YouTube settings changed | | |
| 2.10 | "Open Wi-Fi settings" | Wi-Fi settings page opens | | |

## 3. Things Andy does directly (AI, no app UI)

| # | Say | Expected | Result | Notes |
|---|---|---|---|---|
| 3.1 | "Set an alarm for 7 am" | Alarm created in Clock | | |
| 3.2 | "Start a 10-minute timer" | Timer running | | |
| 3.3 | "Play some jazz" | Music app starts playing | | |
| 3.4 | "Search the web for the weather in Dubai" | Browser search opens | | |
| 3.5 | "Open the camera" | Camera opens | | |
| 3.6 | "What's next on my calendar?" | Andy reads the next events aloud | | |
| 3.7 | "Summarise my notifications" | Andy reads a short summary | | |
| 3.8 | "Remember that my sister's name is Aisha" | Andy confirms it saved the fact | | |
| 3.9 | "What's the capital of Japan?" | Spoken answer in the Kokoro voice | | |

## 4. Controlling ARC itself

| # | Say | Expected | Result | Notes |
|---|---|---|---|---|
| 4.1 | "Switch to the Matrix theme" | Theme changes | | |
| 4.2 | "Change the layout to Orbit" | Home layout changes | | |
| 4.3 | "Pin WhatsApp" | WhatsApp pinned to home | | |
| 4.4 | "Hide Calculator" | Calculator hidden from the app list | | |
| 4.5 | "Start a 25-minute focus timer" | Focus timer running | | |
| 4.6 | "Open the widgets panel" | Widgets panel opens | | |

## 5. Controlling Andy by voice

| # | Say | Expected | Result | Notes |
|---|---|---|---|---|
| 5.1 | "Stop" (during a task, even mid-sentence) | Task stops at once, pointer disappears | | |
| 5.2 | "Yes" to a "Send?" question | Andy sends | | |
| 5.3 | "No" to a "Send?" question | Andy doesn't send and finishes | | |
| 5.4 | Follow-up within ~6 s, no wake word | Andy hears it | | |
| 5.5 | "Hey Andy" while Andy is talking | Andy stops talking and listens | | |

## Not possible by voice (yet)

| What | Why |
|---|---|
| Unlocking a PIN or pattern lock | Android doesn't let apps enter it. Use face unlock or no lock. |
| Banking, payment, wallet, password apps | Blocked for Andy on purpose (never-touch list). |
| Typing passwords or one-time codes | Andy never enters secrets. |
| Answering incoming calls | Not built yet (needs the phone-call permission). |
| "Read the screen to me" | Not built yet. |
| Face or head gestures instead of voice | Not built yet (planned: front camera + MediaPipe). |

## Known issues to watch for

- A multi-step task takes about 1–3 s per step, because each step waits for DeepSeek. The calendar task took about 70 s.
- Other apps' pop-ups (account pickers, "Sync error") can interrupt the agent.
- The very first spoken reply after a restart uses the phone's normal voice while Kokoro loads. Replies after that use Kokoro.
