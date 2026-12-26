# Releasing AI Andy on Google Play

One build ships to Play: the release App Bundle (`app-release.aab`), in guide mode (`BuildFlags.AUTONOMOUS_AGENT = false`).
Policy reasoning and the Play Console answers are in [PLAY_POLICY.md](PLAY_POLICY.md). Store text is in
[STORE_LISTING.md](STORE_LISTING.md). Graphics are in [play-assets/](play-assets/).

---

## 1. Create the upload key (once)

Play App Signing is used: Google keeps the real app-signing key, and you sign each upload with your own **upload key**.
If the upload key is lost, Google can reset it; the app-signing key can never be lost.

```sh
mkdir -p ~/keys
keytool -genkeypair -v \
  -keystore ~/keys/andy-upload.jks \
  -alias andy-upload \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=<Your name>, O=<Org>, C=AE"
```

- Use a strong password. Store the `.jks` file and both passwords in a password manager **and** an offline backup.
- Never put the keystore inside the project or in version control (`.gitignore` already blocks `*.jks`, `*.keystore`
  and `keystore.properties`).

## 2. `keystore.properties` (project root, git-ignored)

```properties
storeFile=/Users/<you>/keys/andy-upload.jks
storePassword=<store password>
keyAlias=andy-upload
keyPassword=<key password>
```

`app/build.gradle.kts` picks this file up automatically. **Without it, release builds are signed with the debug key**:
fine for testing on your own phone, but Play rejects such an upload. Check before uploading:

```sh
keytool -printcert -jarfile app/build/outputs/bundle/release/app-release.aab | head -5   # must show your upload key, not "Android Debug"
```

## 3. Bump the version

In `app/build.gradle.kts` (`defaultConfig`):

| Field | Rule |
|---|---|
| `versionCode` | +1 for **every** upload to any Play track (internal, closed, production). Play refuses a code it has seen before, even from a deleted release. Never reuse or go down. |
| `versionName` | `MAJOR.MINOR.PATCH` shown to users. PATCH: fixes only. MINOR: new features. MAJOR: big redesigns. Test builds may add `-beta1`. |

First public release: `versionCode = 1`, `versionName = "1.0.0"` (or keep `0.1.0` for testing tracks and move to `1.0.0` for production).

## 4. Build the App Bundle

```sh
./gradlew clean bundleRelease
# → app/build/outputs/bundle/release/app-release.aab
```

- Release builds have R8 minify and resource shrinking on. The R8 mapping file is included in the AAB
  automatically, so Play deobfuscates crash reports.
- **APK vs AAB.** `./gradlew assembleRelease` still makes sideload APKs (universal + one per ARM ABI). The ABI
  `splits {}` block is switched off automatically while building a bundle (AGP refuses both together); Play splits
  the AAB per device itself.
- **Offline voice (Kokoro, ~166 MB) is an install-time asset pack** (`:kokoro_pack`). Play installs it together with
  the app and its files appear in the app's normal assets, so the voice works offline from the first launch. In APK
  builds the same files are packed into the APK itself (see `buildingBundle` in `app/build.gradle.kts`).
- Test the bundle locally before uploading (bundletool, from https://github.com/google/bundletool/releases):

  ```sh
  java -jar bundletool.jar build-apks --bundle=app/build/outputs/bundle/release/app-release.aab \
       --output=/tmp/andy.apks --local-testing --connected-device --ks=~/keys/andy-upload.jks --ks-key-alias=andy-upload
  java -jar bundletool.jar install-apks --apks=/tmp/andy.apks
  java -jar bundletool.jar get-size total --apks=/tmp/andy.apks --dimensions=ABI
  ```

### Sizes (measured 2026-12-25, versionCode 1)

| Part | Compressed in the AAB | Limit |
|---|---|---|
| Whole AAB | 161 MB | — |
| Base module (both ARM ABIs) | 29 MB (≈17 MB per phone, one ABI) | 200 MB download |
| `kokoro_pack` (install-time) | 127 MB | 1.5 GB per pack |
| Approx. first download per phone | ≈145 MB | 4 GB (base + install-time packs) |

Play shows a mobile-data warning to users for downloads over ~200 MB; we are under it.

### 16 KB memory pages (required for apps targeting Android 15+)

Checked with `llvm-readelf -lW` on every `.so` in the bundle and `zipalign -c -P 16 4` on the APK:

| Library | arm64-v8a | armeabi-v7a |
|---|---|---|
| `libsherpa-onnx-jni.so` | 0x4000 ✔ | 0x4000 |
| `libvosk.so` | 0x4000 ✔ | 0x1000 (32-bit: not affected) |
| `libjnidispatch.so` (JNA) | 0x4000 ✔ | 0x4000 |
| `libandroidx.graphics.path.so` | 0x4000 ✔ | 0x4000 |

The requirement applies to 64-bit libraries only (32-bit devices never use 16 KB pages), so the app is compliant.
Native libraries are stored uncompressed and 16 KB-aligned in the APK (`packaging.jniLibs.useLegacyPackaging = false`,
AGP 8.13). Recheck whenever Vosk or sherpa-onnx is updated:

```sh
NDK=~/Library/Android/sdk/ndk/29.0.13113456
for f in $(unzip -Z1 app/build/outputs/bundle/release/app-release.aab | grep 'arm64-v8a/.*\.so$'); do
  unzip -p app/build/outputs/bundle/release/app-release.aab "$f" > /tmp/lib.so
  echo "$f $($NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf -lW /tmp/lib.so | awk '$1=="LOAD"{print $NF}' | sort -u)"
done   # every line must say 0x4000 (or larger)
```

---

## 5. First public release: Play Console checklist

### 5.1 Developer account
1. Create the account at https://play.google.com/console (one-time US$25). Choose **Personal** or **Organization**
   (organization needs a D-U-N-S number but skips the closed-testing rule below).
2. Complete identity verification and, for Android developer verification (from 2026-09-30), register the package
   name `dev.arc.launcher` and the upload key fingerprint.
3. Add a developer contact email and (for organizations) a physical address; set up the payments profile only if
   you later sell anything (the app is free, no in-app purchases).

### 5.2 Create the app
1. **Create app** → name "AI Andy", default language English (US), **App**, **Free**.
2. Accept the Developer Program Policies and US export laws declarations.
3. **Setup → App integrity → App signing:** keep "Google-generated key" (Play App Signing). Upload the first AAB to
   register your upload key.

### 5.3 Store listing (Grow → Store presence → Main store listing)
- App name, short description (≤80 chars) and full description: copy from `docs/STORE_LISTING.md`. The text must
  describe guide mode truthfully: Andy points and explains, **you** tap. Do not claim it operates apps for you.
- App icon: `docs/play-assets/hi-res-icon-512.png` (512×512, 32-bit PNG, no alpha needed).
- Feature graphic: `docs/play-assets/feature-graphic-1024x500.png`.
- Phone screenshots: 2–8 (we suggest 6), list in `docs/play-assets/SCREENSHOTS.md`. 9:16 portrait, 1080×1920 or larger.
- Category: **Personalization** (launcher). Tags: Launcher, Assistant.
- Contact details: support email, the same as `SUPPORT_EMAIL` in `data/ai/AnswerReports.kt` (currently `support@aiandy.app`: **make sure that inbox exists**); website optional.
- Privacy policy URL: see 5.10.

### 5.4 App content (Policy → App content) — answer every item

| Item | Answer |
|---|---|
| Privacy policy | `https://aiandy.app/privacy` (`PRIVACY_POLICY_URL` in `ui/overlay/PrivacyPolicyScreen.kt`); must be live first. |
| Ads | **No**, the app contains no ads. |
| App access | "All functionality is available without special access." Note for reviewers: AI features need the user's own OpenCode/AI key; give reviewers a test key or explain that "Connect OpenCode" uses a free tier, plus steps to reach guide mode. |
| Content rating | Fill the IARC questionnaire (5.5). |
| Target audience | **18+** (recommended; at minimum 13+). Not designed for children, so no Families policy. Answer "No" to "appeal to children". |
| News app | **No** (headlines are a minor feature, not the app's purpose). |
| COVID-19 / contact tracing | No. |
| Data safety | Copy from `PLAY_POLICY.md` §2 (Data safety table + other answers). |
| Government app | No. |
| Financial features | "My app doesn't provide any financial features" (indicative market prices only). |
| Health apps | Declare: first-aid information and emergency shortcuts; **not** a medical device; no health data collected. |
| Accessibility API (Permissions declaration) | See 5.6. |
| Foreground service | Microphone type, see 5.7. |
| Photo/video, SMS, Call log, Background location, All files, Exact alarm, QUERY_ALL_PACKAGES | Not used: nothing to declare. |

### 5.5 Content rating questionnaire (IARC)
- Category: **All other app types** (Reference, News or Educational is not right for a launcher).
- Violence, sexuality, language, controlled substances, gambling: **No** for all (the app ships no such content).
- Does the app allow users to interact or exchange content? **Yes — users interact with an AI chatbot** (answer
  "Yes" to user-generated/AI content). Users cannot talk to other users.
- Shares the user's location with other users? **No.**
- Allows purchases of digital goods? **No.**
- Unrestricted internet access (web browser / search)? **Yes** (web search and Wikipedia/Kiwix reader).
- Expected result: roughly PEGI 12 / ESRB Teen / IARC 12+, driven by the AI chat and web access.
- Mention that AI answers can be reported in-app ("Report this answer" under every reply).

### 5.6 Accessibility API declaration (guide mode)
- Is the app an accessibility tool (`isAccessibilityTool`)? **No.**
- Core functionality that uses the API (paste):
  > AI Andy uses one accessibility service, only after the user agrees to a prominent in-app disclosure, for:
  > (1) locking the phone when the user double-taps the home screen; (2) guide mode: when the user asks Andy for help
  > with the app in front, it reads the text and buttons on that screen and points to the next step with an on-screen
  > pointer and voice — the user does every tap; (3) "What is this?": reading the current screen to explain it, no
  > taps; (4) voice mouse: each spoken command ("tap Send") is one direct user command, carried out once, like Voice
  > Access. Andy never plans or performs taps, typing or gestures in other apps on its own.
- Video (YouTube unlisted link, ≤2 min): open app → AI & Andy → guide mode → the disclosure dialog → "No thanks"
  (nothing happens) → trigger again → "Agree & open settings" → enable the service → ask "how do I turn on dark
  mode" → Andy points, **the user taps** each step → double-tap lock. The full script is in `PLAY_POLICY.md` §2.

### 5.7 Foreground service declaration (microphone)
- Type: `microphone`, use case **"Background audio access — voice commands for a virtual assistant"**.
- Description: hands-free "Hey Andy" listens for the wake phrase with an on-device model only after the user turns
  on hands-free mode; a persistent notification shows it and has a Stop action. After a reboot it only starts when
  the user taps the "Tap to start" notification. If deferred, voice commands are missed.
- Video: user turns on hands-free → notification appears → says "Hey Andy, what's the time" → answer → Stop from the notification.

### 5.8 Data safety
Fill it from `PLAY_POLICY.md` §2. Summary: data is collected only when the user uses an AI feature and goes to the
AI provider the user chose (messages, optional screen text, photos asked about, calendar events, optional
notifications, rounded location for weather/nearby); encrypted in transit; nothing sold or used for ads; deletion
in-app (Privacy & data page wipes memory, keys and history).

### 5.9 Tracks and rollout
1. **Internal testing** (up to 100 testers, available in minutes): upload the AAB, add your own Google account,
   install from the opt-in link, smoke-test (5.11).
2. **Closed testing** — required before production for **personal accounts created after 2023-11-13**: at least
   **12 testers opted in for 14 consecutive days**. Create a Google Group or email list, share the opt-in link, keep
   them installed and ask for feedback. Fix issues by uploading new versionCodes to the same track.
3. **Apply for production access** (Dashboard) after the 14 days; answer the questions about testing. Review takes
   up to 7 days.
4. **Production:** staged rollout 10% → 20% → 50% → 100% over a week, watching Android vitals (crash rate < 1.09%,
   ANR < 0.47%) and reviews. Halt the rollout if vitals spike.
5. Countries: start with the countries you can support (all, or a short list).

### 5.10 Privacy policy hosting
- Host the text of the in-app Privacy page (`ui/overlay/PrivacyPolicyScreen.kt`) at `https://aiandy.app/privacy`
  (or change `PRIVACY_POLICY_URL`). Any public HTTPS page works (GitHub Pages, Google Sites). It must be
  reachable without login, name the developer, list the data and the AI providers, and give a contact email.
- The same URL goes into the store listing and App content → Privacy policy.

### 5.11 Pre-launch smoke test (every release)
- Fresh install from the internal track; onboarding; set as home; connect OpenCode; ask a question; report an answer.
- Guide mode: disclosure, enable service, ask "how do I…", confirm Andy only points and waits.
- Hands-free: enable, reboot, tap the "Tap to start" notification, wake word works.
- Offline voice (Kokoro) speaks with Wi-Fi off (proves the asset pack installed).
- Deny every permission once: no crash, the feature explains and offers to ask again.
- Check Play Console → **Pre-launch report** (Firebase Test Lab robo test) for crashes and accessibility warnings.

---

## 6. Core app quality checklist

| Area | Status |
|---|---|
| Target API 36, compile 36 | ✔ `app/build.gradle.kts` |
| Edge-to-edge (API 35+ enforced) | ✔ `enableEdgeToEdge` in `MainActivity`; screens pad with system bar insets |
| Predictive back | ✔ `android:enableOnBackInvokedCallback="true"`; overlays use Compose `BackHandler` |
| 16 KB page size | ✔ see §4 |
| R8 minify + resource shrinking | ✔ release |
| Cleartext | Allowed only for the user's own LAN AI (`network_security_config.xml`); fixed public hosts pinned to https; enforced in code by `LlmClient.requireSafeUrl` |
| Backup | Keys, AI memory, usage, consent and personal data excluded (`backup_rules.xml`, `data_extraction_rules.xml`) |
| Exported components | Only the launcher activity and system-bound services (accessibility, notification listener, each guarded by its BIND permission); `VoiceTestReceiver` guarded by `DUMP` |
| Runtime permissions | Asked in context on tap with an explainer; denial handled (feature shows why and offers again) |
| POST_NOTIFICATIONS | Requested when hands-free voice or scam guard is turned on; every `notify` is a no-op without it |
| Exact alarms | Not used (alarms/timers go to the Clock app via `AlarmClock` intents) |
| Large screens / foldables | No manifest orientation lock: portrait is requested at runtime on phones only (`lockPortraitOnPhones()`, smallest width < 600 dp); `resizeableActivity="true"` and `configChanges` cover orientation/size. Test on a tablet/foldable emulator that landscape and resized windows lay out cleanly |
| Accessibility | Icon buttons carry content descriptions; 48 dp targets; text scales with font size (check at 200% in the pre-launch report) |
| Crashes / ANRs | Watch Android vitals during staged rollout |
