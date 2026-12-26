# AI Andy launcher: feature overview

AI Andy is an Android home-screen launcher with a built-in voice assistant (also called **Andy**) that can see the screen and operate the phone. It's designed to be usable completely hands-free, for example by people who can't use their hands.

- **Package:** `dev.arc.launcher` (debug builds: `dev.arc.launcher.debug`)
- **Min / target SDK:** 26 / 36
- **Test device:** TECNO KM9 (MediaTek MT6835)

**Status legend:**
- ✅ built and checked on the test phone
- 🧪 built and unit-tested, not yet checked on the phone
- 🚧 in progress
- 📋 planned

---

## 0. Added on 24 Dec (afternoon): latest round

| Feature | Status | Notes |
|---|---|---|
| App renamed **AI Andy**; new futuristic, cute robot-face icon (adaptive + themed/monochrome) | 🧪 | `res/drawable/ic_launcher_*`, `mipmap-anydpi/ic_launcher.xml` |
| **Learn & Help hub** ("i" wedge on the dial, "i"/INFO on every layout): Today (prefetched), Search, Facts, **News** (your country), **Nearby** (help + everyday places, conditions, "Around you"), **For you** interests (e.g. rockets with launch countdowns), **Markets** card, **Offline** library with Kiwix "Browse all" (339 languages, opt-in, Wi-Fi only) | ✅ Today checked / 🧪 rest | `data/learn`, `data/nearby`, `data/markets`, `ui/learn` |
| **AI summaries** on articles and headlines (3–4 sentences, labelled, cached) | ✅ / 🧪 | |
| **Markets:** gold/silver per gram in AED (24/22/21/18K), FX, optional oil/crypto, "indicative" | 🧪 | gold-api.com, open.er-api.com, CoinGecko |
| **Emergency mode:** call 999/998/997 (country-aware, 112 fallback), contacts, location SMS draft, SOS light, alarm, offline first-aid guide in English + Arabic, nearby help | 🧪 | `data/emergency`, `ui/emergency` |
| **Camera explain:** "what am I looking at?" with on-device OCR (ML Kit), `qwen3.8-flash` vision, Wikipedia | 🧪 | `data/vision`, `ui/camera` |
| **Speech controls:** Pause / Resume / Stop / Replay in Andy's panel and **floating over any app**, styled per theme; voice "pause / resume / say that again"; explainer obeys them | ✅ floating checked / 🧪 rest | `ui/muse/SpeechControls.kt` |
| **"Air mouse"** voice phrases | 🧪 | |
| Faster Read aloud (sentence by sentence) | 🧪 | |
| Theme sheet and country picker close after a pick | 🧪 | |
| **Agent reliability:** reads all windows (dialogs/pop-ups), step outcome checks, stuck escalation, recovery rules, safe pop-up dismisser, `find`/`plan`/`draw` fixed, **take-over** for passwords and codes | 🧪 | `data/agent/*` |
| **Security:** prompt-injection fencing, policy-built confirm text (incl. Arabic/Urdu risky words), swipe and mouse safety, OTP masking, notification-shade redaction, stops when locked, UAE banks blocked; no transcripts in logs, backups exclude personal data, no cross-host redirects, Vosk SHA-256 | 🧪 | |
| **Cost controls:** usage and cost meter, monthly budget cap, free mode; **Connect OpenCode** guided key flow | 🧪 | `data/ai/UsageMeter.kt`, `data/ai/OpenCodeConnect.kt` |
| **Voice:** Google neural voice (online preferred), warm-up, ~1.5 s to first word; **cloud Kokoro (bring your own key)** ready; language and accent picker | ✅ / 🧪 | |
| In-app Kiwix (ZIM) reader | 🚧 | `data/zim`, `ui/zim` |
| "AI Andy runs on AI" onboarding + bring-your-own-key messaging; Play store listing draft | 🚧 | |
| Google Play policy audit | 🚧 | `docs/PLAY_POLICY.md` |

**Queued (only started when the owner says so):** stabilisation + policy fixes → scam guard → AI-off fast mode → battery and screen-time coach → privacy dashboard → Nova import and icon packs → simple mode → "Andy adapts to you" (interests, app suggestions, smart arrangement) → live wallpaper → interface translator, "watch me once" skills.

## 1. Launcher

| Feature | Status | Notes |
|---|---|---|
| Home layouts: Arc + rail, Bubble cloud, Terminal, Orbit, Retro deck, Dot matrix | ✅ | `ui/home/*` |
| Themes and accents, element themes (water, air, fire, ice, matrix, red neo), custom theme builder with QR sharing | ✅ | `ui/theme/*`, `ui/overlay/ThemeBuilder.kt` |
| **Country flag themes: all 251 countries**, searchable picker, suggested country from SIM/network, colours derived from each flag | 🧪 | flag-icons v7.6.0 (MIT), about 1.7 MB; `ui/Flags.kt`, `ui/overlay/FlagPicker.kt` |
| Occasions (national days, New Year fireworks); lock-screen art per theme | ✅ | `ui/Occasions.kt`, `data/LockWallpaper.kt` |
| A–Z app rail, search (also routes questions to Andy), favorites, pinning, hidden apps | ✅ | `ui/overlay/SearchOverlay.kt` |
| Widgets panel, gestures, focus mode and wellbeing, notification badges, double-tap to lock | ✅ | |

## 2. Andy, the assistant (voice and AI)

| Feature | Status | Notes |
|---|---|---|
| Bring your own AI: Claude, ChatGPT, Gemini, OpenAI-compatible, Ollama/LM Studio, **OpenCode Zen / Go** | ✅ | Current: OpenCode Go · `deepseek-v4.1-flash-fast` |
| Hold to talk on the dial, or type | ✅ | |
| **"Hey Andy" wake word**, offline (Vosk small English model, 41 MB download, SHA-256 verified) | 🧪 | Not yet switched on for the test phone |
| **Hands-free from boot:** starts through the accessibility service, works from any app without opening the launcher | 🧪 | `data/ai/MuseHost.kt`, `data/voice/BootReceiver.kt` |
| Continuous conversation (about 6 s follow-up window), barge-in, "stop" works mid-sentence | ✅ | |
| **Human-style conversation:** short warm replies, one clarifying question when unsure, remembers about 10 minutes of context | ✅ | |
| **Speaks while thinking:** each sentence is spoken as soon as it's written | ✅ | about 1.5 s to the first word (measured) |
| Early start on partial speech, connection pre-warming, prompt caching, short first sentence | ✅ | `AndyLatency` logs |
| Live UI: your words appear as you speak, Andy's words light up as it speaks, phase indicator, faces fixed on every theme | ✅ | |
| Feedback sounds: listening chime, action tick, done and error tones | ✅ | `data/voice/Earcons.kt` |
| Narration in step with the pointer ("Opening Calendar… Tapping Save…") | ✅ | |

### Voice output

| Option | Status | Cost |
|---|---|---|
| **Phone voice:** Google neural voices, best voice picked automatically; online voice when connected, falls back to on-device | ✅ | Free |
| **Cloud voice, bring your own key:** Kokoro 82M via OpenCode Zen (OpenAI-compatible speech API), streaming, prefetch, automatic fallback to the phone voice | 🧪 | about $0.99 per 1M characters (about $0.15 per 1,000 answers); needs a Zen balance |
| On-device Kokoro (sherpa-onnx) | ✅ | Switches itself off on slow phones (measured 2.7× slower than real time on the MT6835) |
| Voice picker with preview; **language and accent picker** (every language the phone supports); speech recognition, replies and voice follow the chosen language | 🧪 | The wake word stays English |
| GPT Live (real-time speech-to-speech) "Live mode" | 📋 | Needs a Zen balance; price not published |

## 3. Andy controls the phone

| Feature | Status | Notes |
|---|---|---|
| **Andy Agent:** multi-step tasks in any app through the accessibility service, with a **visible animated pointer**, status pill and STOP button | ✅ | Calendar event demo: saved in about 37 s |
| Acts while the AI is still writing; **batches** up to 5 taps per AI call with on-phone re-checks between taps | ✅ | |
| **Screen awareness:** every request includes what's on screen ("close this", "open Bluetooth", "what does this say?") | ✅ | |
| On-screen tools: tap, type, press back/home/recents, scroll | ✅ | |
| **Explain the screen:** "What is this?" is answered aloud while the pointer moves to each part, found by name | ✅ | |
| **Instant commands, no AI:** open apps, scroll, back, home, recents, notifications, time, date, battery, volume, mute, flashlight, brightness, Wi-Fi/Bluetooth panels, screenshot, lock | ✅ / 🧪 | 0.3–0.7 s |
| **Direct actions:** calendar events, reminders, alarms, timers created without tapping through apps | 🧪 | Needs calendar permission |
| **Voice mouse:** "mouse on", up/down/left/right, "move to Display", click, double click, long press | ✅ | |
| Guide mode: the pointer shows *you* where to tap | ✅ | |

## 4. Safety and privacy

| Feature | Status |
|---|---|
| Asks before sending, paying, deleting, installing or calling (voice "yes/no" or a tap) | ✅ |
| Never-touch list: banking, payment, password and authenticator apps are invisible to Andy | ✅ |
| Password fields are never read or typed into | ✅ |
| AI keys encrypted in the hardware keystore, never backed up | ✅ |
| Release logs contain no transcripts or replies; personal data excluded from cloud backup | 🧪 |
| No cross-host redirects; https enforced for keys; model download verified by SHA-256 | 🧪 |
| Honest disclosures: screen contents are sent to the chosen AI provider while the agent is on | 🧪 |
| **Prompt-injection protection** (screen text treated as data), policy-built confirm cards, Arabic risky words, swipe hit-testing, no OTP leaks from the notification shade, stops when the phone locks | 🚧 |

## 5. Learn & Help (lightweight; big downloads only when you ask)

| Feature | Status | Source |
|---|---|---|
| 📚 button next to Andy, opening the Learn & Help hub | 🚧 | |
| **Daily learning page:** featured article, picture of the day, on this day, did you know, NASA space photo | 🚧 | Wikipedia feed (free), NASA image library (free) |
| Wikipedia search and summaries, Wikidata facts, read aloud | 🚧 | Free, with attribution |
| **Offline library (opt-in):** packs from 88 MB (Arabic medical) to **full Wikipedia**, Wi-Fi only, with size and storage confirmation | 🚧 | Kiwix packs, opened in the free Kiwix app (GPL, not embedded) |
| "Ask with sources": Andy looks facts up, then explains, and shows the source | 📋 | Wired to the AI after the agent work |

## 6. Emergency mode

| Feature | Status |
|---|---|
| High-contrast, battery-saving emergency screen | 🚧 |
| Call emergency numbers (UAE 999/998/997, 112 fallback); the user confirms the call | 🚧 |
| Up to 3 emergency contacts; SMS draft with your location (never sent silently) | 🚧 |
| Flashlight SOS strobe and loud alarm | 🚧 |
| Offline first-aid and survival guide in English and Arabic, read aloud (text only, under 200 KB) | 🚧 |

## 7. Camera

| Feature | Status |
|---|---|
| "Andy, what am I looking at?": photo → on-device text and object recognition (ML Kit, free) → `qwen3.8-flash` vision (on the Go plan) → Wikipedia summary → spoken answer with source | 🚧 |
| Read text, translate, tell me more; offline answers from on-device recognition only | 🚧 |

## 8. Planned next (from research on Open-AutoGLM, UI-TARS, Mobile-Agent, AppAgent, DroidRun, Voice Access)

Research notes are in `docs/research/`.

1. Read **every** window (dialogs, bottom sheets, permission prompts). This is the main cause of getting stuck on pop-ups.
2. Fix the agent actions that do nothing (`find`, `plan`, `draw`), the labels missing from buttons, and the helpers that are never called.
3. Check each step's result on the phone (worked / wrong page / nothing changed).
4. Re-plan after getting stuck; stop repeated actions.
5. Recovery rules and a pop-up handler.
6. **"Show numbers" / "tap 7"**, as in Voice Access.
7. App guides and learned tips per app.
8. **Learned routines replayed without the AI** (repeat tasks in seconds).
9. **"Take over"** hand-off for passwords, codes and payments.
10. On-device text recognition from screenshots.
11. **Cost controls:** usage and cost meter, monthly budget cap, free mode.
12. MCP: Andy uses outside tools, and other AIs can drive the phone through Andy.
13. Background virtual screen; face and head gestures (MediaPipe); voice text editing; answering calls by voice.

## 9. What runs where, and what it costs

| Part | Runs on | Cost |
|---|---|---|
| Speech recognition, wake word, instant commands, voice mouse, pointer, sounds | Phone | Free |
| AI brain (DeepSeek v4.1 flash-fast) | OpenCode Go | Your subscription |
| Vision (qwen3.8-flash) | OpenCode Go | Your subscription |
| Phone voice (Google) | Phone / Google | Free |
| Cloud voice (Kokoro 82M) | OpenCode Zen | about $1 per 1M characters, optional |
| Wikipedia, Wikidata, NASA | Public APIs | Free |

## 10. Developer notes

- **Build:** `./gradlew assembleRelease`. Release builds are currently signed with the **debug key**. To use your own key, create `keystore.properties` (see `app/build.gradle.kts`) before distributing.
- **Tests:** `./gradlew testDebugUnitTest` (300+ JVM/Robolectric/Roborazzi tests).
- **Voice test hook (adb only, ignored while the phone is locked):**
  `adb shell am broadcast -a dev.arc.launcher.SAY -p dev.arc.launcher --es text "what time is it"`
- **Logs** (debug builds): `adb logcat -s AndyLatency AndyVoice CloudVoice KokoroVoice`
- **Voice checklist:** `ANDY_VOICE_CHECKLIST.md`
- **Licences:** listed in the app under Settings → Open-source licences. Kokoro, sherpa-onnx, Vosk and flag-icons are reused; espeak-ng is GPL-3.0 and inside the sherpa-onnx library. GPL/AGPL projects (Droid, Eta, Kiwix reader, DroidRun Portal) are used as ideas only.
