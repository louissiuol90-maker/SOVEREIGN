# Sovereign — Privacy Policy (DRAFT, not submitted)

Last updated: [date of publication]

Sovereign is an on-device Android audit app. It checks signs of possible
phone compromise (such as sideloaded apps, dangerous permissions,
accessibility services, device admins, overlays, VPN and private-DNS state,
security patch age, and battery temperature) and shows a probability
indicator with reasons.

## Data collection

**Sovereign collects no data. Nothing leaves your device.**

- No personal data is collected, transmitted, or shared. Settings
  (category toggles, trusted apps, Stingray alert toggle), and — only
  if you turn tower tracking on — a serving-cell log, a cell baseline
  (cells seen, days, signal range, trusted cells) and a cell-change
  event list for Stingray watch, are stored locally in app storage
  on your device and never transmitted unless you share the log
  yourself via the share sheet.
- No accounts, no analytics, no advertising, no trackers.
- Sovereign makes no network calls.
- Sovereign does not read messages, calls, photos, audio, files, or network
  traffic. It reads only app metadata Android exposes (installer, granted
  permissions, special-access grants) and device state (network transport,
  battery), processes it in memory on-device to produce the report you see,
  and discards it when you close the app.

## Permissions

- **Query all packages**: required for Sovereign's core function — auditing
  installed apps. The installed-app list is processed only on-device and is
  never transmitted.
- **Access network state**: to read current network transport, VPN and
  private-DNS state. Traffic is not inspected.
- **Post notifications** (optional, runtime, Stingray watch High alert
  only): requested only if you turn "Alert me on High" on.
- **Read phone state + precise location** (optional, runtime, tower
  tracking / Stingray watch only): Android requires both to read serving-cell info.
  Location is not used for anything else and is never transmitted.
  Deny them and tracking stays off.

## Children

Sovereign does not collect data from anyone, including children.

## Changes

If this policy changes, the updated version will be published with the app
listing and in the source repository. Because Sovereign collects nothing,
changes can only ever describe continued non-collection unless a future
version's listing says otherwise before you install it.

## Contact

[contact email to be added before publication]
