# Changelog

## [1.1.1] - 2026-12-31

### 🐛 Bug Fixes (HyperOS 4 Lock Screen)
- Added `IslandJsonPatcher` to inject `islandProperty = 0` inside `param_v2.param_island` when **Show on Lock Screen** is enabled on Permanent Island, preventing HyperOS 4 (`MIUISystemUIPlugin`) from hiding the cutout pill while locked.
- Added `keepOnKeyguard` visibility rule in `PermanentIslandManager` so the Permanent Island stays at the camera cutout on the lock screen even while active notifications/media appear as lock-screen cards (still yields cleanly when unlocked).
- Removed unused `miui.focus.lockscreen` extra, initialized lock state from `KeyguardManager` on startup, re-dispatched immediately on setting changes, and added `PermanentIslandManager.stop()` cleanup in `NotificationReaderService.onDestroy()`.
- Clarified the standard (non-fullscreen) AOD caveat in Permanent Island settings.
- Bumped version to `1.1.1` (`versionCode = 36`).

---

## [1.1.0] - 2026-12-31

### 🚀 HyperOS 4 & Android 15–17 Compatibility
- Upgraded `hyperisland_kit` from `0.4.4` to **`0.4.5`**.
- Updated Standard, Message, Media, Progress, Download, Call, Navigation, and Timer islands to use `dismissible = false`, fixing suppressed small/big capsules on **HyperOS 4 (Android 17)**.
- Added 24-hour (`86_400_000 ms`) timeout configuration on Call, Navigation, Timer, and active Download/Progress islands so HyperOS no longer kills them after 1 hour.
- Updated `DeviceUtils.isCompatibleOS()` to recognize `OS4` explicitly.
- Switched Message island tap actions to direct `contentIntent` launching (eliminating Android 15+/17 background broadcast trampoline blocks).
- Propagated source notification lock-screen visibility (`VISIBILITY_PRIVATE` / `VISIBILITY_SECRET`) onto bridged capsules.

### ✨ New Features
- **Smart Action Buttons (`SmartActionExtractor` + `SmartActionReceiver`):**
  - One-tap **Copy OTP** with smart year/currency filtering.
  - One-tap **Open Link**, **Dial Number**, and **Map Directions** pills.
- **System Status Islands (`SystemIslandsManager`):**
  - **Charging Wattage Island** with live battery % and conservative wattage estimate.
  - **System Toggles Island** (~3.2s capsule on DND, Battery Saver, Airplane Mode, Ringer Mode, Bluetooth & Wi-Fi changes).
  - Optional **USB / Wireless Debugging** indicator island.
- **New Settings Screen (`Smart Actions & System`)** under Global Settings.
- **Permanent Island Upgrades:**
  - In-place auto-recovery after accidental left swipe.
  - Optional **Show on Lock Screen** toggle (with HyperOS 4 touch-area caution note).
- **Smart Alert Controls:** Added **Float Only on First Alert** and **Less in Landscape** switches.
- **One-Tap Recovery:** Added **Restart Listener Service** (`requestRebind()`) in System Setup.

### 🐛 Bug Fixes
- Fixed critical seconds-vs-milliseconds bug in `MediaTranslator`, `ProgressTranslator`, and `DownloadTranslator` where `config.timeout` / `config.floatTimeout` were passed instead of `timeoutMs` / `floatTimeoutMs`.
- Fixed `removeOriginalNotification` to cancel the real `sbn.key` and retire orphaned group summaries.
- Fixed progress false positives on marketing discounts (e.g. `50% off`) and generic ongoing browser notifications.
- Fixed stuck call islands by tearing them down automatically when rewritten into missed/ended follow-up notifications.
- Routed all island updates (including `shouldAlertOnce`) through `ShizukuManager` so CN ROMs don't freeze after frame 1.
- Cleaned up legacy intent action names in `NotificationReaderService` (retaining database and backup import compatibility).

### 📦 Build & Distribution
- Bumped version to `1.1.0` (`versionCode = 35`).
- Verified with unit tests and signed R8 release APK build.

---

## [1.0.0] - 2026-11-13
- Initial stable public release with Media, Google Maps turn-by-turn navigation, Calls, Messages, Downloads, Permanent Island auto-restore, AMOLED Liquid Glass UI, Themes, and Shizuku CN ROM support.
