# AI Andy (ArcLauncher)

**The hands-free AI launcher for Android.**

AI Andy is an Android home-screen launcher with a built-in voice assistant (**Andy**). It replaces the app grid with a fast arc, a one-thumb dial, custom themes and home layouts — and can talk, listen, understand what's on screen and help you use your phone.

<p align="center">
  <a href="https://github.com/ziacto/ArcLauncher/releases/latest/download/AI-Andy-0.1.0-demo.apk"><img src="docs/demo/download-apk-button.png" alt="Download AI Andy demo APK" width="520"></a>
</p>

<p align="center">
  <a href="docs/demo/ai-andy-demo.mp4"><img src="docs/demo/ai-andy-demo-preview.gif" alt="AI Andy — 55-second feature demo" width="420"></a>
</p>

▶ **[Watch the full 55-second demo (MP4, 12 MB, with music)](docs/demo/ai-andy-demo.mp4)**

> The preview above is a GIF; click it (or the link) for the full-quality video.

## What's in the demo

| Time | Chapter | What it shows |
|---|---|---|
| 0:00 | Intro | AI Andy — the hands-free AI launcher for Android |
| 0:04 | 01 · Arc + Rail | Silky arc, fling and scrub A–Z, every app one thumb away |
| 0:10 | 02 · Dial | One-thumb dial with labels for new users |
| 0:14 | 03 · Your arc | Sweep, density and left/right-hand modes, live preview |
| 0:20 | 04 · Palettes | Nine themes with Dark, Light and AMOLED modes |
| 0:28 | 05 · Search | Find apps, web results, Wikipedia or ask Andy |
| 0:32 | 06 · Contacts | Your people on the dial; pick a contact and the dialer opens |
| 0:36 | 07 · Screen help | "What is this?" — Andy explains a screen and points as it talks |
| 0:42 | 08 · Learn & help | Live gold price, news, nearby places, AI summaries, Wikipedia and more |
| 0:48 | 09 · Privacy | Privacy dashboard and on-device scam guard |
| 0:53 | Outro | AI Andy — your phone, hands-free |

## Demo version (APK)

<p align="center">
  <a href="https://github.com/ziacto/ArcLauncher/releases/latest/download/AI-Andy-0.1.0-demo.apk"><img src="docs/demo/download-apk-button.png" alt="Download AI Andy demo APK" width="520"></a>
</p>

**Direct download:** [AI-Andy-0.1.0-demo.apk](https://github.com/ziacto/ArcLauncher/releases/latest/download/AI-Andy-0.1.0-demo.apk) · **Release page:** [latest release](https://github.com/ziacto/ArcLauncher/releases/latest)

The APK is published as a GitHub Release asset (it is ~221 MB, above GitHub's 100 MB limit for files committed directly to a repository).

| | |
|---|---|
| App | AI Andy (`dev.arc.launcher`) |
| Version | 0.1.0 (versionCode 1) — demo build |
| Android | Android 8.0+ (minSdk 26), targetSdk 36 |
| Architecture | Universal APK (arm64-v8a + armeabi-v7a) |
| Size | ~221 MB (the offline Kokoro-82M voice model is bundled) |
| SHA-256 | `1d0b84346aeacf2462d1de594be26ce8e48f6a73fb0603cfc6ab4dbd7c11134e` |
| Signing | Debug key — **for sideloading and demo use only**, not a Play Store build |
| AI | Bring your own key — **no API key is shipped in the app or the repo** |

**Install:** download the APK on your phone, allow "Install unknown apps" for your browser/file manager when asked, then open the APK. Because it is signed with the debug key, it cannot be published to Google Play or updated over a Play-installed copy.

**Mode:** the demo APK is built with `BuildFlags.AUTONOMOUS_AGENT = false` — Andy uses **guide mode** (reads the screen, points at the next step and waits for your tap) and direct actions. The autonomous agent code is compiled in but disabled in this build.

**AI key:** launcher features work without any AI. For Andy's chat, screen help, summaries, vision and cloud voice, connect your own provider key in **Settings → AI & Andy**: OpenCode Zen / OpenCode Go, Claude, ChatGPT, Gemini, an OpenAI-compatible endpoint, or Ollama / LM Studio on your local network.

## Features

### Launcher

- **Six home layouts:** Arc + rail, Bubble cloud, Terminal, Orbit, Retro deck and Dot matrix
- **Themes and palettes:** nine palettes with Dark / Light / AMOLED modes, element themes (water, air, fire, ice, matrix, red neo) and a custom theme builder with QR sharing
- **Country flag themes:** all 251 countries, searchable, with colours derived from each flag; suggested from SIM/network
- **Occasions:** national days, New Year and themed lock-screen art
- **Apps:** A–Z rail, fast search (apps, web, Wikipedia, ask Andy), favourites, pinning, hiding apps
- **Home extras:** widgets panel, gestures, focus mode and wellbeing, notification badges, double-tap to lock

### Andy — voice and AI

- **Bring your own AI:** Claude, ChatGPT, Gemini, OpenAI-compatible endpoints, Ollama / LM Studio on your LAN, and OpenCode Zen / Go
- **Talk or type:** hold-to-talk on the dial, or use the keyboard
- **Offline wake word:** "Hey Andy" with the small English Vosk model (opt-in 41 MB download, SHA-256 verified)
- **Hands-free:** works from any app through the accessibility service when enabled; stops when the phone is locked
- **Conversation:** follow-up window without repeating the wake word, barge-in, and "stop" works mid-sentence
- **Fast speech:** Andy starts speaking while it is still thinking, sentence by sentence; streaming text lights up as it is spoken
- **Voice output:** Google phone voices with an automatic best-voice pick, optional cloud Kokoro-82M voice (OpenCode Zen, bring your own key), and a bundled on-device Kokoro voice
- **Voice picker, language and accent:** every language the phone supports, for recognition, replies and voice
- **Feedback:** listening chime, action ticks, completion and error tones, plus a subtle pointer narration while Andy acts

### Screen help and phone control

- **Screen awareness:** requests include what's on screen ("close this", "what does this say?")
- **Guide mode:** Andy explains the screen, moves a visible pointer to the next step and waits for you
- **Andy Agent:** multi-step tasks with status pill and STOP button (enabled when `BuildFlags.AUTONOMOUS_AGENT = true`, off in the Play/demo build)
- **Instant commands, no AI:** open apps, scroll, back, home, recents, notifications, time, date, battery, volume, mute, flashlight, brightness, Wi-Fi/Bluetooth panels, screenshot, lock
- **Direct actions:** create calendar events, reminders, alarms and timers without tapping through apps
- **Voice mouse:** "mouse on", directional moves, click, double-click and long-press
- **Contacts on the dial:** call or message your people with one tap (contacts stay on the device)

### Learn & Help

- Daily learning page, Wikipedia summaries, Wikidata facts, NASA image/APOD, news and weather
- **Markets:** gold/silver per gram in local currency, FX rates, optional oil and crypto (indicative, free data sources)
- **Nearby:** help and everyday places with conditions and local info
- **Interests:** e.g. rocket launches with countdowns
- **Offline library:** opt-in Kiwix ZIM packs (from ~88 MB to full Wikipedia, Wi-Fi only with size confirmation) and a built-in ZIM reader for offline articles
- **AI summaries** on articles and headlines — short, labelled and cached

### Safety, privacy and emergencies

- **Bring your own key:** AI keys are encrypted with AES-256-GCM using the Android Keystore, never backed up and never logged
- **Confirmations:** Andy asks before sending, paying, deleting, installing or calling (policy-built confirm cards, in English and Arabic/Urdu risk wording)
- **Never-touch list:** banking, payment, password and authenticator apps are invisible to Andy
- **Secrets stay yours:** password fields, one-time codes, CAPTCHAs and PINs are never read or typed — the phone is handed to you
- **Prompt-injection protection:** screen text is treated as data; OTPs and notification-shade secrets are masked; no cross-host redirects; HTTPS enforced for keyed calls
- **Privacy dashboard:** counts what Andy did on this phone and never keeps what it saw, read or heard; backup rules exclude personal data
- **Scam guard:** on-device scam checks for links and messages
- **Emergency mode:** country-aware emergency numbers (999 / 998 / 997, 112 fallback), up to 3 emergency contacts, location SMS draft (never sent silently), SOS light, alarm, and an offline first-aid guide in English and Arabic
- **Camera explain:** "what am I looking at?" — on-device ML Kit text and object recognition, optional vision AI, and Wikipedia, answered aloud with a source

> Status of each feature (checked on a phone, unit-tested, in progress or planned) is tracked in [ANDY_FEATURES.md](ANDY_FEATURES.md). Some items there are still in progress.

## How it works

| Layer | What it does |
|---|---|
| `app` | The Android app: Jetpack Compose UI, launcher services, Andy assistant, agent, voice, learn, markets, nearby, emergency, camera and offline library |
| `kokoro_pack` | Play Asset Delivery module for the on-device Kokoro-82M voice (~166 MB of model data); non-bundle builds include the same folder as plain app assets |
| AI providers | Requests go only to the provider you configure; keys live in Android Keystore-backed storage |
| Info sources | Free public APIs (Wikipedia/Wikidata, NASA, news, weather, markets, nearby) and Kiwix ZIM files you choose to download |

### Project layout

```text
app/                         Android application (Kotlin, Jetpack Compose)
  libs/                      vendored sherpa-onnx AAR
  src/main/java/dev/arc/launcher/
    data/                    launcher data, AI, agent, voice, learn, markets, nearby, emergency, vision, zim, guard
    ui/                      home layouts, overlays, themes, assistant UI, screens
    assets/                  flags, emergency guides, licence notices
  src/test/                  JVM, Robolectric and Roborazzi tests
kokoro_pack/                 Play Asset Delivery pack for the offline Kokoro voice (model data not in git)
docs/                        policy, release notes, store listing, research, demo media
tools/                       asset build script (flag icons)
gradle/                      Gradle wrapper
```

### Build from source

**Requirements:** JDK 17+ (unit tests use JDK 21), Android SDK platform 36 and build-tools, and a recent Android Studio or the command line.

```bash
git clone https://github.com/ziacto/ArcLauncher.git
cd ArcLauncher

./gradlew assembleDebug          # debug APK (dev.arc.launcher.debug)
./gradlew assembleRelease        # release APK(s) (dev.arc.launcher)
./gradlew bundleRelease          # Play App Bundle (uses :kokoro_pack as an asset pack)
./gradlew testDebugUnitTest      # unit, Robolectric and Roborazzi tests
```

**About the build files**

- **Release signing:** create `keystore.properties` in the project root (git-ignored; see `app/build.gradle.kts`) with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Without it, a release build falls back to the debug key. Never commit a keystore — `.gitignore` blocks `keystore.properties`, `*.jks` and `*.keystore`.
- **Build flags:** `app/src/main/java/dev/arc/launcher/BuildFlags.kt` holds `AUTONOMOUS_AGENT` (agent actions) and `VOICE_START_VIA_ACCESSIBILITY`. Both are `false` for the Play/demo build (guide mode only); see the file for details.
- **Large files not in git:** to keep the repository small, `vendor/` (downloaded models/tarballs/sources), `kokoro_pack/src/main/assets/kokoro/*` (Kokoro model data; the licence stays) and `app/src/test/screenshots/` (generated Roborazzi baselines) are excluded. The app compiles without them; the offline Kokoro voice and screenshot baselines need them. See `app/src/main/assets/licenses/` for model sources and notices. The demo APK was built with these files present locally.
- **Gradle:** wrapper pinned to Gradle 8.14.5; AGP 8.13.2, Kotlin 2.2.10, Compose BOM 2025.06.00.

## Security and privacy

- **No real AI keys or credentials are committed.** The repository contains no real API keys, tokens, passwords or signing keys; every AI key is entered by the user at runtime and stored encrypted on the device.
- **No analytics or ads.** Andy talks to the AI provider you choose; Learn, markets, nearby and similar features call the free public sources listed in the code when you use them.
- **What leaves the phone:** screen text (and a screenshot only if you enable the screenshot fallback) is sent to the AI provider you choose only when you ask for AI help, after the in-app disclosure. The wake word runs on-device; speech recognition uses the phone's on-device recogniser when available, otherwise your phone's speech service (which may process audio online). The cloud Kokoro voice is optional and sends only the text to be spoken. See the in-app Privacy & Data page for the full explanation.
- **Vulnerability reports:** please open a private security advisory or contact the repository owner through GitHub rather than posting sensitive details in a public issue.

## Licensing

No top-level licence file has been added to this repository yet; the source is published for viewing and reference only unless stated otherwise. Third-party components keep their own licences:

- **Kokoro-82M** (Apache-2.0) and **sherpa-onnx 2.0.3** (Apache-2.0; includes ONNX Runtime under MIT and the espeak-ng phonemizer under GPL-3.0-or-later — source: <https://github.com/espeak-ng/espeak-ng>)
- **Vosk** (Apache-2.0), **flag-icons v7.6.0** (MIT), **JetBrains Mono** and **Space Grotesk** fonts (SIL OFL 1.1), **XZ for Java** (0BSD) and the other libraries listed in the app
- Full notices and licence texts are in [`app/src/main/assets/licenses/`](app/src/main/assets/licenses) and in the app under **Settings → Open-source licences**

If you plan to redistribute the APK, review the third-party licence obligations (including GPL-3.0 for espeak-ng) first.
