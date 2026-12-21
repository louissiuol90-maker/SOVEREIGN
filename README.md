> ## ⬇️ Download Sovereign v1.3 (latest)
> **[Sovereign-v1.3.apk](https://github.com/louissiuol90-maker/SOVEREIGN/releases/download/v1.3/Sovereign-v1.3.apk)** — Uninstall sideloaded apps straight from a finding. This is the current version. Older versions are superseded.

# Sovereign

**Is something watching your phone? Sovereign checks the physical tip-offs — and shows its working.**

Sovereign is a small, honest Android audit app. One tap runs a checklist of
compromise signs that Android actually lets an ordinary app read, then returns
a **probability indicator (0–100%)** with a traceable findings list: every
point maps to a real check result shown on screen.

It is **not** proof of interception, and it will never pretend to be. Where
Android blocks a check, Sovereign says "couldn't read", scores it 0, and
lists it as unknown instead of inventing a value.

## Privacy — the whole point

- **All checks run on-device. No data leaves your phone.**
- No accounts, no analytics, no ads, no trackers, no network calls.
- Sovereign does not read your messages, calls, photos, audio, or traffic.
  It asks Android *about* other apps (installer, permissions, special-access
  grants) — it never reads their content.
- Open source, so you can verify every claim above.

## What it checks

1. **Sideloaded / unknown-source apps** — non-system apps installed outside a
   recognised app store (installer unknown counts), named.
2. **Dangerous permissions** — non-system apps granted microphone, camera,
   precise location, read/receive SMS, or call log. Sideloaded apps holding
   mic/camera/SMS are flagged extra heavily: that's the classic
   interception profile.
3. **Accessibility services** — non-system services flagged heavily;
   accessibility can read screen content and inject taps.
4. **Device admin apps** — non-system admins flagged; they can enforce
   policy and resist uninstall.
5. **Draw over other apps** — overlay grants for non-system apps
   (fake login screens, tapjacking).
6. **Active VPN** — flagged with a note that a VPN you chose is protection;
   one you didn't install can route all traffic elsewhere.
7. **Private DNS** — a set private-DNS hostname is flagged (legitimate if
   you set it; otherwise it can redirect lookups).
8. **Security patch age** — scored if the patch is over 6 months old, more
   if over 12.
9. **Install unknown apps** — non-system apps allowed to install other apps.
10. **Microphone/camera access allowed** — via AppOps. This means access is
    *permitted*, not recently used. Recent-use history is restricted by
    Android to system apps, so Sovereign lists it as "couldn't read" and
    points you to Settings → Privacy → Privacy dashboard.
11. **Battery** — level, temperature, charging state. Heat while idle is a
    weak signal only, and scored that way.
12. **Current network** — transport (Wi-Fi/mobile/VPN), operator and roaming.
    Informational, scored 0.

## Your controls (v1.1)

- **Drop-down categories** — findings are grouped into collapsible cards
  (Sideloaded apps, Permissions, Accessibility, Device admins, Overlays,
  Install unknown apps, VPN & DNS, Security patch, Battery,
  Network & tower, Couldn't read). Each header shows worst-severity dot,
  finding count and points. Red/warning categories start expanded; OK
  ones start collapsed. Tap to open/close.
- **Rescan** — rerun the check any time.
- **Category toggles** — Settings lets you turn any check category off.
  Off categories are skipped and excluded from the score, and shown as
  "off". Saved on-device.
- **Trust an app** — app-specific findings have a "Trust this app" button.
- **Uninstall a sideloaded app (v1.3)** — sideloaded-app findings also
  have an "Uninstall" button beside Trust. It asks Android to uninstall
  that app; Android always shows its own confirmation first, so nothing
  is deleted silently. Sovereign rescans when you come back.
  Trusted apps are excluded from scoring and listed in Settings, where
  you can un-trust them. Per-app points stop at each category cap;
  trusting an app lets the next flagged app take its points on rescan.
- **No sensitivity multiplier** — deliberately. The published weights are
  the whole story; a multiplier would make scores incomparable and less
  honest. Control comes from toggles + trust instead.

## Tower tracking (v1.1)

Optional, off by default. Turn it on in the Tower tracking card and
Sovereign polls serving-cell info every 10 seconds **while the app is
open**, appending a log entry whenever operator, network type
(LTE/NR/etc), cell ID (CI/NCI), TAC/LAC or roaming state changes, with
timestamp and signal dBm. The log is a local file in app storage; view
the latest entries in-app, clear it, or share it via the Android share
sheet.

**Honest limit:** Android exposes no tower credentials or authentication
result to ordinary apps. The log shows *that* your serving cell changed —
it cannot prove a tower is genuine or fake. The log itself is log-only;
since v1.2 the same polls also feed Stingray watch (below), a separate
score.

## Stingray watch (v1.2)

A **separate** probability indicator for fake-base-station (IMSI catcher)
tip-offs, in its own card under the main score. It runs off tower
tracking polls (10 s, foreground only) and scores only on-device cell
data — **no network lookups**. With tracking off or permissions denied
it shows "—", not 0.

Each poll reads the extended serving-cell snapshot Android exposes:
cell ID (CI/NCI), TAC/LAC, PCI, channel (EARFCN/NRARFCN/ARFCN/UARFCN),
MCC/MNC, operator, network type/generation, signal dBm, LTE timing
advance, roaming, plus neighbouring cells (ID/PCI/signal) where the
device reports them. Unknown fields show "—", never invented values.

**Baseline learning:** seen cells are stored locally with first/last
seen, poll count, days seen and signal range. A cell seen on 3+
separate days — or one you mark **Trust cell** — counts as known.
Trust / Forget per cell and Clear baseline are in the Stingray watch
card. Unknown-cell scoring only starts once the baseline has 5+ known
cells; before that the card says "baseline still learning" and scores
that rule 0.

| Stingray signal | Points |
|---|---|
| Operator mismatch (serving MCC/MNC ≠ SIM, not roaming) | 30 |
| Downgrade to 2G / 3G (baseline or last-24h log shows 4G/5G) | 25 / 15 |
| Unknown cell (+10 more if tracking area also unknown) | 15 (+10) |
| Very strong signal (≥ −60 dBm) from unknown cell | 15 |
| Signal >20 dB above a known cell's recorded max | 10 |
| Rapid ping-ponging (4+ serving changes / 10 min) | 15 |
| Short-lived unknown cell (<3 min, last hour, back to known) | 15 |
| Lonely cell — no neighbours (only if device reports neighbours at all) | 10 |
| Timing-advance / signal mismatch (weak indicator) | 5 |

Capped at 100. Bands: **0–19 Low · 20–49 Medium · 50+ High.** Optional
"Alert me on High" posts a local notification (max once per 30 min);
notification permission is requested only if you turn it on.

**Honest limits:** Android exposes no encryption/cipher status, no
tower credentials and no baseband logs to ordinary apps. A well-mimicked
LTE stingray may show nothing at all, and every rule above has innocent
explanations (dead spots, rural coverage, dual SIM, standing next to a
tower). Indicator, not proof.

*Future idea, not in v1.2:* optional, opt-in checking of cell IDs
against a public tower database (e.g. OpenCellID). That would mean
network lookups, so it would be off by default and clearly labelled —
the no-network promise stands until then.

## Scoring

Transparent weighted sum, capped at 100. Bands: **0–19 Low · 20–49 Medium ·
50+ High.**

| Signal | Points |
|---|---|
| Non-system accessibility service | 20 each, cap 40 |
| Non-system device admin | 15 each, cap 30 |
| Sideloaded app with mic/camera/SMS | 8 each, cap 24 |
| Sideloaded app (any) | 3 each, cap 12 |
| Draw-over-apps grant (non-system) | 4 each, cap 12 |
| Install-unknown-apps grant (non-system) | 5 each, cap 15 |
| Active VPN | 8 |
| Private DNS hostname set | 6 |
| Security patch >12 months / >6 months | 15 / 8 |
| Dangerous-permission holders | 1 per 5 apps, cap 5 |
| Battery ≥40 °C / ≥35 °C | 5 / 2 |

Checks Android blocks score 0 and appear under **Couldn't read**.

## Honest limits

- No ordinary Android app can see other apps' traffic, process memory,
  packet interception, or AppOps usage history. Sovereign doesn't claim to.
- A low score is **not proof of safety**; a high score is **not proof of
  interception**. It's an indicator to investigate, with reasons attached.
- Many flags have legitimate explanations (chat-head overlays, a VPN you
  chose, a work device admin). Sovereign says so in each finding.

## Permissions

- `QUERY_ALL_PACKAGES` — **essential to the core function.** Sovereign's
  whole job is auditing installed apps: who installed them, what dangerous
  permissions they hold, and what special access they've been granted.
  Android 11+ package-visibility rules would otherwise hide most apps from
  that audit, making the check meaningless. The list is processed only
  on-device and never transmitted. This justification is also stated in
  the app itself.
- `ACCESS_NETWORK_STATE` — normal permission, to read current transport,
  VPN and private-DNS state. Sovereign does not inspect traffic.
- `POST_NOTIFICATIONS` — **Stingray watch High alert only**, requested
  at runtime only when you turn "Alert me on High" on.
- `READ_PHONE_STATE` + `ACCESS_FINE_LOCATION` — **tower tracking /
  Stingray watch only**,
  requested at runtime only when you turn tracking on. Android requires
  both to read serving-cell info (`TelephonyManager.allCellInfo`).
  Sovereign does not use location for anything else and never transmits
  it. Deny them and tracking simply stays off; the score is unaffected.

No contacts, no storage, no microphone/camera/SMS permissions for
Sovereign itself.

## Install

Download the APK from the [latest release](../../releases) and install it
(you may need to allow installs from your browser/files app). Sovereign is
a separate package (`com.arlo.sovereign`) and installs alongside other apps
without replacing anything.

## Build

Kotlin, single activity, minSdk 26, target/compileSdk 35, AGP 8.5.2,
Kotlin 2.0.20, JDK 17, Gradle 8.7.

```sh
gradle assembleDebug
```

CI (GitHub Actions) builds `app-debug` on every push to `main`.

## iOS (Apple) version

Source is in [`ios/`](ios/README.md) — SwiftUI, same honest scoring,
but iOS sandboxing blocks most deep checks (no listing other apps,
permissions, accessibility or tower data). It checks jailbreak signs,
VPN/proxy, iOS version, thermal state and network type instead.
Building it needs a Mac + Xcode; see `ios/README.md`.

## Version

v1.3 — Uninstall button on sideloaded-app findings (Trust stays).

v1.2 — Stingray watch: separate fake-base-station indicator, baseline learning, trust/forget cells, High alert.

v1.1 — drop-down categories, rescan, category toggles, trust-an-app, tower tracking (log-only).

v1.0 — first public release.

## Licence

MIT — see [LICENSE](LICENSE).
