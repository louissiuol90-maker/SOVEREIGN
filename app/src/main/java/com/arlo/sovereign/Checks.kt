package com.arlo.sovereign

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.telephony.TelephonyManager
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.min

enum class Severity { RED, WARN, OK, UNKNOWN }

data class Finding(
    val severity: Severity,
    val title: String,
    val detail: String,
    val points: Int
)

data class Report(val score: Int, val band: String, val findings: List<Finding>)

/**
 * Sovereign checks. Public Android APIs only, every check guarded.
 * Scoring weights (documented in README and in-app):
 *  - Non-system accessibility service: 20 each, cap 40
 *  - Non-system device admin: 15 each, cap 30
 *  - Sideloaded app holding mic/camera/SMS: 8 each, cap 24
 *  - Sideloaded app (any): 3 each, cap 12
 *  - Overlay (draw over apps) grant, non-system: 4 each, cap 12
 *  - Install-unknown-apps grant, non-system: 5 each, cap 15
 *  - Active VPN: 8 (may be legitimate)
 *  - Private DNS hostname set: 6 (may be legitimate)
 *  - Security patch >12 months old: 15; >6 months: 8
 *  - Dangerous-permission holders overall: 1 per 5 apps, cap 5
 *  - Battery temperature >=40C: 5; >=35C: 2 (weak signal only)
 * Total capped at 100. Bands: 0-19 Low, 20-49 Medium, 50+ High.
 * This is a probability indicator of compromise signs, not proof
 * of interception. Checks Android blocks score 0 and are listed
 * as "couldn't read".
 */
object Checks {

    private val trustedInstallers = setOf(
        "com.android.vending",                 // Google Play
        "com.sec.android.app.samsungapps",     // Galaxy Store
        "com.amazon.venezia",                  // Amazon Appstore
        "com.huawei.appmarket",                // Huawei AppGallery
        "com.xiaomi.market",                   // Xiaomi GetApps
        "com.oppo.market",
        "com.bbk.appstore"                     // vivo
    )

    fun run(ctx: Context): Report {
        val findings = mutableListOf<Finding>()
        val pm = ctx.packageManager

        val packages: List<PackageInfo> = try {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getInstalledPackages(
                    PackageManager.PackageInfoFlags.of(
                        PackageManager.GET_PERMISSIONS.toLong()
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            }
        } catch (e: Exception) {
            findings += Finding(
                Severity.UNKNOWN, "Installed apps",
                "Couldn't read the installed-app list: ${e.javaClass.simpleName}. " +
                    "App-based checks below may be incomplete.", 0
            )
            emptyList()
        }

        fun isSystem(app: ApplicationInfo?): Boolean {
            if (app == null) return false
            val mask = ApplicationInfo.FLAG_SYSTEM or
                ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            return (app.flags and mask) != 0
        }

        fun label(info: PackageInfo): String = try {
            info.applicationInfo?.loadLabel(pm)?.toString()
                ?: info.packageName
        } catch (e: Exception) {
            info.packageName
        }

        // Exclude Sovereign itself from app-based flags.
        val others = packages.filter { it.packageName != ctx.packageName }
        val nonSystem = others.filter { !isSystem(it.applicationInfo) }

        fun installerOf(info: PackageInfo): String? = try {
            if (Build.VERSION.SDK_INT >= 30) {
                pm.getInstallSourceInfo(info.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(info.packageName)
            }
        } catch (e: Exception) {
            null
        }

        // ---- 1. Sideloaded / unknown-source apps ----
        val sideloaded = mutableListOf<PackageInfo>()
        try {
            for (info in nonSystem) {
                val installer = installerOf(info)
                if (installer == null || installer !in trustedInstallers) {
                    sideloaded += info
                }
            }
            if (sideloaded.isEmpty()) {
                findings += Finding(
                    Severity.OK, "Sideloaded apps",
                    "No non-system apps installed outside a recognised app store " +
                        "were found (${nonSystem.size} non-system apps checked).", 0
                )
            } else {
                val pts = min(12, sideloaded.size * 3)
                val names = sideloaded.take(12)
                    .joinToString(", ") { label(it) }
                val extra = if (sideloaded.size > 12)
                    " and ${sideloaded.size - 12} more" else ""
                findings += Finding(
                    Severity.WARN, "Sideloaded apps (${sideloaded.size})",
                    "Installed outside a recognised app store (or installer unknown): " +
                        "$names$extra. Sideloading is not proof of harm — " +
                        "Sovereign and TASMAN themselves are sideloaded — " +
                        "but unknown-source apps bypass store vetting. +$pts", pts
                )
            }
        } catch (e: Exception) {
            findings += unknown("Sideloaded apps", e)
        }

        // ---- 2. Dangerous permissions ----
        val dangerous = listOf(
            Manifest.permission.RECORD_AUDIO to "Microphone",
            Manifest.permission.CAMERA to "Camera",
            Manifest.permission.ACCESS_FINE_LOCATION to "Precise location",
            Manifest.permission.READ_SMS to "Read SMS",
            Manifest.permission.RECEIVE_SMS to "Receive SMS",
            Manifest.permission.READ_CALL_LOG to "Call log"
        )
        try {
            val holdersAny = mutableSetOf<String>()
            val lines = mutableListOf<String>()
            for ((perm, name) in dangerous) {
                val holders = nonSystem.filter { info ->
                    val req = info.requestedPermissions ?: return@filter false
                    val flags = info.requestedPermissionsFlags
                    val idx = req.indexOf(perm)
                    idx >= 0 && flags != null && idx < flags.size &&
                        (flags[idx] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                }
                holders.forEach { holdersAny += it.packageName }
                lines += "$name: ${holders.size} app(s)" +
                    if (holders.isNotEmpty()) " — " + holders.take(6)
                        .joinToString(", ") { label(it) } +
                        (if (holders.size > 6) "…" else "") else ""
            }
            val pts = min(5, holdersAny.size / 5)
            findings += Finding(
                if (holdersAny.isEmpty()) Severity.OK else Severity.WARN,
                "Dangerous permissions (${holdersAny.size} apps)",
                lines.joinToString("\n") +
                    "\nMany of these are legitimate (camera apps, messengers). " +
                    "Look for apps that have no business holding them. +$pts", pts
            )

            // Sideloaded + sensitive permission = extra weight.
            val sensitive = setOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CAMERA,
                Manifest.permission.READ_SMS,
                Manifest.permission.RECEIVE_SMS
            )
            val risky = sideloaded.filter { info ->
                val req = info.requestedPermissions ?: return@filter false
                val flags = info.requestedPermissionsFlags ?: return@filter false
                req.indices.any { i ->
                    req[i] in sensitive && i < flags.size &&
                        (flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                }
            }
            if (risky.isNotEmpty()) {
                val rpts = min(24, risky.size * 8)
                findings += Finding(
                    Severity.RED,
                    "Sideloaded apps with mic/camera/SMS (${risky.size})",
                    risky.take(10).joinToString(", ") { label(it) } +
                        ". Unknown-source apps holding microphone, camera or SMS " +
                        "access are the classic interception profile. +$rpts", rpts
                )
            }
        } catch (e: Exception) {
            findings += unknown("Dangerous permissions", e)
        }

        // ---- 3. Accessibility services ----
        try {
            val raw = Settings.Secure.getString(
                ctx.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
            val services = raw?.split(':')?.filter { it.isNotBlank() } ?: emptyList()
            val nonSys = services.filter { entry ->
                val pkg = ComponentName.unflattenFromString(entry)?.packageName
                    ?: entry.substringBefore('/')
                val info = packages.firstOrNull { it.packageName == pkg }
                info == null || !isSystem(info.applicationInfo)
            }
            when {
                services.isEmpty() -> findings += Finding(
                    Severity.OK, "Accessibility services",
                    "None enabled. Good — accessibility can read screen content " +
                        "and inject taps.", 0
                )
                nonSys.isEmpty() -> findings += Finding(
                    Severity.OK, "Accessibility services",
                    "Only system accessibility services enabled: " +
                        services.joinToString(", "), 0
                )
                else -> {
                    val pts = min(40, nonSys.size * 20)
                    findings += Finding(
                        Severity.RED,
                        "Non-system accessibility services (${nonSys.size})",
                        nonSys.joinToString(", ") +
                            ". Accessibility services can read everything on screen, " +
                            "including messages and passwords as you type. " +
                            "Only keep ones you deliberately installed and trust. +$pts",
                        pts
                    )
                }
            }
        } catch (e: Exception) {
            findings += unknown("Accessibility services", e)
        }

        // ---- 4. Device admins ----
        try {
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE)
                as DevicePolicyManager
            val admins = dpm.activeAdmins ?: emptyList()
            val nonSys = admins.filter { comp ->
                val info = packages.firstOrNull { it.packageName == comp.packageName }
                info == null || !isSystem(info.applicationInfo)
            }
            when {
                admins.isEmpty() -> findings += Finding(
                    Severity.OK, "Device admin apps", "None active.", 0
                )
                nonSys.isEmpty() -> findings += Finding(
                    Severity.OK, "Device admin apps",
                    "Only system device admins active.", 0
                )
                else -> {
                    val pts = min(30, nonSys.size * 15)
                    findings += Finding(
                        Severity.RED,
                        "Non-system device admins (${nonSys.size})",
                        nonSys.joinToString(", ") { it.packageName } +
                            ". Device admins can enforce policy and resist uninstall. " +
                            "Legitimate for work phones; a red flag if you don't " +
                            "recognise them. +$pts", pts
                    )
                }
            }
        } catch (e: Exception) {
            findings += unknown("Device admin apps", e)
        }

        // ---- 5, 9, 10. AppOps-based grants ----
        val appOps = try {
            ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        } catch (e: Exception) {
            null
        }

        fun opAllowed(op: String, info: PackageInfo): Boolean? {
            if (appOps == null) return null
            val uid = info.applicationInfo?.uid ?: return null
            return try {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(op, uid, info.packageName) ==
                    AppOpsManager.MODE_ALLOWED
            } catch (e: Exception) {
                null
            }
        }

        // 5. Overlay
        try {
            var unreadable = 0
            val holders = nonSystem.filter { info ->
                when (opAllowed(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, info)) {
                    true -> true
                    null -> { unreadable++; false }
                    false -> false
                }
            }
            if (holders.isEmpty()) {
                findings += Finding(
                    Severity.OK, "Draw over other apps",
                    "No non-system apps hold overlay permission" +
                        if (unreadable > 0) " ($unreadable couldn't be read)." else ".",
                    0
                )
            } else {
                val pts = min(12, holders.size * 4)
                findings += Finding(
                    Severity.WARN,
                    "Draw over other apps (${holders.size})",
                    holders.take(10).joinToString(", ") { label(it) } +
                        ". Overlays can fake login screens and tapjack. " +
                        "Chat heads and floating bars are legitimate uses. +$pts", pts
                )
            }
        } catch (e: Exception) {
            findings += unknown("Draw over other apps", e)
        }

        // 9. Install unknown apps
        try {
            val holders = nonSystem.filter {
                // OPSTR_REQUEST_INSTALL_PACKAGES constant is hidden; the
                // op string itself is stable public behaviour.
                opAllowed("android:request_install_packages", it) == true
            }
            if (holders.isEmpty()) {
                findings += Finding(
                    Severity.OK, "Install unknown apps",
                    "No non-system apps may install other apps.", 0
                )
            } else {
                val pts = min(15, holders.size * 5)
                findings += Finding(
                    Severity.WARN,
                    "Install unknown apps (${holders.size})",
                    holders.take(10).joinToString(", ") { label(it) } +
                        ". Browsers and file managers legitimately hold this; " +
                        "anything else is worth questioning. +$pts", pts
                )
            }
        } catch (e: Exception) {
            findings += unknown("Install unknown apps", e)
        }

        // 10. Mic/camera op allowed; recent-use history is restricted.
        try {
            val mic = nonSystem.count {
                opAllowed(AppOpsManager.OPSTR_RECORD_AUDIO, it) == true
            }
            val cam = nonSystem.count {
                opAllowed(AppOpsManager.OPSTR_CAMERA, it) == true
            }
            findings += Finding(
                Severity.WARN, "Microphone / camera access allowed",
                "AppOps reports microphone allowed for $mic non-system app(s), " +
                    "camera for $cam. This means access is permitted, not that " +
                    "it was recently used. Scored 0 on its own — the risk is " +
                    "counted above for sideloaded holders.", 0
            )
            findings += Finding(
                Severity.UNKNOWN, "Recent mic/camera use history",
                "Couldn't read: Android restricts other apps' AppOps usage " +
                    "history to system/privileged apps. Use Settings > Privacy > " +
                    "Privacy dashboard to see recent mic/camera/location use. " +
                    "Scored 0.", 0
            )
        } catch (e: Exception) {
            findings += unknown("Microphone / camera access", e)
        }

        // ---- 6, 7, 12. Network / VPN / private DNS ----
        try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE)
                as ConnectivityManager
            var vpn = false
            try {
                for (network in cm.allNetworks) {
                    val caps = cm.getNetworkCapabilities(network) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                        vpn = true
                    }
                }
            } catch (e: Exception) {
                findings += unknown("Active VPN", e)
            }
            if (vpn) {
                findings += Finding(
                    Severity.WARN, "Active VPN",
                    "A VPN is active. A VPN you chose is protection; a VPN you " +
                        "didn't install can route all your traffic through someone " +
                        "else. Check Settings > Network > VPN. +8", 8
                )
            } else {
                findings += Finding(
                    Severity.OK, "Active VPN", "No active VPN detected.", 0
                )
            }

            val active = cm.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            val transport = when {
                caps == null -> "no active network"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                else -> "other"
            }
            var operator = ""
            var roaming = ""
            try {
                val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE)
                    as TelephonyManager
                val op = tm.networkOperatorName
                if (!op.isNullOrBlank()) operator = ", operator $op"
                roaming = if (tm.isNetworkRoaming) ", roaming" else ", not roaming"
            } catch (e: Exception) {
                // Operator/roaming unreadable without extra permission: omit.
            }
            findings += Finding(
                Severity.OK, "Current network",
                "Transport: $transport$operator$roaming. Informational only, " +
                    "scored 0. Sovereign does not inspect traffic.", 0
            )

            try {
                val lp = active?.let { cm.getLinkProperties(it) }
                val dnsName = if (Build.VERSION.SDK_INT >= 28) {
                    lp?.privateDnsServerName
                } else {
                    null
                }
                if (dnsName.isNullOrBlank()) {
                    findings += Finding(
                        Severity.OK, "Private DNS",
                        "No private DNS hostname set on the active network " +
                            "(automatic/default).", 0
                    )
                } else {
                    findings += Finding(
                        Severity.WARN, "Private DNS",
                        "Private DNS hostname set: $dnsName. Legitimate if you " +
                            "set it; otherwise it can redirect your lookups. " +
                            "Check Settings > Network > Private DNS. +6", 6
                    )
                }
            } catch (e: Exception) {
                findings += unknown("Private DNS", e)
            }
        } catch (e: Exception) {
            findings += unknown("Network checks", e)
        }

        // ---- 8. Security patch age ----
        try {
            val patch = Build.VERSION.SECURITY_PATCH
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val date = patch?.let { fmt.parse(it) }
            if (date == null) {
                findings += Finding(
                    Severity.UNKNOWN, "Security patch level",
                    "Couldn't read a parseable patch date (reported: $patch). " +
                        "Scored 0.", 0
                )
            } else {
                val ageDays = ((System.currentTimeMillis() - date.time) /
                    (24L * 60 * 60 * 1000)).toInt()
                val ageMonths = ageDays / 30
                when {
                    ageDays > 365 -> findings += Finding(
                        Severity.RED, "Security patch level",
                        "Patch dated $patch — over 12 months old " +
                            "(~$ageMonths months). Known vulnerabilities stay " +
                            "open. Update if the maker offers one. +15", 15
                    )
                    ageDays > 183 -> findings += Finding(
                        Severity.WARN, "Security patch level",
                        "Patch dated $patch — over 6 months old " +
                            "(~$ageMonths months). +8", 8
                    )
                    else -> findings += Finding(
                        Severity.OK, "Security patch level",
                        "Patch dated $patch (~$ageMonths month(s) old).", 0
                    )
                }
            }
        } catch (e: Exception) {
            findings += unknown("Security patch level", e)
        }

        // ---- 11. Battery ----
        try {
            val intent = ctx.registerReceiver(
                null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )
            if (intent == null) {
                findings += Finding(
                    Severity.UNKNOWN, "Battery",
                    "Couldn't read battery state. Scored 0.", 0
                )
            } else {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
                val tempTenths = intent.getIntExtra(
                    BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE
                )
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                if (tempTenths == Int.MIN_VALUE) {
                    findings += Finding(
                        Severity.UNKNOWN, "Battery",
                        "Level ${if (pct >= 0) "$pct%" else "unknown"}, " +
                            "temperature couldn't be read. Scored 0.", 0
                    )
                } else {
                    val tempC = tempTenths / 10.0
                    val pts = when {
                        tempC >= 40.0 -> 5
                        tempC >= 35.0 -> 2
                        else -> 0
                    }
                    findings += Finding(
                        if (pts > 0) Severity.WARN else Severity.OK,
                        "Battery",
                        "Level ${if (pct >= 0) "$pct%" else "unknown"}, " +
                            "${"%.1f".format(tempC)}°C, " +
                            (if (charging) "charging" else "not charging") +
                            ". Heat while idle can mean background work, but " +
                            "charging, sun and heavy use also cause it — " +
                            "weak signal only." +
                            if (pts > 0) " +$pts" else "", pts
                    )
                }
            }
        } catch (e: Exception) {
            findings += unknown("Battery", e)
        }

        // Package visibility honesty note.
        findings += Finding(
            Severity.UNKNOWN, "Package visibility",
            "Sovereign declares QUERY_ALL_PACKAGES because auditing installed " +
                "apps is its core function. Even so, Android may hide some " +
                "system components, and no ordinary app can see other apps' " +
                "traffic, process memory, or AppOps history. Absence of flags " +
                "is not proof of safety. Scored 0.", 0
        )

        val score = min(100, findings.sumOf { it.points })
        val band = when {
            score >= 50 -> "High"
            score >= 20 -> "Medium"
            else -> "Low"
        }
        return Report(score, band, findings)
    }

    private fun unknown(title: String, e: Exception): Finding = Finding(
        Severity.UNKNOWN, title,
        "Couldn't read: ${e.javaClass.simpleName}" +
            (e.message?.let { " — $it" } ?: "") + ". Scored 0.", 0
    )

    const val SCORING_TEXT: String =
        "How scoring works\n" +
            "Transparent weighted sum, capped at 100. Every point maps to a " +
            "finding above.\n" +
            "• Non-system accessibility service: 20 each (cap 40)\n" +
            "• Non-system device admin: 15 each (cap 30)\n" +
            "• Sideloaded app with mic/camera/SMS: 8 each (cap 24)\n" +
            "• Sideloaded app: 3 each (cap 12)\n" +
            "• Draw-over-apps grant: 4 each (cap 12)\n" +
            "• Install-unknown-apps grant: 5 each (cap 15)\n" +
            "• Active VPN: 8 · Private DNS hostname: 6\n" +
            "• Security patch >12 months: 15 · >6 months: 8\n" +
            "• Dangerous-permission holders: 1 per 5 apps (cap 5)\n" +
            "• Battery ≥40°C: 5 · ≥35°C: 2 (weak signal)\n" +
            "Bands: 0–19 Low · 20–49 Medium · 50+ High.\n" +
            "This is a probability indicator of compromise signs, " +
            "not proof of interception. Checks Android blocks score 0 " +
            "and are listed under Couldn't read."
}
