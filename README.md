<p align="center">
  <img src="screenshots/logo.png" width="144" alt="HyperCapsule app icon" />
</p>

<h1 align="center">HyperCapsule</h1>

<p align="center">
  <strong>Turn Xiaomi HyperOS 3 &amp; HyperOS 4 into a true iPhone-style Dynamic Island — No Root, Free &amp; Open Source.</strong>
  <br />
  Live Music · Google Maps · Calls · One-Tap OTP Copy · Charging Wattage · System Toggles · Permanent Island
</p>

<p align="center">
  <a href="https://github.com/VaibhLabs/HyperCapsule/releases/latest">
    <img src="https://img.shields.io/github/v/release/VaibhLabs/HyperCapsule?style=for-the-badge&color=FF7A18&label=Download%20APK&logo=android&logoColor=white" alt="Latest Release" />
  </a>
  <a href="https://github.com/VaibhLabs/HyperCapsule/releases">
    <img src="https://img.shields.io/github/downloads/VaibhLabs/HyperCapsule/total?style=for-the-badge&color=30D158&label=Downloads" alt="Total Downloads" />
  </a>
  <a href="https://github.com/VaibhLabs/HyperCapsule/stargazers">
    <img src="https://img.shields.io/github/stars/VaibhLabs/HyperCapsule?style=for-the-badge&color=FFD60A&label=Stars" alt="GitHub Stars" />
  </a>
  <img src="https://img.shields.io/badge/HyperOS-3%20%26%204%20Ready-0A84FF?style=for-the-badge" alt="HyperOS 3 & 4 Ready" />
  <img src="https://img.shields.io/badge/License-Apache--2.0-lightgrey?style=for-the-badge" alt="Apache 2.0 License" />
</p>

<p align="center">
  <a href="https://github.com/VaibhLabs/HyperCapsule/releases/latest"><strong>⬇️ Download v1.1.1 APK</strong></a>
  &nbsp;·&nbsp;
  <a href="#-60-second-setup-hyperos-3--4">Setup Guide</a>
  &nbsp;·&nbsp;
  <a href="https://github.com/VaibhLabs/HyperCapsule/discussions">Community</a>
  &nbsp;·&nbsp;
  <a href="https://github.com/VaibhLabs/HyperCapsule/issues">Report Bug</a>
</p>

<p align="center">
  <sub>⭐ If HyperCapsule upgrades your Xiaomi / POCO / Redmi, please <strong>Star this repo</strong> so more people can find it!</sub>
</p>

---

## 📱 Screenshots

<p align="center">
  <img src="screenshots/home.png" width="175" alt="HyperCapsule home screen" />
  <img src="screenshots/creator.png" width="175" alt="HyperCapsule customization hub" />
  <img src="screenshots/theme_creator.png" width="175" alt="HyperCapsule theme creator" />
  <img src="screenshots/widget_picker.png" width="175" alt="HyperCapsule widget picker" />
</p>
<p align="center">
  <img src="screenshots/island_example.png" width="220" alt="HyperCapsule live capsule preview" />
</p>

---

## 🔥 Why HyperCapsule?

By default, Xiaomi's Super Island only supports a handful of built-in system apps. **HyperCapsule** unlocks the full Dynamic Island experience for your everyday apps — with a sleek AMOLED Liquid Glass UI, zero bloat, and zero ads.

| Feature | What You Get |
| :--- | :--- |
| **🚀 HyperOS 3 & 4 Ready** | Works across Global, India, EEA & Taiwan ROMs (optional Shizuku mode for China ROMs) |
| **⚡ Smart Action Pills** | One-tap **Copy OTP**, **Open Links**, **Dial Numbers**, and **Map Directions** right on the island |
| **🔋 Charging Wattage Island** | Live battery % and estimated wattage capsule when you plug in your charger |
| **🎛️ System Toggles Island** | Clean capsule confirmations for Wi-Fi, Bluetooth, DND, Battery Saver, Airplane & Ringer |
| **🗺️ Turn-by-Turn Navigation** | Apple-style green Navigation Island for **Google Maps** & **Waze** (24h lifetime, won't die at 1h) |
| **🎵 Music & Media Capsule** | Album art, dynamic color matching, clean media state tracking (auto-hides when paused) |
| **📞 Calls & Timers** | Live call duration timer, answer/decline controls, auto-dismiss on missed/ended call |
| **💬 Messages & Inline Reply** | WhatsApp, Telegram & SMS capsules with direct app launch & lock-screen privacy respect |
| **🏝️ Permanent Island** | Always-on ambient pill with swipe-away auto-recovery & optional Lock Screen mode |
| **🎬 Smarter Alert Controls** | **Float only on first alert** & **Less in landscape** so games and videos stay uninterrupted |
| **🎨 Theme Engine & Backups** | Dynamic icon colors, custom shapes, offsets, Liquid Glass styling & `.zip` backup/restore |
| **🛠️ Zero Root + Self-Healing** | One-tap **Restart Listener Service** rebind in System Setup if HyperOS kills background access |

---

## 🆕 What's New in v1.1.1

- **Fixed Lock Screen Permanent Island on HyperOS 4:** Now injects `islandProperty: 0` directly into `miui.focus.param.param_v2.param_island` when **Show on Lock Screen** is enabled (posted while the screen is on so HyperOS exempts the pill from keyguard hiding), and keeps holding the camera cutout while locked even when media/notifications move to lock-screen cards.
- **Cleaner Permanent Island Lifecycle:** Checks initial keyguard state on startup, re-dispatches immediately when toggling lock-screen mode, and cancels pending dispatch jobs cleanly on service shutdown.

### Previous: v1.1.0

- **HyperOS 4 Compatibility Patch:** Resolved island suppression on HyperOS 4 (Android 17) for Standard, Message, Media, Progress, Download, Call, Navigation, and Timer islands.
- **Fixed Timer & Float Duration Units:** Corrected millisecond conversion in Media, Progress, and Download translators so heads-up banners stay visible for the exact duration you choose.
- **24-Hour Call & Navigation Lifetimes:** Long calls and road trips no longer disappear after HyperOS's 1-hour default limit.
- **Smart Action Buttons:** Automatic **Copy OTP**, **Open Link**, **Dial**, and **Directions** pills inside notifications.
- **System Status Islands:** New **Charging Wattage**, **System Toggles**, and optional **USB / Wireless Debugging** islands.
- **Permanent Island Upgrades:** Auto-recovery after accidental left swipe + optional **Show on Lock Screen** switch (with HyperOS 4 touch-area note).
- **Engine Reliability:** Direct activity tap launching (Android 15+/17 safe), real `sbn.key` removal with orphan summary cleanup, lock-screen privacy propagation, discount `%` progress false-positive guard, call follow-up teardown, Shizuku update routing for CN ROMs, and upgraded `hyperisland_kit` **0.4.5**.
- **One-Tap Service Recovery:** New **Restart Listener Service** action inside System Setup.

---

## 📲 60-Second Setup (HyperOS 3 & 4)

1. Download the latest APK from **[Releases](https://github.com/VaibhLabs/HyperCapsule/releases/latest)** and install it.
2. Open **HyperCapsule → System Setup** and enable:
   - **Notification Access**
   - **Post Notifications**
   - **Focus / Featured Notifications** (required by HyperOS to render capsules)
   - **Autostart** + **Battery: No Restrictions**
3. **China ROM users:** Install & start **Shizuku**, then enable the CN ROM workaround in Engine Settings.
4. Pick your favorite apps in **Home → Library** (Google Maps & Waze work out of the box!).

> 💡 **Tips & Troubleshooting**
> - *Islands stopped appearing?* Open **System Setup → Restart Listener Service** for an instant reconnect.
> - *HyperOS 4 touch quirk?* If enabling **Permanent Island** causes unresponsive touch areas near the top/sides on HyperOS 4 (Android 17), keep **Show on Lock Screen** or **Permanent Island** disabled until Xiaomi ships a system patch.
> - *Can I use this on POCO / Redmi?* Yes — any Xiaomi, POCO, or Redmi running HyperOS 3 or HyperOS 4.

---

## ❓ FAQ

<details>
<summary><strong>Does HyperCapsule require Root?</strong></summary>
No. Global, India, EEA, and Taiwan ROMs work 100% without root. Only China ROMs need optional Shizuku.
</details>

<details>
<summary><strong>Is it safe and privacy-friendly?</strong></summary>
Yes. All notification processing, Smart Action extraction (OTP/links/numbers), and charging telemetry happen strictly offline on your device. No analytics, no ads, no tracking servers. See <a href="PRIVACY_POLICY.md">PRIVACY_POLICY.md</a>.
</details>

<details>
<summary><strong>Why didn't an app show up on the island?</strong></summary>
Make sure the app is toggled ON in HyperCapsule, **Focus / Featured Notifications** is enabled for HyperCapsule in HyperOS settings, and **Battery Saver** is set to **No Restrictions**.
</details>

---

## 💻 Build from Source

```bash
git clone https://github.com/VaibhLabs/HyperCapsule.git
cd HyperCapsule
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

Windows PowerShell:

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```

Debug APKs are generated in `app/build/outputs/apk/debug/`. Release signing credentials are strictly kept out of version control (`BUILDING.md`).

---

## 📂 Project Structure

```text
HyperCapsule/
├── app/src/main/java/com/hypercapsule/app/
│   ├── data/          # Room persistence, preferences & themes
│   ├── integration/   # Shizuku & HyperOS integrations
│   ├── models/        # Configuration & domain models
│   ├── receiver/      # Boot, InlineReply & SmartAction receivers
│   ├── service/       # Notification, Permanent Island, System Islands & translators
│   ├── ui/            # Jetpack Compose Liquid Glass UI & Navigation 3
│   └── util/          # SmartActionExtractor, DeviceUtils, BackupManager & helpers
├── screenshots/       # Showcase assets
├── .github/           # Issue templates & CI workflows
└── LICENSE / NOTICE   # Apache-2.0 license & attribution notices
```

---

## 🤝 Contributing & Community

- 💬 **Ideas & Showcases:** [GitHub Discussions](https://github.com/VaibhLabs/HyperCapsule/discussions)
- 🐛 **Bugs & Device Reports:** [GitHub Issues](https://github.com/VaibhLabs/HyperCapsule/issues)
- 📧 **Support:** `riftarc.official@gmail.com`
- 📖 **Guide:** [CONTRIBUTING.md](CONTRIBUTING.md)

## 📜 License & Attribution

Licensed under the **Apache License 2.0** — see [LICENSE](LICENSE), [NOTICE](NOTICE), and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

<p align="center">
  <sub>Built with ❤️ in India by <a href="https://github.com/VaibhLabs">VaibhLabs</a></sub>
</p>
