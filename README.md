# Accessibility Switch Widget (`v1.0.0`)

A lightweight, no-root Android app and home-screen / lock-screen switch widget that lets you **turn all Android Accessibility Services OFF in one tap** so strict banking and e-wallet apps and **restore every service automatically** — either with one tap or automatically when you close your banking app.

---

## Visual Overview

### Home Screen, iOS 27 Liquid Glass & Samsung Lock Screen Widgets

| Widget Style | Highlights |
| :--- | :--- |
| **System Default** | Clean Material You surface adapting to light/dark theme (`values-v31` / `values-night-v31`). |
| **Samsung Frosted Glass** | Soft translucent One UI frosted card & pill track with luminous border. |
| **iOS 27 Liquid Glass** | Uniformly diffused optical glass with **fixed vertical overhead & bottom specular highlights**, **darkened outer contour**, customizable **Tinted ↔ Clear** & **Reflective** sliders, **dense bouncy squish**, and **dropped-liquid splash** effects. |
| **Samsung Lock Screen & AOD** | Dedicated lightweight `keyguard` / `lockAndAod` pill widget that toggles accessibility directly from the Samsung Lock Screen without unlocking. |

---

### 3-Tab Material 3 App UI

![3-Tab App UI Showcase](docs/images/app_ui_showcase.jpg)

1. **Home:** Tap-anywhere Hero Master Switch, live `ON` / `Bank Safe` status badge, quick shortcut chips, **Banking Auto-Pause** toggle & protected-apps row, plus a smart 1-tap ADB setup banner that automatically hides once permission is granted.
2. **Widget Studio:** Unclipped wallpaper preview stage with **Card / Button** toggle, 3-theme selector, iOS 27 Liquid Glass controls (`Transparency · Tinted ↔ Clear`, `Reflective`, `Squishy when pressed`, `Dropped liquid when pressed`), and 1-tap widget pinning.
3. **Services & Setup:** Full list of **all installed user & system accessibility services** (with `ACTIVE` badges and live selection counter) plus the copyable ADB command and quick system settings buttons.

---

### Banking Auto-Pause Workflow

![How Banking Auto-Pause Works](docs/images/banking_autopause_flow.jpg)

> **Why no AccessibilityService is used for Banking Auto-Pause:**
> Using an `AccessibilityService` to detect banking apps would defeat the purpose, because banking apps block accessibility services! Instead, `BankingAutoGuardService` uses Android's `UsageStatsManager` (`PACKAGE_USAGE_STATS`) in a lightweight `specialUse` foreground service to detect when a selected banking app enters the foreground, pauses all accessibility services, ignores transient biometric/system overlays, and automatically restores your saved services **1.5 seconds** after you leave the banking app.

---

## Requirements & Build Instructions

- **Android SDK:** `compileSdk 35`, `targetSdk 35`, `minSdk 26` (Android 8.0+)
- **Toolchain:** JDK 17+, Gradle 8.8+, Android Gradle Plugin `8.5.2`, Kotlin `1.9.24`

### Build & Run Unit Tests

```bash
# Run all 16 JVM unit tests and build the debug APK
gradle testDebugUnitTest assembleDebug --no-daemon
```

The built APK is output to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

---

## Device Setup Guide

### 1. One-Time ADB Permission (Unlocks 1-Tap Switching — No Root Needed)

Android protects `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`. Grant `WRITE_SECURE_SETTINGS` once via USB debugging (or Wireless Debugging / Shizuku / LADB). **This persists across reboots and app updates.**

```bash
adb shell pm grant com.accessibilityswitch.widget android.permission.WRITE_SECURE_SETTINGS
```

### 2. Enable Banking Auto-Pause

1. Open **Accessibility Switch → Home**.
2. Tap **Protected Banking Apps** and pick your banking / e-wallet apps (e.g., GCash, BPI, BDO, Maya).
3. Tap **Grant Usage Access Permission** and enable **Accessibility Switch**.
4. Turn on the **Banking Auto-Pause** switch.

### 3. Add Widgets (Home Screen & Samsung Lock Screen)

- **Home Screen:** Open the **Widget** tab → pick **System**, **Frosted**, or **Liquid iOS 27** → customize sliders/toggles → tap **Add Card Widget** or **Add Mini Button**.
- **Samsung Lock Screen / AOD (One UI 6.1+ / 7 / 8 or Good Lock LockStar):**
  1. Press and hold an empty area on your **Lock Screen**.
  2. Tap **+ Widgets** → choose **Accessibility Switch (Lock Screen)** (or Card/Button).
  3. Tap **Done**.

```text
Made by Stein
```
