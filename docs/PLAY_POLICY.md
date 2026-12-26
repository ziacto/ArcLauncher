# Google Play policy audit: ARC launcher + Andy (`dev.arc.launcher`)

- Audit date: 2026-12-24. Policy pages were read on that date.
- Scope: read-only review of `app/src/main` (manifest, `res/xml`, `res/values/strings.xml` and the Kotlin sources). `data/zim/*` and `ui/zim/*` were not reviewed because another agent was editing them.
- Target: compileSdk/targetSdk 36, minSdk 26 (`app/build.gradle.kts:13-18`).
- Guiding rule (from the product owner): **no feature is removed.** Every fix below keeps the feature. The tools are:
  - prominent disclosure and consent,
  - opt-in toggles,
  - an explicit user action before the capability runs,
  - correct Play Console declarations,
  - an alternative implementation,
  - or, only where a capability cannot ship on Play at all, a `full` build flavor distributed outside Play (GitHub, website, F-Droid). In that case the `play` flavor keeps an equivalent compliant version.
- Legend:
  - **Compliant**: no change needed.
  - **Needs change**: fixable, but it would likely trigger a rejection or warning.
  - **Blocker**: the app will be rejected or removed as it stands.
  - **NV** = needs verification.

## Status (updated 2026-12-25, release pass)

**Owner decision: one build, for Google Play, in guide mode.** No product flavors. `BuildFlags.AUTONOMOUS_AGENT = false`
(`app/src/main/java/dev/arc/launcher/BuildFlags.kt`) keeps the autonomous agent compiled but unreachable; flipping it
restores it for a non-Play build. The §1.1 "flavor split" fix below is superseded by this switch.

- **§1.1 Accessibility autonomy (was BLOCKER): done.** Every place that could dispatch a tap, gesture, `ACTION_CLICK`,
  text input, scroll or system key into another app for the model goes through `data/agent/Autonomy.kt`:
  - `AgentController.start` (and so the Muse's `run_task`): `useGuide = Autonomy.guide(...)`, always true. `AgentRunner`
    also forces `policy.guide` (a constructor default only tests override) and tells the model it is guiding.
  - `AgentRunner` in guide mode: tap / long-press / type / scroll / swipe / system key are pointed at with the hint and
    the runner waits for the user's own tap (`AgentUi.guide`, the overlay's guide wait). `find` becomes one guided scroll
    at a time; `draw` is refused; `PopupGuard` auto-dismiss never runs. Only `open_app` (a `startActivity` intent, not
    an accessibility action) is done for the user. `take_over` / hand-over for passwords and codes works unchanged.
  - `ScreenContext.act` (the Muse's single screen tools `tap_on_screen`, `type_on_screen`, `press`, `scroll_screen`):
    "show me where": the pointer glides to the element with the step as its hint; nothing is performed.
  - `AndroidExecutor.perform` (last line of defence): throws `AgentFailure(Autonomy.REFUSED)` for any screen action not
    running under the `UserCommand` coroutine marker. Only the voice mouse and rule-parsed instant commands set it.
  - Tool descriptions, the Muse system prompt (guide branch), the accessibility disclosure (consent v2, asked again),
    `lock_service_description`, onboarding, AI settings and `STORE_LISTING.md` describe guide mode; none says Andy taps.
  - Still done directly (official intents / APIs, not accessibility): calendar insert, reminders, alarms, timers
    (`DirectActions`), message / email drafts, open app, web search, navigation, dialer (`IntentTools`).
  - Tests: `robo/GuideOnlyAgentTest.kt` (run_task with guide=false only points and performs nothing but open_app;
    executor gate; take-over; draw refused; screen tools show where).
- **Voice mouse and instant commands: kept, reasoning.** Each voice-mouse "click" and each rule-parsed command ("scroll
  down", "go back", "open WhatsApp") is one action the user spoke, carried out once, with no model choosing it and
  nothing chained after it, the same pattern as Voice Access. That is user-initiated, deterministic, rule-based input,
  which the policy explicitly does not prohibit ("deterministic, rule-based automation, where behavior follows a static,
  human-defined script"). The one helper step, "move to <button>" scrolling a list to find the button, only scrolls and
  moves the pointer; it never clicks. A double-click is the two taps of the single command the user said.
- **§1.2 Mic FGS boot path (was BLOCKER): done.** `BuildFlags.VOICE_START_VIA_ACCESSIBILITY = false`: `LockService` no
  longer starts `VoiceService` on connect, and `BootReceiver.decide` returns `ASK_TAP` on Android 11+ even with the
  service on, so a "Tap to start hands-free Andy" notification brings the wake word back (a notification tap is a listed
  exemption). Voice also restarts whenever ARC's home opens (`MainActivity`). Test: `BootStartTest`.
- **§1.13 permissions: reviewed.** Every `<uses-permission>` in the manifest now carries a comment with its use; all 19
  are used, none removed (READ_CONTACTS and CALL_PHONE added for contacts on the arc, see Data safety). No `SCHEDULE_EXACT_ALARM`/`USE_EXACT_ALARM`, no background location, no SMS/Call Log,
  no QUERY_ALL_PACKAGES. `VoiceTestReceiver` stays (DUMP-guarded, opt-in "Allow adb test commands" setting in release,
  ignored while locked) and is now documented in the manifest, so it is not an undocumented feature.
- **Platform items: verified.** targetSdk 36; release `isMinifyEnabled`/`isShrinkResources` on; one FGS type
  (`microphone`) with its declaration below; exported components are only the HOME activity and the
  system-permission-guarded services (accessibility, notification listener) plus the DUMP-guarded test receiver; backup
  and device-transfer rules exclude keys, AI memory, usage, consent and agent/voice settings. Cleartext is allowed only
  for the LAN model path and pinned off for every fixed endpoint (`network_security_config.xml`, see the comment there).
  16 KB page size: all arm64 libraries aligned (details in `RELEASE.md`). The Kokoro voice ships in an install-time asset
  pack so the AAB base stays small (`RELEASE.md`).
- **Settings:** privacy policy is one tap from Settings' top level (Privacy section) and from AI & Andy › Privacy;
  "Report this answer" history is in AI & Andy › Privacy.

Done earlier (feature kept in every case):

- **§1.5 Report this answer (was BLOCKER): done.** A flag action sits under every Andy reply (`ui/muse/MuseOverlay.kt`), Learn AI summaries (`LearnHub.kt`, `LocalTabs.kt`, `ZimArticleScreen.kt`) and camera answers (`CameraExplainScreen.kt`). It opens a sheet with a reason (Harmful, Wrong, Offensive, Other) and an optional note (`ui/muse/ReportAnswer.kt`). Reports go to a capped local JSON log (`data/ai/AnswerReports.kt`, 50 entries) and, optionally, to an `ACTION_SENDTO` email draft to `SUPPORT_EMAIL`. **TODO(owner):** set the real support address.
- **§1.6 Privacy policy: done in the app.** There is an in-app Privacy page (`ui/overlay/PrivacyPolicyScreen.kt`, `showPrivacyPolicy()`, mounted in `ArcApp.kt`). It is linked from the onboarding AI step, AI & Andy settings and the AI data consent. **TODO(owner):** publish the policy at `PRIVACY_POLICY_URL` and add it to the Play listing.
- **§1.6 D2 AI data consent: done.** It is shown once per version before connecting OpenCode (onboarding, Andy panel, settings) and before saving any provider key (`ui/consent/Consent.kt`, `data/ai/Consent.kt`).
- **§1.3 D1 accessibility disclosure: done for `AgentSection.kt`.** It is a separate dialog with Agree / No thanks, remembered per version.
  - **Still open:** the double-tap-lock path in `ui/overlay/Panels.kt` (`LockExplainDialog`, around line 509). It must call `rememberConsentGate(ConsentKind.ACCESSIBILITY).ask { … }` before `ACTION_ACCESSIBILITY_SETTINGS`. Its text ("reads no screen content") is also wrong now that the service powers the agent.
  - The same applies to the notification chip in Panels.kt (around line 554).
- **§1.8 D3 and D6: done.** Short explainers now appear before notification access (onboarding, signals panel, now-playing widget) and before calendar permission requests (`HudWidgets`, `DotMatrixScreen`, `RetroScreen`).
- **§1.7 voice wording: done.** The text is now `data/voice/SpeechPrivacy.kt`, which reads on-device recognition availability. The wake word runs on the device. The online recogniser fallback is stated.
- **§1.4 agent on permission, installer and Accessibility screens: done.** `SafetyPolicy` returns `Verdict.Refuse` ("Please tap this yourself…") for permission prompts, the package installer and the Settings screens that grant powers (Accessibility, Device admin, Special app access, Install unknown apps, and others). The agent is told to `take_over`.
- **§1.15 Markets: done.** The Yahoo endpoint is only used when "More markets (unofficial source)" is on (`MarketsPrefs.moreMarkets`, default off).
- **§1.13 `VoiceTestReceiver`: confirmed.** It is still exported but guarded by `android.permission.DUMP`, so it is left as is. Moving it to the `debug` source set remains optional.

- **§1.9 Location: done (2026-12-25).** Nearby help, local news and weather (`ui/learn/LocalTabs.kt`) ask for
  `ACCESS_COARSE_LOCATION` only (`EmergencyLocation.APPROXIMATE`); with approximate access `EmergencyLocation.fix` prefers
  the network / fused provider. Precise (`PERMISSIONS`, FINE + COARSE) is asked only by the emergency "share my location"
  SMS, separately and in context (`EmergencyHost.kt`). Manifest comment and privacy dashboard line corrected.
- **Large screens: done (2026-12-25).** The manifest no longer locks orientation (Android 16 ignores the lock on ≥ 600 dp
  and Play's large-screen guidance flags it). `lockPortraitOnPhones()` (`MainActivity.kt`) requests portrait only when
  `smallestScreenWidthDp < 600`; tablets, foldables and desktop windows rotate and resize freely (`configChanges` covers
  both activities, layouts already read size from constraints, `ArcGeometry.landscape` handles wide windows).

Still open: the Android 17 location button (§1.9, for API 37 targets) and the Play Console work (§2, owner).

## Policy sources (read 2026-12-24)

| Policy | URL |
|---|---|
| Accessibility API (AccessibilityService) | https://support.google.com/googleplay/android-developer/answer/10964491 |
| Permissions & APIs that access sensitive info | https://support.google.com/googleplay/android-developer/answer/16558241 |
| User Data | https://support.google.com/googleplay/android-developer/answer/10144311 |
| Jan 2026 Play newsletter (autonomous-action ban effective **2026-01-28**) | https://developer.android.com/newsletter/play-monthly/2026/content/january |
| Jul 2026 policy update (User Data rules apply to third-party AI integrations) | https://support.google.com/googleplay/android-developer/answer/17134731 |
| Oct 2026 policy update (AppFunctions, isAccessibilityTool summary clarified, Android 17 location button) | https://support.google.com/googleplay/android-developer/answer/18100766 |
| Package visibility / QUERY_ALL_PACKAGES | https://support.google.com/googleplay/android-developer/answer/10158779 |
| SMS & Call Log | https://support.google.com/googleplay/android-developer/answer/10208820 |
| Location | https://support.google.com/googleplay/android-developer/answer/9799150 |
| Foreground service declaration | https://support.google.com/googleplay/android-developer/answer/13392821 |
| FGS background-start restrictions | https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start |
| Android 15 behaviour changes | https://developer.android.com/about/versions/15/behavior-changes-15 |
| Data safety | https://support.google.com/googleplay/android-developer/answer/10787469 |
| AI-Generated Content | https://support.google.com/googleplay/android-developer/answer/13985936 |
| Financial Services | https://support.google.com/googleplay/android-developer/answer/9876821 |
| Financial features declaration | https://support.google.com/googleplay/android-developer/answer/13849271 |
| Deceptive Behavior | https://support.google.com/googleplay/android-developer/answer/9888077 |
| Health Content & Services | https://support.google.com/googleplay/android-developer/answer/16679511 |
| Health apps declaration | https://support.google.com/googleplay/android-developer/answer/14738291 |
| Families | https://support.google.com/googleplay/android-developer/answer/9893335 |
| Device and Network Abuse | https://support.google.com/googleplay/android-developer/answer/9888379 |
| Impersonation | https://support.google.com/googleplay/android-developer/answer/9888374 |
| Misrepresentation | https://support.google.com/googleplay/android-developer/answer/9888689 |
| isMonitoringTool / monitoring apps | https://support.google.com/googleplay/android-developer/answer/12955211 |
| Target API level | https://support.google.com/googleplay/android-developer/answer/11926878 |

The quotes below are verbatim from WebFetch extracts of these pages. Small wording differences from the live text are possible.

---

## 1. Verdicts per policy area

### 1.1 Accessibility API: the LLM agent acts in other apps — **BLOCKER → fixed (guide mode, see Status)**

**Policy (10964491 / 16558241):**

> "Any use of the Accessibility API that enables an app to autonomously initiate, plan, and execute actions or decisions" is strictly prohibited.

> "This does not prohibit deterministic, rule-based automation, where behavior follows a static, human-defined script."

> "Verified accessibility tools, identified by the isAccessibilityTool="true" flag, are exempt from this prohibition."

On who is not an accessibility tool:

> "Other examples of apps that are not accessibility tools are: antivirus software, automation tools, assistants, monitoring apps, cleaners, password managers, and launchers."

This has been in effect since **2026-01-28**.

**Evidence:**
- `res/xml/lock_service.xml:7-14`:
  - `canPerformGestures="true"`, `canRetrieveWindowContent="true"`, `canTakeScreenshot="true"`, `flagRetrieveInteractiveWindows`.
  - **No `android:isAccessibilityTool`**, so it defaults to false. This is correct, because the app is a launcher/assistant and cannot claim the flag.
- `LockService.kt:87-88` exposes `AndroidExecutor` to the agent.
- `data/agent/AgentRunner.kt:136`: the LLM receives a `Goal` and the screen, then plans and issues taps, types and swipes (`SafetyPolicy.kt` `AgentAction.Tap/Type/Swipe/OpenApp/Plan`).
- `data/agent/PopupGuard.kt:3-15` auto-dismisses dialogs without a per-step user action.
- `data/ai/LauncherTools.kt:132-167` performs single on-screen actions chosen by the model.

This is exactly the prohibited "LLM plans and executes through accessibility" pattern. The confirmations for risky steps (`AgentSection.kt:76`) do not change the classification.

**Fix (keeps the feature): add two product flavors.**
- **`play` flavor.** The accessibility service keeps these uses:
  1. **Double-tap lock** (`GLOBAL_ACTION_LOCK_SCREEN`). This is a deterministic user gesture and is allowed with disclosure and declaration.
  2. **Guide mode as the agent's only accessibility mode.** It reads the screen, draws the pointer, and **the user taps** (`AgentSettings.guide`, `AgentSection.kt:100`). The AI suggests; the human executes. Reading window content for the user-requested explanation needs disclosure and declaration. NV: Google has not stated outright that "AI suggests and the user taps" is outside "autonomously … execute". The wording targets execution, so this is the most defensible reading.
  3. **Deterministic, human-defined scripts.** This covers "Watch me once" recorded skills (see §5) that replay a fixed, user-recorded step list with no model planning. The policy explicitly allows this.
  4. **Agentic tasks done without accessibility.** Direct intents and APIs that already exist:
     - `DirectActions.kt`, `IntentTools.kt` (ACTION_SEND/SENDTO for messages, CalendarContract inserts, AlarmClock, dialer).
     - Android **AppFunctions** where target apps expose them. The Oct 2026 policy covers AppFunctions; Andy would be a caller, so it should not deceive the functions (deadline 2027-04-14).
     These cover "message Sara on WhatsApp that I'm late" through a share or prefilled-send intent that the user confirms in WhatsApp.
- **`full` flavor (GitHub/website APK only).** It keeps today's autonomous executor (`AgentRunner`, `PopupGuard`, model-driven `ScreenContext.act`) unchanged.
- **Code shape.**
  - Gate the call sites behind `BuildConfig.AGENT_AUTONOMOUS`.
  - In `play`, `AgentRunner` returns `AgentAction` plans to the Guide overlay instead of the executor. `PopupGuard` is skipped.
  - `LauncherTools` screen-actions become "point at it" in `play`.
- **Listing text** for the `play` flavor must not advertise "operates apps for you". Required by Misrepresentation 9888689.

### 1.2 Accessibility used to get around the background-microphone restriction — **BLOCKER → fixed (see Status)**

**Policy (16558241):** the API must not be used to work "around Android built-in platform security controls, privacy controls and notifications".

Android rule (restrictions-bg-start, Android 15 changes):

> "BOOT_COMPLETED receivers are not allowed to launch … microphone"

A background-started microphone FGS throws `SecurityException` unless an exemption applies.

**Evidence:**
- `LockService.kt:31-33` starts the microphone FGS from `onServiceConnected` with the comment "a bound accessibility service may start a microphone FGS from the background (Android 14+ refuses it from BOOT_COMPLETED)".
- `data/voice/BootReceiver.kt:13-24, 53, 65` (`BootStart.VIA_ACCESSIBILITY`).

The accessibility service is being used purely as an FGS/while-in-use exemption. That is not its declared purpose.

**Fix (keeps hands-free after reboot):**
- **`play` flavor:** take the `ASK_TAP` path on Android 11+ (`BootReceiver.offerStart`, already implemented). A notification tap is a listed exemption.
- **Better, in both flavors:** implement a `VoiceInteractionService` and let the user pick ARC/Andy as the **default digital assistant**. The docs list "an app which provides the VoiceInteractionService" as a while-in-use exemption, which makes it the legitimate route to an always-on wake word.
  - Add the service, `RoleManager.ROLE_ASSISTANT` onboarding and a disclosure.
  - Being the default Assistant handler also opens the SMS/Call Log "Default Assistant handler" use case later, if ever needed.
- **`full` flavor:** may keep `VIA_ACCESSIBILITY`.

### 1.3 Accessibility: disclosure, consent and declaration — **Needs change**

**Policy (10964491):** the disclosure:

> "Must be displayed in the normal usage of the app and not require the user to navigate through a menu or settings"

> "Must require affirmative user action for consent"

> "Cannot be included with other disclosures pertaining to personal or sensitive data collection."

> "In-app prominent disclosure cannot be substituted with AccessibilityService_description"

16558241 adds: "The use of the Accessibility API must be documented in the Google Play listing."

**Evidence:**
- `ui/agent/AgentSection.kt:66-89` has a good "BEFORE YOU TURN IT ON" card with affirmative "TURN ON". However, it:
  1. bundles the accessibility disclosure with the AI-provider data disclosure (screen text and screenshots sent to the provider), which the policy forbids combining;
  2. is reached only through AI & Muse settings;
  3. sets `enabled=true` **before** the user has enabled the service (`AgentSection.kt:83`). That is acceptable, but the disclosure must also appear on every other path into accessibility settings.
- **Double-tap lock:** I found no disclosure screen before the user is sent to Accessibility settings for the lock feature. NV: the entry point was not located in the files read.
- `strings.xml:3`: the service description is good, but it does not count as the disclosure.

**Fix:**
- Build one **dedicated Accessibility disclosure dialog** (`AccessibilityDisclosure.kt`) shown immediately before *every* `ACTION_ACCESSIBILITY_SETTINGS` launch (`AgentSection.kt:86,97` and the double-tap-lock entry).
  - It must have "Agree and open settings" and "No thanks" buttons.
  - It must be separate from the AI data card.
- Show the AI data disclosure as its own second step.
- Make the `play` description string match the `play` capabilities (see wording in §3).
- Document accessibility use in the store listing.
- Submit the Permission Declaration Form with a video showing: app open, the disclosure, accept, decline and re-trigger, and the core feature.

### 1.4 Accessibility: agent may answer permission and install prompts — **Needs change**

**Policy (16558241):** "Don't change user settings without permission, bypass privacy controls…"

**Evidence:**
- `SafetyPolicy.kt:406` returns `Verdict.Confirm` (not `Block`) for permission and installer dialogs (`SafetyPolicy.kt:175-177`).
- `settingsPackages` (`SafetyPolicy.kt:172`) are only confirm-gated.

**Fix (both flavors):**
- Make runtime-permission dialogs, package installer, Settings > Accessibility / Special app access / Device admin, and the role picker **TakeOver-only**: the user taps, and Andy points (Guide).
- The capability stays; only the final tap moves to the human.

### 1.5 AI-Generated Content — **BLOCKER** (small fix)

**Policy (13985936):** it applies to "Text-to-text conversational generative AI chatbots, in which interacting with the chatbot is a central feature". Apps "must contain in-app user reporting or flagging features" that "allow users to report or flag offensive content to developers without needing to exit the app."

**Evidence:**
- No report or flag control exists anywhere. A grep for `report|flag|feedback` found nothing relevant.
- Andy's chat and spoken replies are central (`ui/muse/MuseOverlay.kt`, `MuseLive.kt`). Image explanations come from `data/vision/CameraExplainer.kt`.

**Fix:**
- Add a long-press "Report this answer" action on every Andy reply bubble, with the same entry in the spoken-reply controls.
- It opens a small in-app sheet with a category (offensive, dangerous, wrong, other) and an optional note.
- It sends to a developer endpoint, or composes an email with `ACTION_SENDTO`. Either way, the user reports without leaving the app.
- Include only the flagged turn, and state that.
- Add a system-prompt guardrail against restricted content. NV: check current `Muse.kt` prompts.

### 1.6 User Data, privacy policy and third-party AI — **Needs change**

**Policy (10144311; Jul 2026 update):**

> "These requirements also apply to third-party AI integrations… you remain responsible for ensuring compliance with this policy, including limited use, disclosure and consent."

A privacy policy link is required both in the Play listing and inside the app.

**Evidence:**
- There is **no in-app privacy policy link**. A grep for "privacy policy" returns nothing.
- Data sent to the user-chosen AI provider:
  - typed and spoken text;
  - current screen text (`ScreenContext.kt:31-60`, only when the agent is on);
  - screenshots (`AndroidExecutor.kt:288`, screenshot fallback);
  - notifications (`LauncherTools.kt:366`, off by default, `AiConfig.kt:62` `never_notif=true` — good);
  - calendar events (`LauncherTools.kt:378-397`);
  - photos (`CameraExplainer.kt:332`);
  - remembered facts.
- Good practice already in place:
  - `AiSettingsScreen.kt:121` ("Nothing is sent anywhere until you connect one");
  - one-time-code redaction;
  - the password-field filter;
  - backup exclusions (`backup_rules.xml`, `data_extraction_rules.xml`).

**Fix:**
- Publish a privacy policy and link it from Settings, the AI setup screen and onboarding.
- Add a one-time **AI data disclosure** when the user first connects a provider. Proposed wording is in §3.
- Add a calendar disclosure the first time Andy reads the calendar for the AI. NV: whether `READ_CALENDAR` grant screens explain AI use.

### 1.7 Misleading claim: "Audio never leaves your phone" — **Needs change**

**Policy (9888077):** "We don't allow apps that contain false or misleading information or claims."

**Evidence:**
- `ui/voice/VoiceSettings.kt:212` says "Audio never leaves your phone".
- `data/voice/VoiceService.kt:317` says "Audio stays on your phone".
- But `data/ai/Muse.kt:296-301` falls back to `SpeechRecognizer.createSpeechRecognizer()` when on-device recognition is unavailable. That is the system recogniser, typically Google's, and it **may send audio to its own servers**.
- `EXTRA_PREFER_OFFLINE` (`Muse.kt:284`) is a hint, not a guarantee.

**Fix (keeps both paths):**
- Make the wording conditional: when `isOnDeviceRecognitionAvailable` is true, keep the claim; otherwise say "Speech is turned into text by your phone's speech service (\<engine name\>), which may use the internet."
- Alternatively, add a toggle "Only on-device speech recognition" that refuses the online fallback.

### 1.8 Notification Listener — **Compliant**, with a disclosure tweak

No dedicated Play policy exists for `NotificationListenerService` (NV). The general User Data disclosure rules apply.

**Evidence:**
- `data/NotificationHub.kt:106` (`ArcNotificationService`) reads title and text for badges and the feed.
- Sending notification text to the AI is off by default (`AiConfig.kt:62`).
- The Onboarding chip "◈ SHOW NOTIFICATION BADGES" (`Onboarding.kt:228`) opens system settings with no description of what is read.

**Fix:** show one line before opening settings: "ARC reads your notifications to show unread badges and your feed. They stay on this phone unless you turn on 'Let Andy read my notifications'."

### 1.9 Location — **Compliant** (foreground only), minor change

**Policy (9799150):** foreground access only while the app is visible. Background access needs a declaration. Use the minimum scope.

**Evidence:**
- Manifest lines 21-22 request FINE+COARSE location. There is no `ACCESS_BACKGROUND_LOCATION`.
- `data/emergency/EmergencyDevices.kt:131-169` takes a one-shot `getCurrentLocation`.
- Nearby help shows a notice before the request (`ui/learn/LocalTabs.kt:269`).
- Coordinates go to Overpass, Open-Meteo, Aladhan and Wikipedia, rounded to 2–4 decimals (`NearbySources.kt:65-79`).
- The manifest comment (line 20) says location is for emergency SMS only. It is also used for Nearby, local news (`LocalTabs.kt:120-131`) and weather.

**Fix:**
- Correct the manifest comment.
- Add the same "used only when you tap, once" line to the news "near me" path.
- Prefer COARSE for news and weather, and FINE only for emergency SMS and nearby help.
- Plan for the **Android 17 location button**, mandatory for API 37 targets from 2027-01-27 (Oct 2026 update).

### 1.10 Microphone foreground service — **Needs change** (declaration only)

**Policy (13392821):** declare every FGS type with a description, the impact if the task is deferred, and a video. For the microphone type, the "Background Audio Access" use case covers "voice commands for virtual assistant without saving". The video must "Show the user initiate the microphone actively recording audio or receiving voice commands."

**Evidence:**
- Manifest lines 15 and 140-143 declare `foregroundServiceType="microphone"`.
- `VoiceService.kt:116` uses `FOREGROUND_SERVICE_TYPE_MICROPHONE`.
- There is a persistent notification (`VoiceService.kt:310-317`).

**Fix:**
- Complete the FGS declaration (text in §2).
- Remove the accessibility start route in `play` (§1.2).
- Make sure the notification has a "Stop listening" action. NV.

### 1.11 QUERY_ALL_PACKAGES / package visibility — **Compliant**

**Evidence:** not requested. Targeted `<queries>` are used (manifest lines 30-51: LAUNCHER, HOME, widgets, RecognitionService, TTS).

**Note:** if the planned features need full visibility (icon packs, layout import, usage coach), add targeted `<queries>` intents first. Icon packs use `org.adw.launcher.THEMES` / `com.novalauncher.THEME`. Only claim QUERY_ALL_PACKAGES with the declaration if "launch, search, or interoperate" is the core purpose. That is arguable for a launcher, but an explicit launcher exemption is NV.

### 1.12 SMS / Call Log — **Compliant**

**Evidence:**
- No SMS or Call Log permissions.
- Emergency SMS uses a draft intent that the user sends (`ui/emergency/EmergencyHost.kt:118`).
- Calls use `ACTION_DIAL` only (`EmergencyContacts.kt:43`, `IntentTools.kt:149-150`).

### 1.13 Other permissions — **Compliant** (runtime requested on user tap)

| Permission | Evidence |
|---|---|
| `ACTIVITY_RECOGNITION` | `RetroScreen.kt:395` |
| `READ_CALENDAR` | `HudWidgets.kt:269`, `DotMatrixScreen.kt:502` |
| `WRITE_CALENDAR` | `DirectActions.kt:242-248` |
| `RECORD_AUDIO` | `VoiceSettings.kt:111`, `MuseOverlay.kt:81` |
| `POST_NOTIFICATIONS` | runtime request |
| `REQUEST_DELETE_PACKAGES` | system uninstall dialog, user-initiated |
| `SET_ALARM`, `SET_WALLPAPER`, `EXPAND_STATUS_BAR`, `VIBRATE`, `RECEIVE_BOOT_COMPLETED` | normal permissions |

`data/voice/VoiceTestReceiver.kt` is exported and guarded by `android.permission.DUMP` (manifest lines 91-98). That is acceptable, but move it to the `debug` source set so the `play` build has no hidden or undocumented entry point (9888077: no "hidden, dormant, or undocumented features").

### 1.14 Device and Network Abuse: downloaded content and native code — **Compliant** (one NV)

**Policy (9888379):**

> "an app may not download executable code (such as dex, JAR, .so files) from a source other than Google Play"

> "This restriction does not apply to code that runs in a virtual machine or an interpreter," e.g. "JavaScript in a webview or browser"

**Evidence:**
- The Vosk model (alphacephei.com) is model data, downloaded on tap (`VoiceSettings.kt:173-176`).
- Kiwix ZIM packs are content archives (`data/learn/Kiwix.kt:24-77`; "Nothing downloads by default").
- sherpa-onnx and Vosk native `.so` files are **bundled in the APK** (`build.gradle.kts:89-92`).
- No `DexClassLoader` or `System.load` calls were found.

**NV (`ui/zim/*` not reviewed):**
- If the ZIM WebView enables JavaScript, ZIM content is untrusted.
- Do **not** add `addJavascriptInterface`.
- Keep `allowFileAccess=false`.
- Keep the `andy-zim.invalid` request interception, so pages cannot reach the network or app files.

### 1.15 Unauthorised API use: Markets data sources — **Needs change**

**Policy (9888379):** no apps that "access in an unauthorized manner … APIs or services".

**Evidence:**
- `data/markets/MarketsSources.kt:151-152` calls `query1/query2.finance.yahoo.com` (unofficial, unlicensed endpoint).
- `MarketsSources.kt:29` notes an attribution requirement for ExchangeRate-API.

**Fix:**
- Keep Brent crude, but source it from a licensed or free-terms API, or make the Yahoo source a user-enabled option off by default in `play`. NV: Yahoo terms.
- Make sure the ExchangeRate-API attribution link is visible.

### 1.16 Financial info: gold, FX and crypto prices — **Compliant**

**Evidence:**
- `MarketsModels.kt:179`: "Indicative — may be delayed; not shop prices or financial advice."
- The disclaimer is shown on the card (`MarketsCard.kt:166,230`) and spoken.
- The card is opt-in (`LearnHub.kt:682`).
- Nothing is traded or advised.

**Declarations:** Financial features declaration: "My app doesn't provide any financial features". NV: Google does not say whether price display counts.

### 1.17 Health: first-aid guide and emergency mode — **Compliant**, declarations needed

**Evidence:**
- Disclaimer "Not a substitute for emergency services — call …" (`ui/emergency/EmergencyUi.kt:88-91`), shown on the guide and home (`GuideScreen.kt:61`, `EmergencyHome.kt:184`).
- Guide content is bundled (`assets/emergency/guide_*.txt`).
- Calling uses `ACTION_DIAL`.

**Fix:**
- Complete the Health apps declaration (first-aid information; no medical device).
- Add a store-description line: "ARC is not a medical device and does not diagnose, treat, cure, or prevent any medical condition."
- Cite the guide's source (for example IFRC or Red Cross guidance). NV: the source of the bundled text was not verified.
- Do not claim emergency mode "calls for help automatically".

### 1.18 Families — **Compliant today** (no kids mode)

If a kids mode or "family helper" is marketed to children, the Families policy applies (mixed audience):
- a neutral age screen;
- no location permission for child-only apps;
- no conversational AI chat targeted at children without restricted-content controls.

See §5.

### 1.19 Impersonation and deception — **Compliant**, with a listing caution

- The app label is "Andy" (manifest line 61). Make sure the name, icon and voice do not imply affiliation with Google Assistant or any provider.
- Provider names (Anthropic, OpenAI, OpenCode) appear only as user choices. That is acceptable.
- The agent overlay pointer shows every step (`AgentOverlay.kt:48`). Keep it visible in Guide mode so actions are never hidden.

### 1.20 Target API and other platform items — **Compliant** / NV

- targetSdk 36 meets "Starting August 31, 2026: New apps and app updates must target Android 16 (API level 36)" (11926878).
- Android developer verification (register apps by 2026-09-30, Jul 2026 update): **NV** for this developer account.
- The cleartext `base-config` (`network_security_config.xml:18`) is not a policy violation and is justified in-file. Keep it.
- The GPL-3.0 espeak-ng code is inside the APK (`build.gradle.kts:90`). This is a licence-compliance item, not a Play policy item: GPL obligations such as offering source. **NV** by counsel.

---

## 2. Play Console declarations and Data safety answers (current app, guide mode)

### Declarations

| Item | Answer |
|---|---|
| **Accessibility API (Permission Declaration Form)** | Not an accessibility tool (no `isAccessibilityTool`). Text below. |
| **Foreground service: microphone** | Text below. |
| **Financial features** | "My app doesn't provide any financial features." The Markets card shows indicative gold, FX and crypto prices with a "not financial advice" note; nothing is traded, lent or advised. |
| **Health apps** | Category: first-aid / emergency information (bundled guide, emergency mode that opens the dialer and an SMS draft the user sends). Not a medical device, no diagnosis, no health data collected, no Health Connect. |
| **Target audience** | 18+ (recommended) or 13+. Not under 13: open-ended AI chat. |
| **Content rating (IARC)** | Category "Utility / productivity". User-generated content: no sharing between users. AI chat with a generative model: **yes** (answers come from the provider the user connects; in-app "Report this answer" exists). Violence / sex / drugs / gambling: none in app content. Shares location: no (location goes only to weather/places services on tap). Digital purchases: none. |
| **News app** | No (headlines are a secondary Learn feature). |
| **Ads** | No ads. |
| **Government / financial / health apps** | No. |
| **isMonitoringTool** | Not a monitoring app. |
| **Background location, QUERY_ALL_PACKAGES, SMS, Call Log, exact alarms, photo/video permissions** | Not used. (`READ_CONTACTS` and `CALL_PHONE` are used, on device only; see Data safety.) |
| **Privacy policy URL** | `PRIVACY_POLICY_URL` (owner hosts it; in-app page at Settings › Privacy › Privacy policy). |

**Accessibility declaration text (paste into the form):**

> AI Andy is a home-screen launcher with a voice assistant. It is not an accessibility tool. It uses the
> AccessibilityService API only after the user turns it on, after an in-app prominent disclosure, for three
> user-initiated features:
> 1. Double-tap lock: double-tapping empty space on the home screen locks the phone (GLOBAL_ACTION_LOCK_SCREEN).
> 2. Screen help when the user asks: when the user asks Andy "what is this?" or "show me how to …", the service reads
>    the text and buttons of the app in front so Andy can explain the screen or point at the next step with an
>    on-screen pointer. The user performs every tap, typing and scroll themselves. Andy does not autonomously plan or
>    perform actions in other apps. Tasks that need no screen interaction (calendar events, alarms, timers, message
>    drafts, opening an app, web search, directions) use standard Android intents and APIs instead.
> 3. Voice mouse: after the user says "mouse on", each spoken command moves an on-screen pointer, and a click happens
>    only when the user says "click": one spoken command, one action, like Voice Access.
> The service never reads password fields or banking/payment apps, ignores events outside a user session, and does
> not collect data in the background. Screen text is sent to the AI provider the user configured only for the request
> they made, after a separate AI-data consent.

**Demo video script (≤ 2 min, screen recording on a phone):**
1. Open AI Andy (home screen). Settings › AI & Andy › What Andy can do › turn on Screen help.
2. The accessibility prominent disclosure appears. Tap **No thanks**: nothing changes, the service stays off.
3. Turn on Screen help again: the disclosure re-appears. Tap **Agree & open settings**, enable "AI Andy (double-tap lock
   & screen help)" in Android Settings › Accessibility, return.
4. Guide mode: open YouTube, hold the orb and say "show me how to turn on dark mode". Andy's pointer moves to the profile
   button and says "Tap your profile". **The user taps it.** Repeat for Settings › General › Appearance › Dark. Show that
   nothing moves until the user taps.
5. "What is this?" on any screen: Andy explains, the pointer moves to each part; no taps.
6. Voice mouse: say "mouse on", "move to Search", "click" (one click), "mouse off".
7. Double-tap empty home space: the phone locks.
8. Settings › Privacy › Privacy & data shows accessibility status and a link to turn it off.

**Foreground service (microphone) declaration:**
- Use case: "Background audio access: voice commands for a virtual assistant without saving".
- Description: "Hands-free 'Hey Andy': while the user has turned on a wake-word mode, an on-device model listens for the
  wake phrase. Audio is not stored or sent; after the wake phrase, speech is converted to text and only the text goes
  to the user's AI provider. A persistent notification shows listening and has Pause and Turn off. The service is
  started only from the foreground (opening AI Andy, settings, or tapping the notification after a reboot)."
- Impact if deferred or interrupted: "Voice commands spoken by the user are missed; the assistant cannot respond hands-free."
- Video: Voice settings › choose "Wake word on home" › allow microphone › the notification appears › say "Hey Andy, what
  time is it?" › Andy answers › tap **Turn off** in the notification.

### Data safety (conservative)

Data is "collected" when it leaves the device. Everything below goes only to the AI provider (or, for location, the
weather / places services) the user chose, for the request they made. It is **not shared** (user-initiated transfer to a
service the user selected). AI Andy has no server, no analytics SDK and no ads. All fixed endpoints use https.

| Data type | Collected? | Shared? | Purpose | Optional? | Processed ephemerally? |
|---|---|---|---|---|---|
| Messages › Other in-app messages (what the user types or says to Andy, as text) | Yes | No | App functionality | Yes (AI is opt-in) | Yes, by AI Andy (provider terms apply) |
| Personal info › Other (facts the user asks Andy to remember, sent as context) | Yes | No | App functionality, personalisation | Yes | Yes |
| App activity › Other user-generated content (screen text for screen help / guide mode; text of articles the user asks to summarise) | Yes | No | App functionality | Yes | Yes |
| Photos (camera "What am I looking at?"; screenshot only if the screenshot fallback is on) | Yes | No | App functionality | Yes | Yes |
| Calendar events (when the user asks about their schedule) | Yes | No | App functionality | Yes | Yes |
| Messages › Emails / SMS / Other (notification text, off by default; "Let Andy read my notifications") | Yes | No | App functionality | Yes | Yes |
| Audio › Voice or sound recordings | No by default (wake word and on-device speech recognition). If the phone lacks on-device recognition, the system speech service may process audio; declare **Yes, optional, ephemeral** to be safe. | No | App functionality | Yes | Yes |
| Location › Approximate / Precise (rounded coordinates to weather, prayer-time, places and news services on tap; emergency SMS draft) | Yes | No | App functionality | Yes | Yes |
| Contacts (contacts on the arc, "call <name>") | **No**: accessed on the device only, never transmitted | No | (App functionality, on device) | Yes (asked in context) | n/a |
| App info and performance, Device or other IDs, Installed apps, Financial info, Health info, Web history | No | | | | |

**Contacts and calls (added 2026-12-25).** `READ_CONTACTS` and `CALL_PHONE` are declared, each with a manifest comment,
and each asked in context after a one-line explainer (`ConsentKind.CONTACTS` on the first tap of the dial's phone wedge;
`ConsentKind.CALL_PHONE` only when the user turns on "Call directly from the arc" in AI & Andy › What Andy can do, which
is off by default). A contact tap, the long-press Call and the voice "call <name>" open the dialer with the number
filled in (`ACTION_DIAL`, no permission) unless that switch is on and the permission granted (`CallPlanner.route`). Play's Data safety form counts data as collected only when it leaves
the device, so Contacts is **not collected and not shared**: names, favourites, thumbnails and numbers are read by
`data/contacts/ContactsRepository.kt` on IO, shown on the arc and dropped when the permission is revoked; the only thing
stored is the last number used per contact (`arc_contacts.xml`, excluded from backup and device transfer).
`CALL_PHONE` is not in the SMS / Call Log restricted group and needs no declaration form; refusing it leaves the switch
off and every path on `ACTION_DIAL`; a tap never prompts. Message is an `ACTION_SENDTO smsto:` draft (no
SMS permission), WhatsApp is a `wa.me` link opened in WhatsApp (package visibility: two `<package>` queries), video call
uses the contact's own video data row, Open contact is `ACTION_VIEW` on the lookup URI. Star / unstar is not offered
(it would need `WRITE_CONTACTS`). `android.hardware.telephony` is declared `required="false"` so tablets are not filtered.

AI check (done 2026-12-25): no contact data reaches a model. `LauncherTools` / `IntentTools` have no tool that reads
contacts (only `add_contact`, which opens the system "new contact" screen prefilled with what the user said, and
`call_number` / `start_message`, which take a number or name the user spoke); `MainViewModel.arcApps` is empty in Contacts
mode, so `homeScreenApps()` never lists contacts; the screen reader replaces AI Andy's own screen with a fixed line
(`ScreenContext.describe`, `ScreenReader` own-package rule), so the contacts arc is never described to the AI. The
"call <name>" voice command is rule-parsed (`InstantCommands.callName`) and resolved on the device (`VoiceCall`) before
the Muse would see the words: no model call, nothing added to the chat history. Tests: `unit/ContactsTest.kt`,
`ui/ContactsArcTest.kt`.

Features with no off-device data: scam guard (on-device checks; counts and hashes only, on the phone), privacy
dashboard (local counters), "Report this answer" (stored on the phone; an email draft only if the user sends it, which
then goes through their own mail app), palettes and themes, the launcher itself.

Other answers:
- Encrypted in transit: **Yes** (the only cleartext path is the user's own LAN model, keyless).
- Users can request deletion: **Yes**, in app: AI & Andy › Privacy › Memory (forget all), keys cleared in Advanced,
  report history clear, Privacy & data › clear. Nothing is stored on a server.
- Independent security review: No.

## 3. Prominent-disclosure screens

| # | Screen | Exists? | Required change |
|---|---|---|---|
| D1 | Accessibility (lock + Guide + skills), before **every** jump to Accessibility settings | Partly (`AgentSection.kt:66-89`, bundled with AI data, agent path only) | A separate dialog, used by all paths |
| D2 | AI provider data, the first time a provider is connected | Partly (`AiSettingsScreen.kt:121, 200-211` as body text, no consent tap) | A consent dialog |
| D3 | Notification access | No (`Onboarding.kt:228`, `SignalsOverlay.kt:121`, `Panels.kt:320`) | One-line explainer and "Continue" |
| D4 | Microphone / hands-free | Yes (`VoiceSettings.kt:173, 208-212`) | Fix the "never leaves" claim (§1.7) |
| D5 | Location | Yes for Nearby (`LocalTabs.kt:269`); news path NV | Add to news and weather |
| D6 | Calendar sent to AI | No | One-time notice |
| D7 | AI reply reporting | No | Add (§1.5) |

**Suggested wording.**

**D1, Accessibility:** (shipped version: `ui/consent/Consent.kt` `AccessibilityDisclosure`, consent v2, guide mode)
- Title: "Allow ARC's accessibility service?"
- Body: "ARC uses Android's accessibility service to:
  - lock your phone when you double-tap the home screen;
  - when you ask Andy for help with the app in front, read the text and buttons on that screen so Andy can point to the next step (you do the tapping);
  - replay steps you recorded yourself.

  ARC does not use it to collect data in the background, and never reads password fields or the apps on your never-touch list. You can turn it off at any time in Settings > Accessibility."
- Buttons: [No thanks] [Agree & open settings]

The `full` flavor adds: "…and, with Andy Agent on, tap, type and scroll for tasks you ask for."

**D2, AI data:**
- Title: "Send your requests to \<Provider\>?"
- Body: "To answer you, ARC sends what you type or say (as text) to \<Provider\> using your key. Depending on what you turn on, it can also send:
  - the text on your screen and, if needed, a screenshot (Guide/Agent);
  - photos you ask about;
  - your calendar events;
  - your notifications (off by default).

  \<Provider\>'s privacy policy applies to that data. ARC itself keeps nothing on a server."
- Buttons: [Cancel] [I agree]
- Link: Privacy policy

**D3, Notifications:** "ARC reads your notifications to show unread badges and your notification feed. They stay on this phone and are only sent to your AI if you turn on 'Let Andy read my notifications'." [Not now] [Continue]

**D4, voice (conditional):** "Wake word and, on this phone, speech-to-text run on-device; only the recognised text goes to your AI." Fallback version: "Your phone's speech service (\<engine\>) turns speech into text and may use the internet."

**D6, calendar:** "To answer questions about your schedule, Andy sends the titles and times of your next 24 hours of events to \<Provider\>." [Not now] [Allow]

---

## 4. Prioritised fix list

### Blockers

1. **Split the agent into flavors** (§1.1).
   - `play`: Guide mode, deterministic recorded skills, and intent/AppFunctions direct actions. No LLM-executed taps or auto-dismiss.
   - `full` (non-Play): unchanged autonomous agent.
   - Implementation:
     - Add `productFlavors { play; full }` and `BuildConfig.AGENT_AUTONOMOUS`.
     - In `play`, route `AgentRunner` actions to the Guide overlay.
     - In `play`, disable `PopupGuard` and the tap/type tools in `LauncherTools.kt:132-167`.
     - Adjust `strings.xml:3` per flavor.
2. **Stop using accessibility as the microphone-FGS boot exemption** (§1.2).
   - `play`: `BootReceiver.decide` returns `ASK_TAP`, and `LockService.onServiceConnected` does not start voice.
   - Add a `VoiceInteractionService` with the default-assistant role request for a compliant always-on wake word (both flavors).
3. **Add in-app "Report this answer"** for AI replies (§1.5).

### Needs change (before submission)

4. Add the dedicated accessibility disclosure dialog D1 on every accessibility-settings entry point, separate from the AI data disclosure (§1.3).
5. Add a privacy policy URL in the listing and in the app, plus the D2 AI data consent (§1.6).
6. Fix the "Audio never leaves your phone" wording, or add an "on-device only" toggle (§1.7).
7. Make permission, installer, accessibility-settings and role dialogs TakeOver-only for the agent (§1.4).
8. Add the notification-access explainer D3 and the calendar notice D6.
9. Replace the Yahoo Finance endpoint, or make it opt-in; keep the ExchangeRate-API attribution visible (§1.15).
10. Move `VoiceTestReceiver` to the `debug` source set.
11. Location: COARSE for news and weather; disclosure on the news path; correct the manifest comment (§1.9).
12. Play Console work: Accessibility declaration and video, microphone FGS declaration and video, Health, Financial (none), Data safety (§2), content rating.
13. Store listing: describe accessibility use and "not a medical device"; no "operates any app for you" claim in `play`.
14. NV items:
    - ZIM WebView JS settings (no JS bridge);
    - first-aid content source;
    - GPL-3.0 espeak-ng obligations;
    - the developer-verification registration.

---

## 5. Guardrails for planned features

| Feature | Guardrails (feature kept) |
|---|---|
| **Scam guard** (notification + screen + call screening, no SMS permissions) | **Notifications:** use the existing listener. Analyse on-device first. Send to the AI only with D3 consent, which is off by default.<br>**Screen:** not in the background through accessibility in `play`. A user-invoked "Is this a scam?" check on the current screen (Guide-style read) is fine with D1. Continuous accessibility monitoring is a monitoring use and is NV/risky: keep it in `full` only.<br>**Calls:** `CallScreeningService` holding `ROLE_CALL_SCREENING`. Request it with `RoleManager` after a disclosure ("ARC checks incoming numbers against scam lists to warn you; numbers stay on this phone unless …"). No `READ_CALL_LOG` and no SMS permissions are needed. Adding `READ_CALL_LOG` later requires the "Caller ID, spam detection" exception and declaration (10208820). Do not auto-block without a user setting. Show what was blocked. |
| **"AI off" mode** | Strengthens compliance. When on: no network calls to AI providers, Guide/Agent disabled, and the Data safety story becomes "not collected" for those types. Show its state in the privacy dashboard. Make sure the wake word does not route to the cloud. |
| **Battery / screen-time coach** (usage access) | `PACKAGE_USAGE_STATS` via `Settings.ACTION_USAGE_ACCESS_SETTINGS`. A prominent disclosure is required first ("ARC reads which apps you used and for how long, on this phone, to show your screen-time and battery tips"). Keep the data on-device. If summaries go to the AI, add a separate opt-in and a Data safety "App activity: app interactions" entry. Usage inventory must never be used for ads or analytics. No specific Play declaration found (NV). |
| **Privacy dashboard** | Recommended. List each permission and access (accessibility, notifications, usage, mic, location, calendar) with "what we read / where it goes / turn off", plus a log of the last N AI requests (what categories were sent). This doubles as the D-screens' "re-trigger" path required in the accessibility video. |
| **Layout import** | Import only data (JSON). Never code, scripts or dex. Validate the schema. Do not let imports enable permissions or toggles silently (for example agent on, or notifications to the AI). Show a diff and require confirmation. Use the SAF picker (`BackupControls.kt:36`). |
| **Icon packs** | Discover them with a targeted `<queries>` intent (`org.adw.launcher.THEMES` and similar), not QUERY_ALL_PACKAGES. Load resources through `createPackageContext` without `CONTEXT_INCLUDE_CODE`, so no foreign code is loaded (Device & Network Abuse). Do not bundle third-party icon packs without a licence (IP policy). |
| **Simple mode + family helper** (remote help) | Remote viewing or control of another person's phone is monitoring or stalkerware territory.<br>1. **Consent on the helped device**: an explicit, per-session accept by the person using the phone, with a persistent on-screen indicator and notification while a session is active, and one-tap end.<br>2. **No covert mode**. If any monitoring persists outside sessions, set the `isMonitoringTool` meta-data and follow 12955211 (allowed only for parent→child or enterprise).<br>3. Remote control must not use accessibility to execute the helper's taps autonomously in `play`. Use screen share with the pointer guide (the helper points, the user taps) or MediaProjection with a consent prompt. Full remote control goes in `full` only.<br>4. If marketed for children, the Families policy applies (neutral age screen, no location for child-only).<br>5. Encrypt end-to-end and put it in Data safety. |
| **Interest learning / app suggestions** | On-device profile (`Predictor`, `Interests`). Explain it in the privacy dashboard, let users view, edit and clear it, with no ads or analytics use. If the profile is sent to the AI, put it under the D2 consent. Keep it excluded from cloud backup (already the case for `arc_predict.xml`). |
| **Live interface translator** (overlay on other apps) | Reads other apps' screen text through accessibility (needs D1) and draws `TYPE_ACCESSIBILITY_OVERLAY`. Allowed as a **user-invoked, read-and-display** feature: no autonomous actions. It needs to be listed in the accessibility declaration. If text goes to a cloud translator or AI, add D2 consent and Data safety (screen content). Overlays must be clearly ARC-branded, must not imitate system UI, and must never cover permission or security dialogs. Offer an on-device translation option (for example ML Kit on-device) so it also works in AI-off mode. |
| **"Watch me once" recorded skills** (accessibility recording) | Compliant as **deterministic, rule-based automation, where behavior follows a static, human-defined script**:<br>- Recording only while a visible "Recording" banner shows, after explicit start.<br>- Never record password fields or blocklisted apps (reuse `SafetyPolicy`).<br>- Store skills on-device.<br>- Replay exactly the recorded steps with element matching.<br>- **No LLM re-planning on replay in `play`**: if a step fails, stop and hand back to the user, or offer Guide mode.<br>- LLM-adaptive replay belongs in `full`.<br>- Show each skill's steps and let the user edit or delete them.<br>- Add the feature to the accessibility declaration and video. |
| **Kids mode** (if planned) | Families policy applies. Child-safe AI settings (restricted-content filtering, no open chat), no location, no ads, and a parental gate for settings. Reconsider whether Andy chat is available to children at all (Jul 2026: anonymous chat apps can't target children). |
