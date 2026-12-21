import Foundation
import UIKit
import Network
import CoreTelephony
import MachO
import Darwin
import CFNetwork

// Sovereign for iOS — honest checks only.
//
// iOS sandboxing blocks most of what the Android version audits: an
// ordinary iOS app cannot list other apps, their permissions,
// accessibility services, device admins / configuration profiles,
// overlays, or cell-tower details. Those appear under "Couldn't read",
// score 0, and are never guessed at.
//
// Everything below is a real, public API reading. No network calls,
// no analytics, nothing leaves the phone.

enum Severity {
    case ok, info, warn, red, unknown
}

enum Category: String, CaseIterable {
    case jailbreak = "Jailbreak signs"
    case system = "iOS version"
    case network = "Network, VPN & proxy"
    case battery = "Battery & heat"
    case device = "Device"
    case unknown = "Couldn't read"
}

struct Finding: Identifiable {
    let id = UUID()
    let severity: Severity
    let title: String
    let detail: String
    let points: Int
    let category: Category
}

struct Report {
    let score: Int
    let band: String // Low / Medium / High, same bands as Android
    let findings: [Finding]
}

enum Checks {

    static func run() async -> Report {
        var findings: [Finding] = []
        findings += jailbreakChecks()
        findings += await urlSchemeChecks()
        findings += systemChecks()
        findings += networkChecks()
        findings += await pathChecks()
        findings += carrierChecks()
        findings += await batteryChecks()
        findings += deviceChecks()
        findings += blockedChecks()

        let score = min(100, findings.reduce(0) { $0 + $1.points })
        let band = score >= 50 ? "High" : (score >= 20 ? "Medium" : "Low")
        return Report(score: score, band: band, findings: findings)
    }

    // MARK: - Jailbreak signs

    /// Paths that only exist on jailbroken devices. The sandbox hides
    /// most of the filesystem, so "not found" is weak evidence — a
    /// modern jailbreak can hide all of these. Found = strong signal.
    private static let jailbreakPaths = [
        "/Applications/Cydia.app",
        "/Applications/Sileo.app",
        "/Applications/Zebra.app",
        "/Library/MobileSubstrate/MobileSubstrate.dylib",
        "/usr/lib/libhooker.dylib",
        "/usr/lib/libsubstitute.dylib",
        "/usr/sbin/sshd",
        "/usr/bin/ssh",
        "/etc/apt",
        "/private/var/lib/apt",
        "/var/jb", // rootless jailbreak prefix
        "/bin/bash",
    ]

    private static func jailbreakChecks() -> [Finding] {
        var out: [Finding] = []
        let fm = FileManager.default
        let found = jailbreakPaths.filter { fm.fileExists(atPath: $0) }
        if found.isEmpty {
            out.append(Finding(
                severity: .ok,
                title: "No jailbreak files visible",
                detail: "None of the usual jailbreak paths are visible " +
                    "from inside the sandbox. That is not proof the " +
                    "device is stock — the sandbox hides most of the " +
                    "filesystem and jailbreaks can hide themselves.",
                points: 0, category: .jailbreak))
        } else {
            var remaining = 45
            for path in found {
                let pts = min(15, remaining); remaining -= pts
                out.append(Finding(
                    severity: .red,
                    title: "Jailbreak file present: \(path)",
                    detail: "This path does not exist on a stock iPhone. " +
                        "A jailbroken device lets any app escape the " +
                        "sandbox and intercept other apps' data." +
                        (pts > 0 ? " +\(pts)" : " (cap reached, +0)"),
                    points: pts, category: .jailbreak))
            }
        }

        // Writing outside the sandbox should be impossible on stock iOS.
        let probe = "/private/sovereign_write_test.txt"
        if fm.createFile(atPath: probe, contents: Data("test".utf8)) {
            try? fm.removeItem(atPath: probe)
            out.append(Finding(
                severity: .red,
                title: "App could write outside its sandbox",
                detail: "Sovereign created a file at \(probe) (and " +
                    "deleted it). Stock iOS forbids this; it means the " +
                    "sandbox is broken, i.e. jailbroken. +30",
                points: 30, category: .jailbreak))
        } else {
            out.append(Finding(
                severity: .ok,
                title: "Sandbox write test blocked",
                detail: "Writing to /private was refused, as stock " +
                    "iOS should. Weak evidence only — see above.",
                points: 0, category: .jailbreak))
        }

        // Injected tweak libraries show up in the loaded-image list.
        let markers = ["MobileSubstrate", "Substitute", "libhooker",
                       "TweakInject", "Frida", "cycript", "ellekit"]
        var injected: [String] = []
        for i in 0..<_dyld_image_count() {
            guard let cName = _dyld_get_image_name(i) else { continue }
            let name = String(cString: cName)
            if markers.contains(where: { name.contains($0) }) {
                injected.append(name)
            }
        }
        if injected.isEmpty {
            out.append(Finding(
                severity: .ok,
                title: "No injected libraries in this process",
                detail: "No tweak/hooking libraries (MobileSubstrate, " +
                    "Substitute, Frida, …) are loaded into Sovereign.",
                points: 0, category: .jailbreak))
        } else {
            out.append(Finding(
                severity: .red,
                title: "Injected library loaded",
                detail: "Loaded into this process: " +
                    injected.joined(separator: ", ") +
                    ". Something is hooking apps on this device. +25",
                points: 25, category: .jailbreak))
        }
        return out
    }

    /// Jailbreak store URL schemes. Declared in Info.plist under
    /// LSApplicationQueriesSchemes, otherwise canOpenURL always
    /// returns false.
    private static func urlSchemeChecks() async -> [Finding] {
        let schemes = ["cydia", "sileo", "zbra", "filza"]
        let openable: [String] = await MainActor.run {
            schemes.filter { scheme in
                guard let url = URL(string: "\(scheme)://") else {
                    return false
                }
                return UIApplication.shared.canOpenURL(url)
            }
        }
        if openable.isEmpty {
            return [Finding(
                severity: .ok,
                title: "No jailbreak store apps answer",
                detail: "cydia://, sileo://, zbra:// and filza:// " +
                    "don't open anything on this device.",
                points: 0, category: .jailbreak)]
        }
        var remaining = 40
        return openable.map { scheme in
            let pts = min(20, remaining); remaining -= pts
            return Finding(
                severity: .red,
                title: "Jailbreak app installed (\(scheme)://)",
                detail: "An app on this device handles \(scheme):// " +
                    "links. Those are jailbreak stores / file " +
                    "managers that don't exist on stock iOS." +
                    (pts > 0 ? " +\(pts)" : " (cap reached, +0)"),
                points: pts, category: .jailbreak)
        }
    }

    // MARK: - iOS version age

    /// Heuristic only: expected current major version by calendar
    /// year, written Dec 2026. This table goes stale — update it.
    /// iOS gives apps no security-patch date, so version age is the
    /// closest readable proxy, and it is scored gently.
    private static func expectedMajor(year: Int) -> Int {
        switch year {
        case ..<2024: return 17
        case 2024: return 18
        case 2025: return 26
        default: return 27 // 2026; later years: table is stale
        }
    }

    private static func systemChecks() -> [Finding] {
        let v = ProcessInfo.processInfo.operatingSystemVersion
        let version = "\(v.majorVersion).\(v.minorVersion).\(v.patchVersion)"
        let year = Calendar.current.component(.year, from: Date())
        let behind = expectedMajor(year: year) - v.majorVersion
        // Version numbering jumped 18 -> 26 in 2025, so a raw
        // difference overstates age across that jump.
        let majorsBehind = (v.majorVersion <= 18 && expectedMajor(year: year) >= 26)
            ? (18 - v.majorVersion) + (expectedMajor(year: year) - 26) + 1
            : behind
        switch majorsBehind {
        case ..<1:
            return [Finding(
                severity: .ok,
                title: "iOS \(version) — current major version",
                detail: "Running the current iOS major version " +
                    "(heuristic table, Dec 2026). Point releases " +
                    "carry security fixes too; iOS doesn't expose a " +
                    "patch date to apps, so Sovereign can't check " +
                    "those.",
                points: 0, category: .system)]
        case 1:
            return [Finding(
                severity: .warn,
                title: "iOS \(version) — one major version behind",
                detail: "One major version behind current (heuristic " +
                    "table, Dec 2026). Older iOS misses security " +
                    "fixes that spyware exploits. +5",
                points: 5, category: .system)]
        case 2:
            return [Finding(
                severity: .warn,
                title: "iOS \(version) — two major versions behind",
                detail: "Two major versions behind current (heuristic " +
                    "table, Dec 2026). Known, patched vulnerabilities " +
                    "remain open on this device. +10",
                points: 10, category: .system)]
        default:
            return [Finding(
                severity: .red,
                title: "iOS \(version) — \(majorsBehind) major versions behind",
                detail: "Well behind current iOS (heuristic table, " +
                    "Dec 2026). This is the single easiest thing to " +
                    "fix: update in Settings → General → Software " +
                    "Update if the device supports it. +15",
                points: 15, category: .system)]
        }
    }

    // MARK: - Network, VPN, proxy

    /// VPN-like interfaces via getifaddrs. Weak signal: iOS also
    /// creates utun interfaces for some system services (e.g.
    /// iCloud Private Relay), so this scores less than Android's
    /// definite VPN flag.
    private static func networkChecks() -> [Finding] {
        var out: [Finding] = []
        var vpnInterfaces: [String] = []
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        if getifaddrs(&ifaddr) == 0, let first = ifaddr {
            var ptr: UnsafeMutablePointer<ifaddrs>? = first
            while let current = ptr {
                let name = String(cString: current.pointee.ifa_name)
                let flags = Int32(current.pointee.ifa_flags)
                let isUp = (flags & IFF_UP) != 0
                if isUp && (name.hasPrefix("utun") ||
                            name.hasPrefix("ipsec") ||
                            name.hasPrefix("ppp") ||
                            name.hasPrefix("tap")) {
                    if !vpnInterfaces.contains(name) {
                        vpnInterfaces.append(name)
                    }
                }
                ptr = current.pointee.ifa_next
            }
            freeifaddrs(ifaddr)
        }
        if vpnInterfaces.isEmpty {
            out.append(Finding(
                severity: .ok,
                title: "No VPN-like interface up",
                detail: "No utun/ipsec/ppp tunnel interface is active.",
                points: 0, category: .network))
        } else {
            out.append(Finding(
                severity: .warn,
                title: "VPN-like interface active (\(vpnInterfaces.joined(separator: ", ")))",
                detail: "A tunnel interface is up. A VPN you chose is " +
                    "protection; one you didn't install can route all " +
                    "traffic elsewhere. Note iOS itself creates utun " +
                    "interfaces for some system services, so this is " +
                    "a weak signal on iOS. +5",
                points: 5, category: .network))
        }

        // System proxy: a set proxy can see (and with a trusted cert,
        // decrypt) traffic. Legitimate on some work/school networks.
        if let settings = CFNetworkCopySystemProxySettings()?
            .takeRetainedValue() as? [String: Any] {
            func enabled(_ key: String) -> Bool {
                (settings[key] as? NSNumber)?.boolValue ?? false
            }
            var proxies: [String] = []
            if enabled("HTTPEnable") {
                proxies.append("HTTP \(settings["HTTPProxy"] ?? "?"):\(settings["HTTPPort"] ?? "?")")
            }
            if enabled("HTTPSEnable") {
                proxies.append("HTTPS \(settings["HTTPSProxy"] ?? "?"):\(settings["HTTPSPort"] ?? "?")")
            }
            if enabled("SOCKSEnable") {
                proxies.append("SOCKS \(settings["SOCKSProxy"] ?? "?"):\(settings["SOCKSPort"] ?? "?")")
            }
            if enabled("ProxyAutoConfigEnable") {
                proxies.append("auto-config (PAC) \(settings["ProxyAutoConfigURLString"] ?? "?")")
            }
            if proxies.isEmpty {
                out.append(Finding(
                    severity: .ok,
                    title: "No system proxy set",
                    detail: "No HTTP/HTTPS/SOCKS or auto-config proxy " +
                        "is configured for this network.",
                    points: 0, category: .network))
            } else {
                out.append(Finding(
                    severity: .warn,
                    title: "System proxy set",
                    detail: proxies.joined(separator: "; ") +
                        ". A proxy you didn't set can watch your " +
                        "traffic. Legitimate on some work/school " +
                        "Wi-Fi — check Settings → Wi-Fi → (i) → " +
                        "Configure Proxy. +10",
                    points: 10, category: .network))
            }
        } else {
            out.append(Finding(
                severity: .unknown,
                title: "Couldn't read proxy settings",
                detail: "CFNetworkCopySystemProxySettings returned " +
                    "nothing. Scored 0, listed as unknown.",
                points: 0, category: .network))
        }
        return out
    }

    /// Current path via NWPathMonitor: interface type and whether
    /// it's expensive/constrained. Informational, scored 0.
    private static func pathChecks() async -> [Finding] {
        let monitor = NWPathMonitor()
        let path: NWPath? = await withCheckedContinuation { cont in
            let lock = NSLock()
            var resumed = false
            func resumeOnce(_ value: NWPath?) {
                lock.lock()
                let shouldResume = !resumed
                resumed = true
                lock.unlock()
                if shouldResume { cont.resume(returning: value) }
            }
            monitor.pathUpdateHandler = { p in resumeOnce(p) }
            monitor.start(queue: DispatchQueue(label: "sovereign.path"))
            DispatchQueue.global().asyncAfter(deadline: .now() + 2) {
                resumeOnce(nil)
            }
        }
        monitor.cancel()
        guard let path else {
            return [Finding(
                severity: .unknown,
                title: "Couldn't read network path",
                detail: "NWPathMonitor gave no path within 2 seconds. " +
                    "Scored 0, listed as unknown.",
                points: 0, category: .network)]
        }
        var types: [String] = []
        if path.usesInterfaceType(.wifi) { types.append("Wi-Fi") }
        if path.usesInterfaceType(.cellular) { types.append("cellular") }
        if path.usesInterfaceType(.wiredEthernet) { types.append("wired") }
        if path.usesInterfaceType(.loopback) { types.append("loopback") }
        var notes: [String] = []
        if path.isExpensive { notes.append("expensive (metered)") }
        if path.isConstrained { notes.append("constrained (Low Data Mode)") }
        let status = path.status == .satisfied ? "online" : "not satisfied"
        return [Finding(
            severity: .info,
            title: "Network: \(types.isEmpty ? "unknown type" : types.joined(separator: " + ")) (\(status))",
            detail: (notes.isEmpty ? "No metered/constrained flags."
                    : notes.joined(separator: ", ") + ".") +
                " Informational only. iOS does not expose cell-tower " +
                "details (cell ID, signal, neighbours) to apps, so " +
                "there is no Stingray watch on iOS.",
            points: 0, category: .network)]
    }

    private static func carrierChecks() -> [Finding] {
        let info = CTTelephonyNetworkInfo()
        let providers = info.serviceSubscriberCellularProviders ?? [:]
        let names = providers.values.compactMap { $0.carrierName }
            .filter { !$0.isEmpty && $0 != "--" }
        if names.isEmpty {
            return [Finding(
                severity: .unknown,
                title: "Couldn't read carrier",
                detail: "iOS returned no carrier name (common on " +
                    "newer iOS, Wi-Fi-only devices, or no SIM). " +
                    "Scored 0, listed as unknown — never invented.",
                points: 0, category: .network)]
        }
        return [Finding(
            severity: .info,
            title: "Carrier: \(names.joined(separator: ", "))",
            detail: "As reported by iOS. Informational only; iOS " +
                "exposes no serving-cell or tower data to apps.",
            points: 0, category: .network)]
    }

    // MARK: - Battery & heat

    private static func batteryChecks() async -> [Finding] {
        let (level, state): (Float, UIDevice.BatteryState) =
            await MainActor.run {
                UIDevice.current.isBatteryMonitoringEnabled = true
                return (UIDevice.current.batteryLevel,
                        UIDevice.current.batteryState)
            }
        var out: [Finding] = []
        let stateText: String
        switch state {
        case .charging: stateText = "charging"
        case .full: stateText = "full"
        case .unplugged: stateText = "unplugged"
        default: stateText = "unknown"
        }
        if level < 0 {
            out.append(Finding(
                severity: .unknown,
                title: "Couldn't read battery level",
                detail: "iOS reported no battery level. Scored 0, " +
                    "listed as unknown.",
                points: 0, category: .battery))
        } else {
            out.append(Finding(
                severity: .info,
                title: "Battery \(Int((level * 100).rounded()))% (\(stateText))",
                detail: "Informational. iOS does not expose battery " +
                    "temperature to apps, so heat is read via thermal " +
                    "state below instead.",
                points: 0, category: .battery))
        }

        // Thermal state is the closest iOS proxy for the Android
        // battery-temperature check. Heat while idle is a weak
        // signal only, and scored that way.
        switch ProcessInfo.processInfo.thermalState {
        case .nominal, .fair:
            out.append(Finding(
                severity: .ok,
                title: "Thermal state normal",
                detail: "Device is not running hot right now.",
                points: 0, category: .battery))
        case .serious:
            out.append(Finding(
                severity: .warn,
                title: "Device running hot (thermal: serious)",
                detail: "Sustained heat can mean heavy background " +
                    "work — or gaming, charging, or a hot day. Weak " +
                    "signal only. +5",
                points: 5, category: .battery))
        case .critical:
            out.append(Finding(
                severity: .warn,
                title: "Device very hot (thermal: critical)",
                detail: "iOS is throttling to cool down. Heavy " +
                    "background work is one possible cause among " +
                    "many. Weak signal only. +10",
                points: 10, category: .battery))
        @unknown default:
            out.append(Finding(
                severity: .unknown,
                title: "Couldn't read thermal state",
                detail: "Unknown thermal state value. Scored 0.",
                points: 0, category: .battery))
        }

        if ProcessInfo.processInfo.isLowPowerModeEnabled {
            out.append(Finding(
                severity: .info,
                title: "Low Power Mode is on",
                detail: "Background activity is restricted by iOS " +
                    "right now, which can mask heat/battery signals.",
                points: 0, category: .battery))
        }
        return out
    }

    // MARK: - Device (informational)

    private static func deviceChecks() -> [Finding] {
        var out: [Finding] = []
        var sysinfo = utsname()
        uname(&sysinfo)
        let model = withUnsafePointer(to: &sysinfo.machine) {
            $0.withMemoryRebound(to: CChar.self, capacity: 1) {
                String(cString: $0)
            }
        }
        out.append(Finding(
            severity: .info,
            title: "Device: \(model)",
            detail: "Hardware identifier as reported by iOS. " +
                "Informational only.",
            points: 0, category: .device))

        let home = URL(fileURLWithPath: NSHomeDirectory())
        if let values = try? home.resourceValues(
            forKeys: [.volumeAvailableCapacityForImportantUsageKey]),
           let free = values.volumeAvailableCapacityForImportantUsage {
            let gb = Double(free) / 1_000_000_000
            out.append(Finding(
                severity: gb < 1 ? .warn : .info,
                title: String(format: "Free storage: %.1f GB", gb),
                detail: gb < 1
                    ? "Very low free space can block iOS updates, " +
                      "which leaves security fixes uninstalled. " +
                      "Scored 0 — fix the update path, not the score."
                    : "Informational only.",
                points: 0, category: .device))
        } else {
            out.append(Finding(
                severity: .unknown,
                title: "Couldn't read free storage",
                detail: "Volume capacity unavailable. Scored 0, " +
                    "listed as unknown.",
                points: 0, category: .device))
        }
        return out
    }

    // MARK: - What iOS blocks

    /// The deep Android checks, listed honestly instead of faked.
    private static func blockedChecks() -> [Finding] {
        let blocked: [(String, String)] = [
            ("Other apps and who installed them",
             "iOS has no API to list installed apps or sideloading. " +
             "Check yourself in Settings → General → VPN & Device " +
             "Management for profiles you don't recognise."),
            ("Other apps' permissions (mic/camera/SMS)",
             "iOS doesn't expose other apps' permission grants. " +
             "Review them in Settings → Privacy & Security."),
            ("Accessibility services / device admins",
             "Not readable by apps on iOS. Configuration profiles " +
             "live in Settings → General → VPN & Device Management."),
            ("Mic/camera recent use",
             "No usage history API. The orange/green dot and " +
             "Control Centre show recent mic/camera use."),
            ("Cell tower / stingray data",
             "No cell ID, signal, neighbours or tower credentials " +
             "are exposed. There is no Stingray watch on iOS."),
            ("Security patch date",
             "iOS exposes only the version number; version age is " +
             "checked above as a dated heuristic instead."),
        ]
        return blocked.map { title, detail in
            Finding(severity: .unknown, title: title,
                    detail: detail + " Scored 0 — unknown, not safe.",
                    points: 0, category: .unknown)
        }
    }
}
