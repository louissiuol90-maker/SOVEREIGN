# Sovereign — Play Store listing copy (DRAFT, not submitted)

## Title (30 chars max)
Sovereign: Phone Check

## Short description (80 chars max)
Check your phone for interception tip-offs. On-device. No data leaves it.

## Full description

Is something watching your phone?

Sovereign runs a checklist of physical tip-offs of phone data interception
and compromise — the signs Android actually lets an app read — and returns a
probability indicator (0–100%) with a traceable findings list. Every point
maps to a real check result shown on screen. Where Android blocks a check,
Sovereign says "couldn't read" and scores it zero instead of guessing.

What it checks:
• Sideloaded / unknown-source apps, named
• Apps holding microphone, camera, precise location, SMS or call-log access
• Sideloaded apps with mic/camera/SMS — flagged extra heavily
• Accessibility services and device admin apps
• Draw-over-other-apps (overlay) grants
• Active VPN and private DNS settings
• Security patch age
• Apps allowed to install unknown apps
• Microphone/camera access allowed (AppOps)
• Battery temperature and current network state
• Drop-down finding categories, category on/off toggles, trust-an-app
• Optional tower tracking log, feeding Stingray watch — a separate
  fake-base-station probability indicator with baseline learning of
  your normal cells (downgrade, unknown cell, operator mismatch,
  lonely cell, signal/timing anomalies, ping-ponging). On-device only,
  no network lookups; Android exposes no tower credentials or
  encryption status, so it cannot prove a tower genuine or fake

Honest by design:
• A probability indicator of compromise signs — not proof of interception,
  and a low score is not proof of safety. Sovereign says so in the app.
• Transparent scoring weights, shown in-app. No black box.
• Many flags have legitimate explanations; each finding says what they are.

Private by design:
• All checks run on-device. No data leaves your phone.
• No accounts, no analytics, no ads, no trackers, no network calls.
• Sovereign never reads your messages, calls, photos, audio or traffic.
• Open source — verify every claim.

Permissions: Sovereign needs to see installed apps because auditing them is
its core function. That list is processed only on your device.

## Category / tags (suggested)
Tools · Security · Privacy

## Release notes v1.2
Stingray watch: separate fake-base-station indicator, cell baseline
learning with trust/forget, optional High alert. Installs over v1.1.

## Release notes v1.0
First release: one-tap interception tip-off check, probability indicator,
traceable findings, transparent scoring, fully on-device.
