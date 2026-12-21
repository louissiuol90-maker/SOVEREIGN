# Sovereign for iOS

**Is something watching your phone? Sovereign checks the tip-offs iOS
lets an app read — and shows its working.**

This is the iOS (Apple) version of Sovereign, the Android
interception-check app in the folder above. Same idea: one tap runs a
checklist, returns a **probability indicator (0–100%)**, and every
point maps to a real finding shown on screen. Bands match Android:
**0–19 Low · 20–49 Medium · 50+ High.**

It is **not** proof of interception, and it will never pretend to be.
All checks run on-device. No accounts, no analytics, no ads, no
trackers, **no network calls** — nothing leaves your phone.

## Honest limits — iOS is a shadow of the Android version

Apple's sandbox blocks most of what the Android version audits. An
ordinary iOS app **cannot**:

- list other installed apps, or tell who installed them (no
  sideloaded-apps check, no Uninstall button)
- read other apps' permissions (mic/camera/SMS holders)
- see accessibility services, device admins, or configuration /
  MDM profiles
- see overlay ("draw over other apps") grants
- read cell-tower data (cell ID, signal, neighbours, credentials) —
  so there is **no Stingray watch on iOS**
- read mic/camera usage history, battery temperature, or a security
  patch date

Those checks appear in the app under **Couldn't read**, score 0, and
are labelled unknown — never guessed at, and unknown is not safe.
Where iOS does leave a manual route, the finding says so (e.g.
Settings → General → VPN & Device Management for profiles you don't
recognise, Settings → Privacy & Security for permissions).

A low score is **not proof of safety**; a high score is **not proof of
interception**. It's an indicator to investigate, with reasons
attached.

## What it can check

| Signal | Points |
|---|---|
| Jailbreak file visible (Cydia/Sileo/apt/sshd/`/var/jb`, …) | 15 each, cap 45 |
| App could write outside its sandbox (`/private` probe, cleaned up) | 30 |
| Jailbreak store app answers (`cydia://`, `sileo://`, `zbra://`, `filza://`) | 20 each, cap 40 |
| Injected/hooking library in-process (MobileSubstrate, Frida, …) | 25 |
| iOS major version behind current (1 / 2 / 3+) | 5 / 10 / 15 |
| System proxy set (HTTP/HTTPS/SOCKS/PAC) | 10 |
| VPN-like tunnel interface up (utun/ipsec/ppp) | 5 |
| Thermal state serious / critical | 5 / 10 |

Informational, scored 0: network type (Wi-Fi/cellular/wired,
metered/constrained) via `NWPathMonitor`; carrier name via
`CTTelephonyNetworkInfo` (often nil/`--` on newer iOS — then it's
"couldn't read", never invented); battery level/state; Low Power
Mode; device model identifier; free storage.

Notes on honesty:

- **Jailbreak checks are one-way.** Finding a jailbreak file is a
  strong signal. Finding nothing is weak evidence: the sandbox hides
  most of the filesystem and jailbreaks hide themselves.
- **Version age is a heuristic.** iOS exposes no patch date, so the
  app compares your major version against a table of expected current
  versions written in Dec 2026. That table goes stale — update
  `expectedMajor(year:)` in `Checks.swift`.
- **The VPN signal is weak on iOS.** iOS creates `utun` interfaces
  for some of its own services (e.g. iCloud Private Relay), so it
  scores 5, not Android's 8, and the finding says why.
- A proxy or VPN you chose is protection; one you didn't set is the
  flag. Each finding says so.

## Build

Needs a **Mac with Xcode** (15 or later). There is no way around
this: Apple only allows building/signing iOS apps with Xcode on
macOS. This source was written without a Mac available, so it has
not been compiled yet — first build may surface small fixes.

```sh
open SovereignIOS.xcodeproj
```

- SwiftUI, iOS 16+, Swift 5, **no third-party dependencies**.
- Bundle ID `com.arlo.sovereign.ios`. Change it if you publish under
  your own team.
- Select your team under Signing & Capabilities (automatic signing),
  pick your iPhone, Run.

### Getting it on a phone

- **Your own iPhone, free:** sign in to Xcode with any Apple ID
  (free "Personal Team"), build and run to your device. The app
  expires after **7 days** and must be reinstalled from Xcode; free
  teams are also limited in app IDs/devices.
- **TestFlight / App Store:** needs the **Apple Developer Program,
  US$99/year**, then archive and upload from Xcode. TestFlight builds
  last 90 days per build.
- **Sideloading without a Mac:** tools like AltStore / SideStore /
  Sideloadly can install an IPA signed with your Apple ID (same
  7-day expiry on a free account), but you still need an IPA built
  and signed somewhere — there is no prebuilt IPA in this repo, and
  an unsigned IPA from the internet won't install. In the EU,
  alternative app marketplaces are another route, with their own
  developer requirements.

## Layout

```
ios/
  SovereignIOS.xcodeproj/   Xcode project (shared scheme included)
  SovereignIOS/
    SovereignApp.swift      app entry
    ContentView.swift       dark UI, score, collapsible categories
    Checks.swift            every check + scoring, commented
    Info.plist              incl. LSApplicationQueriesSchemes for
                            the jailbreak-store probes
    Assets.xcassets/        app icon + accent colour
```

## Licence

MIT — see [../LICENSE](../LICENSE).
