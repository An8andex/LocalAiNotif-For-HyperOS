# HyperDigest

简体中文 · English

On-device AI notification digest module for HyperOS. Maintained as a fork of the upstream [LocalAiNotif For HyperOS](https://github.com/InternetBugs/LocalAiNotif-For-HyperOS) mainline, currently synced to `v2.3.6`.

## About This Fork

**Most fork changes and additions are written and reviewed with AI assistance.**

- Author: [An8andex](https://github.com/An8andex) (fork maintenance)
- Upstream author: 酥鱼 ([InternetBugs](https://github.com/InternetBugs))
- Repository: [An8andex/LocalAiNotif-For-HyperOS](https://github.com/An8andex/LocalAiNotif-For-HyperOS)
- License: GPL-3.0 (inherited from upstream)

This fork keeps HyperOS group summaries, single-notification recaps, the Priority section, promotion filtering, and Reduce Interruptions mode. It defaults to on-device MNN, can switch to the Xiaomi system model (MiMo or F1) on compatible XRING and Xiaomi 18 series devices, and also supports OpenAI-compatible third-party APIs. The fork adds third-party API support and custom prompts, a real notification self-test, fused XiaoAi glow / Nebula aurora card rims, and in 2.8.5 adds AI adaptive glow effects, Digest (Beta, with a last-3-days history view), and Idle-time batching (Beta). See the original upstream section below for detailed upstream features, hardware support, and benchmark data.

2.8.5 promo images: cover, feature overview, AI adaptive glow effects, and Digest with Idle-time batching (Beta).

<p align="center">
  <img src="docs/images/promo/cover.png" alt="HyperDigest 2.8.5 — let notifications summarize themselves" width="360">
</p>

<p align="center">
  <img src="docs/images/promo/features.png" alt="Feature overview: AI summary, Priority section, local models, AI adaptive glow, idle-time batching, Digest" width="215">
  <img src="docs/images/promo/glow-effects.png" alt="AI adaptive glow effects: alert / soft / sweep / pulse / calm" width="215">
  <img src="docs/images/promo/digest-beta.png" alt="Digest Beta and Idle-time batching Beta" width="215">
</p>

## Download and Installation

The current pre-release test build is **`2.8.5-privacy-beta1`** (`versionCode 73`, package `io.github.an8andex.hyperdigest`), adding opt-in third-party API privacy protection (beta, off by default). The current stable release is **`2.8.5`** (`versionCode 72`), synced to upstream `v2.3.6`. The pre-release, stable release, and matching `-debug` diagnostic builds are provided. [Download APK](https://github.com/An8andex/LocalAiNotif-For-HyperOS/releases)

1. Target environment: **HyperOS 4 / Android 17 / ARM64** with LSPosed supporting `libxposed` API 102. Other versions are not yet verified.
2. Enable the module in LSPosed and select the System Framework, System UI, Notification management, Settings, and module scopes; also select Xiaomi AI Service (`com.xiaomi.aiservice`) when using MiMo. [Scope list](META-INF/xposed/scope.list)
3. Reboot the device and check activation status on the **About** page.

> This fork uses its own signing key and package name (`io.github.an8andex.hyperdigest`). Switching from the upstream official build or another package name requires uninstalling the old package first; back up the model and configuration beforehand. Uninstalling clears app data, so API keys must be entered again and LSPosed scopes must be selected again.

## Choose an Inference Engine

| Engine | Configuration | Features |
| --- | --- | --- |
| **Local MNN (default)** | Download or import an MNN-LLM model under **On-device model**; supports Hexagon NPU / Vulkan GPU / CPU. | Group summaries, single-notification recaps, on-device classification |
| **Xiaomi system model (MiMo / F1)** | Select after enabling the Xiaomi AI Service scope on compatible XRING and Xiaomi 18 series devices. Verifies system MiMo first; Xiaomi 15S Pro (`dijun`) without MiMo but with the `creation_f1` plugin and `llm_f1` model uses on-device F1. | Group summaries, single-notification recaps, on-device classification |
| **Third-party API** | Enter an HTTPS endpoint, model name, and key, then switch engines. | Group summaries, recaps, priority classification |

- **AI summary** summarizes collapsed notification groups from the same app; **AI recap** condenses a single long notification and can be enabled independently on the home screen.
- **Priority detection, promotion filtering, and Reduce Interruptions AI release** rely on notification classification. Classification runs with both local models and the third-party API; in API mode, notification content is sent to the provider.
- **Recap length thresholds** are configurable at 20 / 30 / 50 / 80 / 120 / 200 characters.

## Third-Party API and Notification Privacy

When the third-party API is selected, notification content used for summaries or recaps is sent to the configured provider. Choose local MNN or the Xiaomi system model if notifications should stay on the device.

The **Third-party API** settings page appears only when the engine is set to the third-party API (switch under **More settings → Inference settings → Inference engine**). Local and system models share one custom prompt, edited under **More settings → Inference settings → Model prompt**.

You can enter an HTTPS domain, a `/v1` base URL, or a full Chat Completions URL; the first two are completed to `/v1/chat/completions` automatically. The key is encrypted with Android Keystore and stored locally; enter `clear` in the key field to remove it. Re-enter the key after switching to a different host or port.

## Recent Updates

- **2.8.5-privacy-beta1 pre-release** (`versionCode 73`):
  - Adds **Third-party API → Output behavior → Privacy protection (beta)**, off by default. When enabled, verification codes, pickup codes, phone numbers, email addresses, bank card numbers and 18-digit ID numbers are replaced with `HD`-prefixed placeholders before sending; answers are restored exactly on-device and the mapping stays in memory only.
  - If the model omits or rewrites a placeholder, the request retries up to 3 times (at most 4 requests), then gives up on that AI summary and falls back to native notification text.
  - Fixes: strict model/APK download hash verification (missing hashes are rejected; model sources are pinned to specific commits); thread-safe local "Reduce interruptions" toggle; dead-code cleanup and explicit five-language disclosure that third-party APIs receive notification titles and bodies; group summary fingerprints no longer mutate the caller's list.
- **2.8.5 stable** (`versionCode 72`):
  - Fixed duplicate notification ringtone on HyperOS after priority classification: module-initiated refreshes now carry a transient `localai.silent_update` marker so SystemUI skips the extra alert and heads-up scheduling, while native app notifications still ring normally.
  - Synced upstream `v2.3.6`: recover notification rows occasionally hidden after Control Center handoffs (with an idle timeout fallback) and skip redundant HyperMusicCover lock screen moon refreshes; also added the English README.
  - Includes all features and fixes from 2.8.5beta1–beta10: unified Diagnostics and logs entry, idle-time batching (per-item counting, adaptive threshold, promotions excluded), summary/recap accuracy improvements, in-app update channels with Atom fallback, QQ beta group popup frequency adjustment, and hardened update/download paths.
- **2.8.5beta10**:
  - Fixed duplicate notification ringtone on HyperOS after priority classification: module-initiated refreshes now carry a transient `localai.silent_update` marker so SystemUI skips the extra alert and heads-up scheduling, while native app notifications still ring normally.
  - Synced upstream `v2.3.6`: recover notification rows occasionally hidden after Control Center handoffs (with an idle timeout fallback) and skip redundant HyperMusicCover lock screen moon refreshes; also added the English README.
- **2.8.5beta9**:
  - Unified **Diagnostics and logs** on the **About** page into one entry: preview and copy diagnostics or export logs directly.
  - Idle-time batching now counts each notification individually, summarizes multiple messages in a group together, and flushes immediately when the backlog reaches the threshold instead of waiting for the quiet window or maximum wait.
  - Idle batching threshold is fully adaptive: derived from average daily messages (10–50), with manual 10/20/30/50 overrides and automatic by default.
  - Promotional notifications are fully excluded from idle batching: no delay, no count, and no batch summary; regular notifications still participate when mixed with promotions in a group.
- **2.8.5beta8**:
  - Improved summary and recap accuracy: reduced sender confusion, time/amount/location drift, and unsupported claims.
  - Reduced QQ beta group popup frequency to at most once every 4 hours.
- **2.8.5beta6**:
  - Fixed update checks missing new versions on stable/beta channels caused by unauthenticated GitHub API rate limits (60/h shared per IP); failures now fall back to the `releases.atom` feed, with APK/debug download URLs and HEAD size checks derived from the tag. The beta channel still receives all latest versions (including stable); the stable channel receives stable releases only.
  - Added debug logging for update checks (installed version, channel, result, or failure reason).
- **2.8.5beta5**:
  - Fixed Binder transaction overflow above 1 MB when exporting logs in debug builds: cross-process snapshots are capped at 40 KB and per-process log uploads at 80 KB; `finish_log_export` no longer returns both full file logs and in-memory ring logs, restoring logs from each process.
  - Ordinary notifications no longer keep a persistent fused glow rim; AI adaptive one-shot effects (alert/soft/sweep/pulse) still play once and disappear, calm has no effect; priority notifications, summaries, recaps, and digests keep the fused glow.
- **2.8.5beta4**:
  - Added in-app update channels: stable receives stable releases only; beta receives all latest versions (beta and stable). Updates come from this repository's GitHub Releases instead of the Xposed repository; channel selection and auto-check are on the **About** page, checked on app launch, and prompted in-app; debug builds prefer `-debug.apk`, while regular builds ignore debug/unsigned assets.
  - Added the QQ beta group invite dialog (group `760194073`) at most once every 24 hours when opening the app; tapping the group number tries to open the QQ group profile and otherwise copies it; no permanent dismiss option.
  - Digest improvements: added a **Digest history** page showing only the last 3 days, with details and clear; tapping the digest notification opens history details instead of a blank page; dismissed notifications are removed from the digest cache; module notifications no longer enter classification/recap/digest caches.
  - Log upload removed; only local **Export logs** save/share remains.
- **2.8.5beta3 fixes and debug build**:
  - Fixed **AI adaptive glow** toggle not syncing to SystemUI live; changes now broadcast directly to SystemUI without restart or hot reload.
  - Extended GlowStyle config read retries at boot to 10 × 10 seconds and kept listening for appearance/language broadcasts.
  - Fixed **Digest** cache being cleared on every refresh when post times are empty (manual mode only), and improved the prompt when more than 4 daily times are configured.
  - `system_server` binds a keep-alive service while the local model loads, reducing cold starts caused by the `:inference` process staying idle for 180 seconds before unloading.
  - Model glow rules: promotions/marketing force the weak `soft` flash; priority notifications are never downgraded to `calm`; classification logs add `glow=`.
  - Diagnostics `[Config]` adds AI glow, digest, idle batching, and debug-build fields; digest triggers, cache changes, failures, glow resolution, and render triggers are logged.
  - Added a **debug build**: `DEBUG_BUILD=1` produces `HyperDigest-v2.8.5beta3-debug.apk` with version name `2.8.5beta3-debug`, same signature and versionCode, a 2400-entry in-memory ring, 2048-character lines, 1 MB file logs, larger exported logcat limits, and verbose `DiagnosticLog.d` logging.
- **2.8.5beta2 AI adaptive glow (on by default)**: the local model infers `fx` (alert / soft / sweep / pulse / calm) and `glow` (color and white light count) per notification during classification. Colors are crimson, amber, rose, cyan, violet, emerald; regular notifications use 1–3 white heads, digests 4–6. Renderers generate dynamic gradients and sweeps from the model choice and a notification-specific seed. Priority notifications flash red first and promotions flash softly before settling into the normal fused glow; regular notifications play the one-shot effect once and keep a static fused rim. Toggle: **More settings → General → AI adaptive glow**.
- **2.8.5beta2 Digest (Beta)**: **More settings → General → Digest (Beta)**. Caches recent notifications in memory (latest 200, 300 characters each) and generates a digest via the local model at configured daily times (default 21:00, up to 4 `HH:mm` entries). The module posts it with a dedicated glow effect (more white heads, wider halo, opening flash) inside the priority section. Optionally includes promotions (off by default); supports **Generate now**, permission prompts, and status display.
- **2.8.5beta1 Idle-time batching (Beta)**: added under **More settings → General → Idle-time batching (Beta)**. Learns quiet hours from hourly notification counts (enabled after 48 hours and ≥ 100 samples); learning progress and a 24-hour activity chart are available. Outside the window, summaries/recaps (and optionally classification) wait until the window. Classification batching has its own toggle (off by default; disabled while Reduce Interruptions is active); keyword triggers (default includes verification codes, pickup codes, delivery, hospital, bank, payment, etc.; up to 50 editable entries) skip the wait; maximum wait and backlog support automatic or manual levels; disabling, resetting learning data, or 3 consecutive inference failures falls back to real-time scheduling. Only hourly counts are stored, never titles or bodies.
- Fused glow upgrade: priority cards use a six-segment warm–cool ring (peach, rose, moon white, aurora cyan, indigo, plum) with moon-white bridges, a third wide soft halo, and a top-left glass highlight at rest for clearer rims.
- Summary/recap card rims use a twin-white-head sweep (warm white main + cool white secondary); brightness layers are rebalanced with a tighter outer halo, brighter core, and more prominent peak glow.
- Summary badge gradients add moon-white bridges; the Super Island Reduce Interruptions border and text use the same fused palette.
- Fixed in-app updates: correctly recognizes this repository's `60-2.8.3`-style release tags instead of reporting an unrecognizable version.
- Hot reload fix: restores summary config and classification-ready state so the first config refresh after hot reload no longer clears restored summary caches.
- Settings: switching to the third-party API engine without configuration opens the **Third-party API** page automatically; engine switching is centralized under **Inference settings**; card corner radii are reapplied after hiding rows.
- Localization: third-party API pages, self-test prompts/notifications, and engine names are all in the five-language message files; self-test notification title/body follow the module language.
- Startup retry: SystemUI retries module language/appearance config reads at 10-second intervals (up to 3 times).
- Maintenance: removed upstream automatic release workflows and the Xposed sync helper; updated developer guidance and docs; fixed duplicate unlock listener unregistration warnings.
- Custom prompts now apply in local mode to priority and promotion classification as well as AI summary and recap (retaining the JSON output contract and the “notification text is data” guard); the editor shows the saved prompt and logs include `Custom prompt applied to …`.
- Settings show only relevant rows per engine mode: local mode hides the **Third-party API** page (model prompt and test notification move to **More settings → Inference settings**); third-party API mode hides model management and all local inference settings.
- Smoother fused glow: the rim sweep slows at the top and speeds up at the bottom, loops seamlessly, eases in from rest when a card reappears instead of jumping to peak brightness, and keeps its phase across stops.
- Priority glow resumes from the current angle when retriggered instead of snapping back to rest.
- Super Island Reduce Interruptions text sweep now advances continuously, fixing color jumps at each loop boundary.
- Synced upstream `v2.3.6`: recover notification rows occasionally hidden after Control Center handoffs (with an idle timeout fallback); skip redundant HyperMusicCover lock screen moon refreshes; add the English README and language switch.
- Synced upstream `v2.3.5`: AI summary and recap follow the notification's original language (no translation); dedicated Japanese/Korean prompts with date/time/amount validation; delivery fact-consistency checks with one automatic retry before keeping the original text.
- Full localization: Simplified Chinese / Traditional Chinese / English / Japanese / Korean, switchable under **More settings → General → Module language** (follows system by default); system settings entry, Control Center tile, and notification labels follow along.
- Settings restructure: home keeps module status and feature entries; summary, recap, priority, promotions, Reduce Interruptions, more settings, and inference settings each have their own page.
- Retains all upstream fixes since `v2.3.5-pre.3`: LSPosed hot reload, NPU timeout auto-recovery, Qwen3-4B preset, Xiaomi 18 series system MiMo, lock screen layout avoidance and **Disable lock screen changes**, atomic model replacement, and resumable download verification.
- Fork features: OpenAI-compatible third-party API with priority classification, custom prompts, real notification self-test; fused XiaoAi glow and Nebula aurora card rims, rotating sweeps, brightness breathing, and pending light waves; summary line cap 9; renamed HyperDigest; in-app updates point to this repository and stable skips pre-releases; API key clearing, HTTPS URL completion, config load retries, and starting the inference process on boot.
- Build baseline changed to upstream `v2.3.6` official APK resources, native libraries, and Xposed metadata (including `localeConfig` and new components); APK native libraries are 16 KiB ZIP-aligned.

## Known Issues

- Card rim positions may drift slightly when cards stack collapsed in some HyperOS views; verification on device is required.
- With many collapsed groups, visibility reporting coverage may be insufficient and summaries may trigger late.
- The self-test posts a single regular notification and does not pass through group summary overlays, so it has no double-star shimmer.

## Build and Feedback

The project uses Java 17, native Android Framework Views, and C++ JNI. The personal test build reuses the verified upstream `v2.3.6` APK resources, native libraries, and Xposed metadata, and generates messages and version constants with `tools/i18n.py` and `tools/generate_version.py` before compiling. It requires JDK 17+, Android API 36, R8/D8 (verified `8.9.35`), apksigner, zipalign, Python 3, and external signing material. [Build guide](FORK_README.md) · [Build script](tools/personal-test/build-lite.sh) · [Architecture and development guide](docs/design.md)

Source changes are checked with a full Java compile, D8, offline regression tests, and `tests/test_i18n.py` message validation. When reporting issues, include device model, HyperOS and Android versions, selected engine, and reproduction steps; redact notification text, keys, and accounts before submitting. [Open an issue](https://github.com/An8andex/LocalAiNotif-For-HyperOS/issues)

## Acknowledgements

Thanks to upstream author 酥鱼 (InternetBugs) and the MNN, Qwen, and LSPosed communities. This fork continues under GPL-3.0. [License](LICENSE)

---

## Upstream Original README

The following is the upstream mainline `v2.3.6` project documentation. Its local-only inference, hardware benchmarks, and official release notes apply to the upstream version. For this fork's third-party API behavior and download entry, see above. [Upstream original](https://github.com/InternetBugs/LocalAiNotif-For-HyperOS/blob/v2.3.6/README.en.md)

<p align="center">
  <img src="docs/images/banner-overview.png" alt="LocalAiNotif For HyperOS — On-device LLM-powered intelligent notification module for HyperOS" width="100%">
</p>

### LocalAiNotif For HyperOS

> On-device LLM-powered intelligent notification module for HyperOS (LSPosed · fully offline on-device inference)

**LocalAiNotif For HyperOS** is an open-source LSPosed module for Xiaomi HyperOS. By default, it bundles the [MNN-LLM](https://github.com/alibaba/MNN) on-device inference engine and runs quantized **Qwen3.5** models locally, automatically selecting **Hexagon NPU, Vulkan GPU, or CPU** based on the device. Xiaomi devices powered by XRING chips or in the Xiaomi 18 series can also switch to the built-in **Xiaomi model** in settings. The module brings **AI summary**, **AI recap**, **Priority notifications**, **Filter promotions**, and **Reduce interruptions** to the notification center, lock screen, status bar, volume panel, and Xiaomi HyperIsland. All notification text is processed offline on the device—**no cloud APIs, no private data uploaded**, and no dependency on Xiaomi cloud services or a Xiaomi account when using the built-in MNN model.

> [!IMPORTANT]
> - **System compatibility**: End-to-end testing has been conducted on **HyperOS 4 / Android 17** (primary device: Xiaomi 15; Qualcomm Hexagon `v75` verified on Xiaomi 14, on-device XRING F1 verified on Xiaomi 15S Pro, and Qualcomm QNN system MiMo verified on Xiaomi 18 Pro). **Compatibility with older OS versions or non-HyperOS 4 devices is not guaranteed.**
> - If a hook symbol does not match on an untested system version, the corresponding feature safely degrades without crashing the system, though some visual or interactive capabilities may be unavailable.

#### Core Features

> [!NOTE]
> The screenshots below show the Chinese UI using the default **XiaoAi glow** theme. Actual rendering adapts in real time to the selected glow style (hot-switchable to **Nebula aurora**), system light/dark mode, and wallpaper material.

##### 1. AI Summary (Multi-Notification Group Digest)
- **Natural third-person summaries**: Enabled by default for all apps. Notifications are delivered normally with their original text first; once multiple notifications from the same app collapse into a group, the on-device model generates a **1–2 sentence natural third-person summary** in the background (preserving senders, key actions, verification/pickup codes, times, amounts, and locations).
- **Preserves original language**: AI summary and AI recap generate output in the original language of the notification. The **Module language** option in settings controls only the module interface.
- **Rich context and deterministic overflow suffix**: Extracts multi-turn chat history (latest 4 turns) and multi-line list notifications, summarizing up to the latest 8 items in chronological order. When a group exceeds the summarization window or involves multiple senders, an overflow suffix reporting the total notification count is appended automatically.
- **Fail-safe quality guardrails**: Checks model readiness before dispatching (no requests or shimmer animations when no model is ready) and never falls back to rule-based truncated fake summaries. Empty outputs, prompt leaks, repetition loops, verbatim copies, and dropped or altered verification/pickup codes are blocked automatically, silently keeping the native collapsed preview.
- **Inline glow badge and 3-stage animation**: Keeps native card backgrounds and frames intact, drawing a double four-point star prefix **`✦✦ AI summary |`** with lightly tinted shimmer text at the start of the collapsed preview line. Collapsed cards resize to fit the actual layout (up to 4 lines). Original text stays readable during inference; a shimmer sweep plays when a summary first appears or updates, and the badge gently brightens when waking the screen or pulling down the shade again. Expanding, collapsing, and dragging use native system animations, and the original text transitions smoothly back to the existing summary once collapsed and settled. Respects lock screen privacy and system reduce-motion settings.
- **Cross-device notifications**: Only notifications from the same app on the same device are summarized together, prefixed with the device name (for example, tablet QQ, tablet WeChat, and phone QQ are summarized separately). If the system mixes notifications from different sources in one group, or the source and device name cannot be confirmed, the group keeps its original text.
- **Flexible trigger settings**: Tap **Summary settings** on the home screen to configure **Summarize while the screen is on** (default: on), **Summary delay** (`0 / 5 / 15 / 30 / 60 s`, default: `0 s`), **Minimum notifications** (`1 / 2 / 3 / 5`, default: `1`), and **Minimum length** (`0 / 10 / 15 / 30 / 50` characters, default: `15`; priority notifications are exempt). Changes take effect immediately without a restart.
- **Residue-free virtual enablement**: Maintains HyperOS native AI notification state purely in memory without writing `ai_notification_setting` to the system, leaving no leftover settings when the module is disabled or uninstalled.

##### 2. AI Recap (Single Long Notification Highlights)
- **Built for single long messages**: A dedicated toggle on the home screen (default: off). When enabled, long individual notifications are distilled into **1–2 concise sentences** (prioritizing the latest update or outcome and next steps, keeping times, locations, and verification codes while dropping greetings and stale details). Covers standalone notifications as well as long child cards inside expanded groups, while collapsed groups continue to show group **AI summary**.
- **Single-star glow and 4-stage animation**: Uses a single four-point star prefix **`✦ AI recap |`** with a gradient badge so it is instantly distinguishable from **AI summary**, while strictly preserving the native height, background, and frame of single notification cards. Includes inference shimmer → live light-wave reveal when on screen → subtle badge glow when re-entering view or expanding a group to reveal a precomputed result → gentle flash when collapsing a card back to recap state.
- **Lossless original text and native interactions**: Heads-up banners keep the untouched original text. Lock screen visibility follows system notification privacy settings. Tapping or expanding the notification reveals the full original message, and long-press actions in the notification center and lock screen remain completely native.
- **Direct home-screen controls and instant re-evaluation**: Provides **Recap while the screen is on** (default: on; when off, recaps are generated only while the screen is off, new long notifications arriving with the screen on keep their original text and are backfilled once the screen turns off, and existing recaps are kept) and a **Minimum length** dropdown (`50` / `80 (default)` / `120` / `200` characters, counting two English letters or digits as roughly one character). Changing the threshold immediately re-evaluates existing notifications.

##### 3. Priority Notifications
- **Pure on-device semantic detection**: Enabled by default. Identifies high-priority messages in real time, including **verification codes, real financial transactions, account security alerts, delivery exceptions, schedule changes, health alerts, and missed calls from family**.
- **Merged continuous card and outer soft glow**: Automatically pins priority notifications to the top of the lock screen and notification center. In the notification center, multiple priority notifications merge seamlessly into one continuous card sharing a bottom **Priority notifications** bar with a 7-petal woven ribbon icon. A soft multi-color glow traces the outer edge while keeping inner text and dividers crisp; the glow flows and then rests when waking the screen, pulling down the shade, or pinning a new priority notification. On the lock screen it follows native HyperOS stacking, and heads-up banners remain clean and native.
- **Layered reveal on unlock pull-down**: When pulling down the notification center while unlocked with priority notifications present, priority notifications enter first while normal notifications below stay clear during the initial drag and gently fade in past the threshold or upon release, eliminating native pull-down jump and bleed-through.
- **Dedicated VIP groups and per-source MiLink grouping**: Two or more priority notifications from the same app automatically form a separate collapsed group with an exclusive AI summary built solely from those priority messages, never mixing with regular notifications from the same app. Cross-device priority notifications forwarded via MiLink are grouped separately by source device and app, reverting to a single card when only one remains.

<p align="center">
  <img src="docs/images/demo-summary-priority.png" alt="AI summary, AI recap, and Priority notifications preview" width="100%">
</p>

##### 4. Filter Promotions (Ad & Promo Collection)
- **Deliver normally first, sort cleanly in the background**: A dedicated home-screen toggle (default: off; designed to stay on long term). Notifications alert immediately under the system's original settings, then the on-device model classifies them independently in the background (bypassing summary delay and length thresholds). If the model is not ready or encounters an error, notifications remain untouched.
- **Pure semantic classification**: Judges each notification by its primary purpose using the on-device model and prompt alone, with no hardcoded keyword/regex fallbacks or category whitelist overrides. Pickup codes, order/shipping updates, bills, schedules, personal/group chats, and news subscriptions with promotional footers are kept by primary purpose, while urgent reminders about expiring coupons, red packets, points, or membership perks are classified as promotions.
- **Native Promotions sheet and lossless restore**: When unlocked, a dedicated **Promotions** entry styled after HyperOS's native "More notifications" bar appears at the bottom of the notification center with an app icon strip; the entry and collected ads are hidden on the lock screen. Open it to inspect individual items, jump to the source app, or dismiss them individually; the settings icon in the top-right corner jumps straight to **Filter promotions** in the module. Turning the toggle off silently restores still-active collected notifications to the main list.

<p align="center">
  <img src="docs/images/demo-noise-filter.png" alt="Filter promotions and Promotions sheet preview" width="100%">
</p>

##### 5. Reduce Interruptions
- **Smart tiered Do Not Disturb**: Off by default. Built on top of system Do Not Disturb (`ZenMode`) and fully inherits native system exceptions (calls, repeat callers, alarms, ongoing events):
  - **Normal and promotional notifications**: Kept silently in the notification center and collapsed by default on the lock screen. **Tap the Reduce interruptions indicator** or **swipe up on empty space on the lock screen** (automatically avoiding media control cards) to temporarily expand and view them; they collapse again after re-locking or turning off the screen.
  - **Priority notification breakthrough alerts**: Incoming notifications skip summary delay and length thresholds for immediate on-device classification. Confirmed priority notifications receive a single full re-alert (sound/vibration, banner, wake). When the model is not ready or times out, it fails closed and stays quiet. The lock screen continues to show priority notifications, calls, alarms, reminders, schedules, navigation, and media controls permitted by the system.
- **Deep system-wide integration (7-petal woven ribbon icon)**:
  - **Lock screen indicator**: Displays the monochrome 7-petal ribbon alongside **Reduce interruptions** and the system notification count (e.g., `Reduce interruptions | 3 notifications`). While active, the native DND crescent and lock screen status bar DND icon are hidden. The indicator stays visible when notifications expand and automatically avoids media cards, the lock screen HyperIsland, and priority notifications.
  - **Mutually exclusive Control center tile**: Add the **Reduce interruptions** quick tile from the home screen with one tap; it is strictly mutually exclusive with the native **Do Not Disturb** tile.
  - **Volume panel third row and native timer**: Adds a **Reduce interruptions** switch and native timer slider beneath **Do Not Disturb** in the expanded HyperOS volume panel, synced with the system DND countdown. Tapping native **Do Not Disturb** switches back to traditional strict DND in one tap.
  - **Xiaomi HyperIsland and status bar icon**: Uses the native HyperOS 4 HyperIsland glowing border and gradient sweep text when enabled (linked to the active glow style), stays clean silver-gray when off, and suppresses the native DND island to avoid overwriting. When unlocked, the status bar displays a light/dark-adaptive 7-petal ribbon icon.
- **Five configurable sub-options**:
  - **Only when locked** (default: off): Restores normal alerts while unlocked with the screen on, and silences interruptions when locked or with the screen off.
  - **Show only allowed icons** (default: off): Hides left-side status bar app icons for silenced notifications, leaving only exceptions and AI-allowed alerts. When enabled, the mode icon moves to the leftmost slot while unlocked.
  - **Keep app and system sounds** (default: off): Plays music, games, and touch sounds as usual; normal notifications stay muted, and only AI-allowed priority notifications ring per their original channel.
  - **Show in volume panel** (default: on): Controls whether the Reduce interruptions switch and timer appear in the volume panel. If a timer is currently running, confirming to hide cancels the timer and keeps the mode on until turned off manually.
  - **Disable lock screen changes** (default: off): Stops hooking Reduce interruptions lock screen notifications, indicator, and gesture logic for compatibility with other lock screen modules; offers a one-tap System UI restart to apply.
- **Third-party module interoperability ([HyperMusicCover](https://github.com/zyl6932/HyperMusicCover), tested against `v0.9.60`)**:
  - When both modules are enabled in the System UI (`com.android.systemui`) LSPosed scope, enabling **Reduce interruptions** also collapses normal notifications inside the lock screen HyperIsland while honoring system lock screen privacy settings; `MediaSession`-based custom player notifications and cover/playback gestures pass through normally.
  - When a lock screen HyperIsland is displayed, both the **Reduce interruptions** indicator and the native lock screen notification counter row shift upward to avoid the HyperIsland, large clock/fingerprint area, and media cards, scaling along with the lock screen. Touching or dragging the lock screen HyperIsland yields automatically so expand gestures are never intercepted.

<p align="center">
  <img src="docs/images/demo-reduce-interruptions.png" alt="Reduce interruptions system-wide integration preview" width="100%">
</p>

##### 6. Local Models, Glow Styles, and Native HyperOS Settings
- **Dual glow styles with instant hot-switching**: Switch between **XiaoAi glow (default)** and **Nebula aurora** under **Other › Glow style** on the home screen. Changes sync live across all AI notification visuals and all 5 animated preview cards in settings.
- **Local models and memory policy**: **Local models** on the home screen centralizes the **Inference engine** (default: **Local MNN**; XRING and Xiaomi 18 series devices can switch to **Xiaomi model**), **On-device model** management (resumable downloads from three built-in sources: ModelScope [default], HF-Mirror, and Hugging Face, with Wi-Fi-only protection enabled by default; supports importing an existing MNN-LLM model directory on device, and deleting an imported model removes only the module's internal copy), **MNN hardware** (`Auto / Hexagon NPU / Vulkan GPU / CPU`), and **Keep AI model loaded** (default: on, keeping the model resident to avoid cold starts; when off, loads on demand and unloads after 3 minutes of inactivity).
- **Native HyperOS settings and About page**: Built entirely with pure native Java Views following HyperOS 4 design guidelines, adapting automatically to light and OLED pure-black dark modes. The **About** page includes:
  - **Show in system settings** (default: off): Injects a native-styled shortcut below **Xiaomi HyperIsland** in **Settings › Notifications & status bar** without rebooting.
  - **Hide home screen icon**: Includes a confirmation prompt so you don't lose access, keeping the system settings and LSPosed Manager entry points available.
  - **In-app update check**: Queries the latest stable GitHub release and changelog, and downloads the release APK via the system download manager.
  - **Diagnostics and logs**: View LSPosed activation status, `system_server` version, device, model, and active hardware backend. Open **Diagnostics and logs** to preview and copy diagnostics, or choose **Export logs** to include logs from each process and Xiaomi AI Service with notification titles hidden; files can be shared, saved to `Downloads/LocalAiNotif`, or saved elsewhere.

<p align="center">
  <img src="docs/images/demo-settings-hyperos.png" alt="Native HyperOS settings and local model management preview" width="100%">
</p>

#### Platform & Inference Engine Support

##### Environment Requirements

| Item | Requirement / Notes |
|---|---|
| Tested environment | **HyperOS 4 / Android 17** (primary: Xiaomi 15; also verified on Xiaomi 14, Xiaomi 15S Pro, and Xiaomi 18 Pro), `minSdkVersion = 34` / `targetSdkVersion = 36` |
| Framework | Root + **LSPosed** (`libxposed` API 102, static scope) |
| Architecture | ARM64 (`arm64-v8a`), native Android 15+ 16KB page alignment support |
| Inference engine | Default **Local MNN** with **Hexagon NPU, Vulkan GPU, and CPU**. Optional **Xiaomi model** (MiMo / Xiaomi 15S Pro on-device F1) on XRING and Xiaomi 18 series Xiaomi devices |

##### Local MNN Model & Hardware Backends (Default)

All platforms default to the built-in MNN-LLM engine. Under **Local models › MNN hardware** on the home screen, you can select `Auto (recommended)`, `Hexagon NPU`, `Vulkan GPU`, or `CPU`. All backends share the same MNN INT4 weights.

- **Auto mode** prefers the NPU on bundled, verified Qualcomm Hexagon architectures (`v75` and `v79+`). On NPU errors, it falls back directly to CPU so notification inference does not compete with UI rendering on the GPU. Other devices typically try Vulkan GPU and then CPU. You can also select Vulkan GPU manually.
- **Timeout recovery** applies to both Auto and manual Hexagon modes on verified devices. The first timeout retries; two consecutive timeouts switch temporarily to CPU and retry the NPU automatically after roughly one minute. Initial load runs a short text probe, and `v75` plus experimental architectures also verify the actual output. If output verification fails, that backend is disabled until the module is updated or the engine is reloaded.
- **Non-Qualcomm platforms**: When using MNN on Dimensity, XRING, or similar SoCs, Vulkan GPU is tried depending on driver compatibility, falling back to CPU when incompatible.
- **Qualcomm Hexagon DSP architecture support** (requires FP16 HMX and app CDSP access; the actual architecture string reported by the device is shown in diagnostics on the **About** page):

| Hexagon Arch | Common Snapdragon SoCs (Reference) | Support Notes |
|---|---|---|
| **`v73`** | Snapdragon 8 Gen 2 (`SM8550`), Snapdragon 8s Gen 3 (`SM8635`), Snapdragon 7+ Gen 3 (`SM7675`), Snapdragon 8s Gen 4 (`SM8735`) | `Auto` skips it in favor of Vulkan / CPU (upstream `< v79` decode path is not yet device-verified); to try it, select `Hexagon NPU` manually under **Local models › MNN hardware** (with output verification and timeout circuit breaker) |
| **`v75`** | Snapdragon 8 Gen 3 (`SM8650`) | `Auto` prefers Hexagon and verifies actual output; verified on Xiaomi 14 with `Qwen3.5-2B` for classification, group summaries, and single recaps |
| **`v79`** | Snapdragon 8 Elite (`SM8750`) | `Auto` prefers Hexagon; verified on Xiaomi 15 with `2B` (NPU runs model body and greedy sampling) and `0.8B` hybrid inference |
| **`v81`** | Snapdragon 8 Elite Gen 5 (`SM8850`), Snapdragon 8 Gen 5 (`SM8845`) | Bundled ops library; enabled by default in `Auto` (with probing and timeout circuit breaker) |
| **`v83` / `v85`** | Newer Snapdragon flagship platforms (e.g., `SM8950`) | Bundled ops library; actual coverage depends on chip and ROM (with probing and timeout circuit breaker) |

##### Xiaomi Built-in Model (Optional on XRING & Xiaomi 18 Series)

Xiaomi devices powered by XRING chips or in the Xiaomi 18 series can switch **Local models › Inference engine** to **Xiaomi model** (fixed to **Local MNN** on other devices). Once switched, HyperOS manages model loading itself; the module no longer keeps weights resident and does not silently fall back to MNN.

- **Prerequisites**: Also enable the **Xiaomi AI Service** (`com.xiaomi.aiservice`) scope in LSPosed and reboot the device. After switching, check live verification status under **Local models › Model status**.
- **MiMo and Xiaomi 15S Pro on-device F1 routing**: The module first verifies the system on-device **MiMo** (`mimo_lora_offline_xiaoai`) via `LLMKit`. On the Xiaomi 18 series, the Qualcomm QNN runtime (`mimo_dev_qcom8950` / `mimo_lora_offline_xiaoai_qcom8950` on SM8950 / 8E6, and the corresponding platform runtime for `madrid` on SM8975 / 8EE6) executes the system-downloaded MiMo model. On **Xiaomi 15S Pro (`dijun`)**, if MiMo is not provisioned by the system and Xiaomi AI Service `4.2.17_7dc5946_261029_cn` (`versionCode 402017`), the `creation_f1` plugin, and the `llm_f1` model are installed, the module automatically verifies on-device **F1** summarization and classification and uses it offline once passed.
- **Per-device classification adaptation**: XRING devices keep the original MiMo prompt and parser behavior unchanged. Xiaomi 18 series Qualcomm QNN system MiMo automatically switches to a dedicated few-shot classification prompt and handles compact `noise` entries that omit the `vip` field.

#### Quick Start

##### Step 1: Install and Activate the Module
1. Download the latest stable APK from [Releases](https://github.com/InternetBugs/LocalAiNotif-For-HyperOS/releases) (lightweight; model weights are not bundled):
   - `LocalAiNotif-v<version>.apk` (**Release**): Debugging disabled; recommended for daily use.
   - `LocalAiNotif-v<version>-debug.apk` (**Debug**): Debugging enabled; useful for troubleshooting or using `run-as` over authorized ADB.
   - Both packages share identical features, package name, and official release signature—install either one.
2. Open **LSPosed Manager**, enable **LocalAiNotif For HyperOS**, and confirm the following **6 static scopes** (see [scope.list](META-INF/xposed/scope.list)) as needed:
   - **System Framework** (`system`)
   - **System UI** (`com.android.systemui`)
   - **Notification management / Notification center** (`com.miui.notification`)
   - **Settings** (`com.android.settings`)
   - **LocalAiNotif For HyperOS** (`io.github.internetbugs.localainotif`, used by the **About** page to read framework info and activation state)
   - **Xiaomi AI Service** (`com.xiaomi.aiservice`, optional; only required when using **Xiaomi model** on XRING or Xiaomi 18 series devices)
3. **Soft reboot or reboot the device** for hooks to take effect (a single soft reboot is enough after updates that modify system hooks).

##### Step 2: Prepare an On-Device Model
- **Built-in Local MNN model (default)**:
  1. Open **LocalAiNotif For HyperOS** and go to **Local models › On-device model**.
  2. Choose a download source (**ModelScope** [default] or **HF-Mirror** are recommended in mainland China; **Hugging Face** is also supported).
  3. Download the recommended **Qwen3.5-2B** and enable it. For a smaller footprint, choose **Qwen3.5-0.8B**, or tap **Import local model** to import an existing MNN-LLM model directory on your device.
- **Xiaomi built-in model (optional on XRING & Xiaomi 18 series only)**: Enable the `com.xiaomi.aiservice` scope and reboot, then switch **Local models › Inference engine** to **Xiaomi model**. Wait until **Model status** shows **Ready** or **F1 ready**—no MNN download is required.

###### Preset On-Device Model Benchmarks (Xiaomi 15 · Snapdragon 8 Elite)

| Model (MNN INT4) | Download Size | Backend | Peak Process RSS | Short Summary Latency |
|---|---:|---|---:|---:|
| **Qwen3.5-2B (recommended)** | ~1.27 GB | Hexagon NPU (model body & greedy sampling) | 593.5 MiB | 408 ms |
| **Qwen3.5-2B** | Same model | Vulkan GPU | 2,208 MiB | 2.72 s |
| **Qwen3.5-2B** | Same model | CPU | 1,725 MiB | 0.73 s |
| **Qwen3-4B-Instruct-2507 (optional)** | ~2.47 GB | Hexagon NPU (model body) | ~117 MiB | ~2.4 s |
| **Qwen3.5-0.8B (optional)** | ~550 MB | Hexagon NPU + CPU | 299 MiB | 0.99 s |
| **Qwen3.5-0.8B** | Same model | Vulkan GPU | 1,020 MiB | 0.68 s |
| **Qwen3.5-0.8B** | Same model | CPU | 924 MiB | 0.36 s |

> Figures above are medians measured on Xiaomi 15 (`SM8750`) using the same meeting notification (latency measured after model load; peak process RSS spans loading, summarization, and classification). The recommended `Qwen3.5-2B` downloads the official C4 fused graph; with Hexagon selected, the NPU runs the Transformer body and greedy sampling while the CPU handles tokenization and scheduling (importing the same official graph behaves identically). `0.8B` uses hybrid NPU + CPU inference.

> The `Qwen3-4B-Instruct-2507` row was measured on Xiaomi 14 (`SM8650` / Hexagon v75): summary latency is the median of three post-load generations. Auto mode for this preset runs Hexagon → CPU; Vulkan is disabled because generation timed out.

##### Step 3: Tune Features & Entry Points
- **AI summary / Priority notifications**: On by default. Toggle them directly on the home screen or open **Summary settings** to adjust trigger rules.
- **AI recap**: Off by default. Enable it under **AI recap** on the home screen to configure **Recap while the screen is on** and **Minimum length**.
- **Filter promotions**: Off by default. Once enabled, pure ads are sorted into **Promotions** at the bottom of the notification center in the background.
- **Reduce interruptions**: Toggle it from the home screen, tap **Add to Control center** to add the quick tile, or use the third row and timer slider in the expanded HyperOS volume panel.
- **Glow style & About**: Switch glow styles under **Other** at the bottom of the home screen, or open **About** to configure the system settings shortcut, hide the home screen icon, check for updates, and export diagnostics logs.

#### Privacy & Security

- **100% offline on-device inference**: Whether using the default built-in MNN-LLM (Qwen3.5) or the optional Xiaomi system offline model (MiMo / on-device F1) on XRING and Xiaomi 18 series devices, classification, group summaries, and single-notification recaps all run locally—notification text never leaves your phone.
- **Minimal on-demand networking**: Connects only to your selected model repository (ModelScope / HF-Mirror / Hugging Face) when manually downloading a preset MNN model, and to GitHub when manually checking or downloading updates. The notification processing pipeline performs zero network access.
- **Process and permission isolation**: MNN weights and the inference engine are isolated in a separate `:inference` process so they never consume `system_server` memory. Cross-process configuration and inference APIs strictly validate caller UIDs, and exported logs automatically redact notification titles.

#### FAQ

**Q: Does it support HyperOS 2 / HyperOS 3 or Android 15 / 16?**  
A: End-to-end testing has only been done on **HyperOS 4 / Android 17**. **Compatibility with older OS versions or non-HyperOS 4 devices is not guaranteed.** Several deep hooks (the volume panel third row, HyperIsland glow, status bar icon filtering, the Promotions sheet, and merged priority cards) rely heavily on HyperOS 4 component signatures. Mismatched hooks degrade gracefully, but full functionality is not guaranteed.

**Q: Which chips support NPU or GPU acceleration? Can I force CPU-only?**  
A: Select `Auto`, `Hexagon NPU`, `Vulkan GPU`, or `CPU` directly under **Local models › MNN hardware**. Snapdragon 8 Gen 3 (`v75`) and `v79+` platforms default to Hexagon in `Auto` mode; Snapdragon 8 Gen 2 (`v73`) can opt in manually. Dimensity, XRING, and other platforms running MNN can try a compatible Vulkan GPU or fall back to CPU.

**Q: How do I enable Xiaomi's built-in model on XRING or Xiaomi 18 series devices? Can other devices use it?**  
A: **Xiaomi model** is only available on XRING and Xiaomi 18 series Xiaomi devices; other devices use **Local MNN**. On eligible devices, enable the `com.xiaomi.aiservice` scope in LSPosed, reboot, and switch **Local models › Inference engine** to **Xiaomi model**. If **Model status** reports it is unavailable, switch back to **Local MNN**; Xiaomi 15S Pro (`dijun`) automatically uses on-device F1 when the version and plugin prerequisites above are met.

**Q: Why do summaries, recaps, or priority detection take a moment on the first notification after a reboot or when resident mode is off?**  
A: **Keep AI model loaded** under **Local models** is on by default so the model stays in memory once ready, minimizing wait times, though a fresh reboot still requires one initial preload. If you turn this off to save memory, the MNN engine loads on demand and unloads after **3 minutes** of inactivity, requiring a cold load on the next request. The Hexagon backend automatically drops its high-performance vote roughly 100 ms after an op goes idle.

**Q: What is the difference between AI summary and AI recap? Do they conflict?**  
A: No—they complement each other:
- **AI summary (double star `✦✦`)**: Targets **multi-notification collapsed groups** from the same app, summarizing the whole group in 1–2 sentences.
- **AI recap (single star `✦`)**: Targets **single long notifications** (both standalone items and long child cards inside expanded groups); expanding that notification shows the full original text.

**Q: With Filter promotions on, will pickup codes, orders, or chats that include a promotional footer get swept away?**  
A: The prompt instructs the model to judge each notification by its primary purpose, keeping pickup codes, order/shipping updates, bills, schedules, and personal/group chats that carry promotional footers; classification is performed entirely by the model without hardcoded keyword fallbacks. If a notification is misclassified, turning off **Filter promotions** silently restores still-active collected items to the main list.

**Q: What happens if Reduce interruptions is turned on before a model is ready? How is it different from system Do Not Disturb?**  
A: When the model is not ready, it fails closed and stays quiet, behaving like traditional system Do Not Disturb (preserving calls, alarms, and ongoing events allowed by system DND). Once the model is ready, AI priority breakthrough alerts resume automatically. Unlike static whitelist-based system DND, **Reduce interruptions** adds on-device semantic classification; the two modes are strictly mutually exclusive in Control center and the volume panel, and tapping native **Do Not Disturb** switches back to traditional strict DND.

**Q: Why are `com.miui.notification`, `com.android.settings`, and optional `com.xiaomi.aiservice` scopes needed?**  
A: `com.miui.notification` keeps the system AI notification state virtually enabled in memory and suppresses Xiaomi cloud download popups; `com.android.settings` enables native settings support and injects the optional shortcut below **Xiaomi HyperIsland** in **Settings › Notifications & status bar**; `com.xiaomi.aiservice` is only needed on XRING and Xiaomi 18 series devices when using **Xiaomi model** for offline on-device inference.

#### Building from Source

This project is written in pure **Java 17 (`javac --release 17`) + native Android Framework View APIs + C++17 JNI (MNN-LLM)** with **no Gradle, no Kotlin, and no AndroidX dependencies**. [build.sh](build.sh) invokes Android SDK `build-tools` and NDK directly and works on both **Windows Git Bash** and **Linux**.

##### Prerequisites
- JDK 17+
- Android SDK: `platforms/android-36`, `build-tools/35.0.0`
- Android NDK: `28.2.13676358` (`clang++`, supporting `aarch64-linux-android24` and 16KB page alignment)
- CMake + Ninja (on Windows Git Bash, building `libMNN.so` from source defaults to Android SDK `cmake/3.22.1`), GNU `patch`, and Python 3
- MNN source checkout (see `MNN_COMMIT` in [.github/workflows/release.yml](.github/workflows/release.yml) for the pinned commit; default path `$HOME/tmp/MNN`)

##### Local Signing Configuration

`build.sh` **never** generates a keystore automatically or falls back to `~/.android/debug.keystore`. Prepare a JSON signing config file (e.g., `signing-backup.json`—never commit it to the repository) and pass it via `SIGNING_CONFIG` (or `SIGNING_DIR`):

```json
{
  "keystore": "your-release.p12",
  "store_password": "your-store-password",
  "key_alias": "your-key-alias",
  "key_password": "your-key-password"
}
```

> To enable seamless upgrades over an older signing key via APK Signature Scheme v3 rotation, add `lineage`, `legacy_keystore`, `legacy_alias`, and `legacy_password` to the same JSON file.

##### Build Commands

```bash
# Default Debug build -> dist/LocalAiNotif-v<version>-debug.apk
SIGNING_CONFIG=/path/to/signing-backup.json bash build.sh

# Release build (debugging disabled) -> dist/LocalAiNotif-v<version>.apk
BUILD_TYPE=release SIGNING_CONFIG=/path/to/signing-backup.json bash build.sh
```

Common environment variable overrides: `BUILD_TYPE`, `ANDROID_SDK_ROOT` / `ANDROID_HOME`, `BUILD_TOOLS_VERSION`, `PLATFORM_API`, `ANDROID_JAR`, `NDK_VERSION`, `NDK_DIR`, `NDK_POSIX`, `MNN_DIR`, `MNN_LIB` (reuse a prebuilt `libMNN.so` to skip CMake), `HEXAGON_OPS_DIR`, `SIGNING_DIR`, `DIST_DIR`, `BUILD_JOBS`, and `PYTHON`.

##### Rebuilding Hexagon DSP Ops Libraries (Optional)

The repository ships prebuilt Android FastRPC stub/interface libraries (`libMNN_htpops.so`) and six generations of DSP ops libraries (`v73 / v75 / v79 / v81 / v83 / v85`) under `libs/hexagon/`, so normal APK builds do not require the Hexagon SDK. To rebuild them on Linux:

- Set `MNN_DIR` to the pinned MNN checkout used by the release workflow and `HEXAGON_SDK_ROOT` to the SDK root; set `ANDROID_NDK_HOME` (NDK r28c) to also rebuild the Android interface library:
  - `v73 / v75 / v79 / v81` (Hexagon SDK 6.4.0.2): `bash tools/hexagon/build-ops.sh v73 v75 v79 v81`
  - `v83 / v85` (Hexagon SDK 6.7.0.0, with `HEXAGON_TOOLS_ROOT=…/tools/HEXAGON_Tools/21.0.04`): `bash tools/hexagon/build-ops.sh v83 v85`
- Verify all DSP architectures in an APK or directory: `python3 tools/hexagon/verify.py <APK or jniLibs dir>`
- **`v75`-specific patches**: Building `v75` automatically applies `tools/hexagon/worker-pool-v75.patch` (reserves DSP hardware threads for the FastRPC caller and HMX queue; search DSP logs for `LocalAiNotif v75 DSP workers` to inspect `detected` and `active` counts) and `tools/hexagon/HvxV75Compat.h` (replaces certain HVX IEEE instructions that return zero on Xiaomi 14 with HVX qfloat equivalents).

##### Host Contract Tests

```bash
# Run host-side contract tests for MiMoBroker, MiMoWorker, XRING/Xiaomi 18 device detection, and F1 protocol
bash tests/run_mimo_contract_test.sh
```

##### Repository Overview

| Path | Description |
|---|---|
| `src/io/github/internetbugs/localainotif/` | Pure Java 17 module sources (core orchestration: `ModuleMain`, `NotificationSummaries`, `SummaryScheduler`; inference & engines: `InferenceProvider`, `LlmEngine`, `Classifier`, `MiMoBroker`, `MiMoWorker`, `F1CreationHook`, `F1CreationClient`; SystemUI & Settings hooks: `SystemUi*`, `PrioritySectionFrame`, `PriorityShadeRevealAnimator`, `KeyguardZenRow`, `LockIslandPlacement`, `SettingsEntryHook`; native HyperOS settings & management: `MainActivity`, `HyperSettingsUi`, `SummarySettingsActivity`, `ModelDownloadActivity`, `ModelCatalog`, `AboutActivity`, `LogExporter`, `ReleaseUpdate`, etc.) |
| `jni/` | MNN-LLM JNI bridge (`localai_llm_jni.cpp`) and Hexagon dispatch/greedy-sampling/projection glue (`MnnHexagon.cmake`, `HexagonProjectionFactory.cpp`, `HexagonDispatch.hpp`, `HexagonGreedy.hpp`, `HexagonGreedy.patch`, `HexagonModelRoute.hpp`) |
| `libs/` | `libxposed-api-102.jar`, plus prebuilt FastRPC interface libraries and `v73 / v75 / v79 / v81 / v83 / v85` Hexagon DSP ops libraries under `libs/hexagon/` |
| `res/` | App icons (including dark adaptive icons), localized app names, and backup rules |
| `tools/hexagon/` | Hexagon DSP ops build scripts (`build-ops.sh`, `build-v79.sh`), FastRPC probe (`device.c`), `v75` patches (`worker-pool-v75.patch`, `WorkerPoolV75.cmake`, `HvxV75Compat.h`), and package verifier (`verify.py`) |
| `tools/xposed-repo/` | Xposed Modules Repo metadata and release notes sync script (`prepare_sync.py`) |
| `tools/` | Debugging and scripting helpers (`adbw.sh`, `retry.sh`) |
| `tests/` | Host contract tests (`MiMoWorkerContractTest.java`, `run_mimo_contract_test.sh`) |
| `META-INF/xposed/` | `libxposed` API 102 metadata, entry class list, and 6 static scopes |
| `.github/workflows/release.yml` | Manual-only (`workflow_dispatch`) release pipeline that builds and verifies Hexagon + Vulkan native libraries, 16KB page alignment, dual-signed APKs, `SHA256SUMS.txt`, and automatic Xposed Modules Repo sync for stable releases |
| `docs/design.md` · `AGENTS.md` | Current architecture design, hook symbol inventory, and HyperOS UI development guidelines |

---

##### Acknowledgements

- [MNN](https://github.com/alibaba/MNN) — Alibaba's open-source high-performance on-device inference engine
- [Qwen3.5 (0.8B / 2B)](https://huggingface.co/Qwen) — Open-source on-device LLMs from Qwen (MNN quantizations provided by [taobao-mnn](https://huggingface.co/taobao-mnn) / [ModelScope MNN](https://www.modelscope.cn/organization/MNN))
- [LSPosed / libxposed](https://github.com/LSPosed/LSPosed) — Modern Android ART hooking framework
- Some early notification-group writeback and view-injection ideas drew inspiration from open-source community work (`HyperAiNotificationCloud`)

##### License

This project is licensed under the [GNU General Public License v3.0 (GPL-3.0)](LICENSE).
