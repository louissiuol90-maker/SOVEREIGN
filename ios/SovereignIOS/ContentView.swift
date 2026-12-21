import SwiftUI

// Dark UI matching the Android app: #101418 background, teal accent.
private let bg = Color(red: 0x10 / 255, green: 0x14 / 255, blue: 0x18 / 255)
private let card = Color(red: 0x1B / 255, green: 0x22 / 255, blue: 0x2B / 255)
private let accent = Color(red: 0x26 / 255, green: 0xA6 / 255, blue: 0x9A / 255)
private let red = Color(red: 0xE5 / 255, green: 0x39 / 255, blue: 0x35 / 255)
private let orange = Color(red: 0xFB / 255, green: 0x8C / 255, blue: 0x00 / 255)
private let grey = Color(red: 0x78 / 255, green: 0x90 / 255, blue: 0x9C / 255)
private let muted = Color(red: 0x90 / 255, green: 0xA4 / 255, blue: 0xAE / 255)

private func severityColor(_ s: Severity) -> Color {
    switch s {
    case .ok: return accent
    case .info: return grey
    case .warn: return orange
    case .red: return red
    case .unknown: return grey
    }
}

struct ContentView: View {
    @State private var report: Report?
    @State private var scanning = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text("Sovereign")
                    .font(.largeTitle.bold())
                    .foregroundColor(.white)
                Text("Is something watching your phone? Sovereign " +
                     "checks the tip-offs iOS lets an app read — and " +
                     "shows its working.")
                    .foregroundColor(muted)

                scoreCard
                honestyCard

                if let report {
                    ForEach(Category.allCases, id: \.self) { category in
                        let items = report.findings.filter {
                            $0.category == category
                        }
                        if !items.isEmpty {
                            categoryCard(category, items: items)
                        }
                    }
                }

                Button(action: rescan) {
                    Text(scanning ? "Scanning…" : "Rescan")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                }
                .background(accent)
                .foregroundColor(.white)
                .cornerRadius(12)
                .disabled(scanning)
            }
            .padding(16)
        }
        .background(bg.ignoresSafeArea())
        .task { if report == nil { await scan() } }
    }

    private var scoreCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let report {
                let color = report.band == "High" ? red
                    : (report.band == "Medium" ? orange : accent)
                HStack(alignment: .firstTextBaseline) {
                    Text("\(report.score)%")
                        .font(.system(size: 44, weight: .bold))
                        .foregroundColor(color)
                    Text(report.band)
                        .font(.title3.bold())
                        .foregroundColor(color)
                    Spacer()
                    Text("probability indicator")
                        .font(.caption)
                        .foregroundColor(muted)
                }
                ProgressView(value: Double(report.score), total: 100)
                    .tint(color)
                Text("0–19 Low · 20–49 Medium · 50+ High. Every point " +
                     "maps to a finding below.")
                    .font(.caption)
                    .foregroundColor(muted)
            } else {
                Text("Scanning…").foregroundColor(muted)
            }
        }
        .padding(16)
        .background(card)
        .cornerRadius(14)
    }

    private var honestyCard: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Honest limits on iOS")
                .font(.headline)
                .foregroundColor(.white)
            Text("iOS blocks the deep checks the Android version " +
                 "does: no listing other apps, their permissions, " +
                 "accessibility services, device admins, overlays, " +
                 "or cell towers. Those are listed under \"Couldn't " +
                 "read\" and score 0 — unknown, not safe. This score " +
                 "is an indicator, not proof. A low score is not " +
                 "proof of safety; a high score is not proof of " +
                 "interception. Everything runs on-device: no " +
                 "accounts, no analytics, no network calls, no data " +
                 "leaves your phone.")
                .font(.subheadline)
                .foregroundColor(muted)
        }
        .padding(16)
        .background(card)
        .cornerRadius(14)
    }

    private func categoryCard(_ category: Category,
                              items: [Finding]) -> some View {
        let points = items.reduce(0) { $0 + $1.points }
        let worst: Severity = items.contains { $0.severity == .red }
            ? .red
            : (items.contains { $0.severity == .warn } ? .warn
               : (items.contains { $0.severity == .ok } ? .ok : .info))
        return DisclosureGroup {
            VStack(alignment: .leading, spacing: 12) {
                ForEach(items) { finding in
                    VStack(alignment: .leading, spacing: 3) {
                        Text(finding.title +
                             (finding.points > 0
                              ? "  (+\(finding.points))" : ""))
                            .font(.subheadline.bold())
                            .foregroundColor(.white)
                        Text(finding.detail)
                            .font(.subheadline)
                            .foregroundColor(muted)
                    }
                }
            }
            .padding(.top, 8)
        } label: {
            HStack(spacing: 8) {
                Circle()
                    .fill(severityColor(worst))
                    .frame(width: 10, height: 10)
                Text(category.rawValue)
                    .font(.headline)
                    .foregroundColor(.white)
                Spacer()
                Text("\(items.count) finding" +
                     (items.count == 1 ? "" : "s") +
                     (points > 0 ? " · +\(points)" : ""))
                    .font(.caption)
                    .foregroundColor(muted)
            }
        }
        .padding(16)
        .background(card)
        .cornerRadius(14)
        .accentColor(muted)
    }

    private func rescan() {
        Task { await scan() }
    }

    private func scan() async {
        scanning = true
        report = await Checks.run()
        scanning = false
    }
}
