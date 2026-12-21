package com.arlo.sovereign

import android.annotation.SuppressLint
import android.content.Context
import android.telephony.CellInfo
import android.telephony.CellInfoCdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoTdscdma
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Stingray watch (v1.2): a SEPARATE probability indicator for
 * fake-base-station (IMSI catcher) tip-offs, scored only from
 * on-device telephony data. No network lookups.
 *
 * Honest limits: Android exposes no encryption/cipher status, no
 * tower credentials and no baseband logs to ordinary apps. A good
 * LTE stingray mimicking a real cell may show nothing at all.
 * This is an indicator to investigate, never proof.
 */
object StingrayWatch {

    data class Neighbour(val id: String, val pci: Int?, val dbm: Int?)

    data class Cell(
        val operatorName: String,
        val networkOperator: String,   // MCC+MNC or ""
        val simOperator: String,       // MCC+MNC or ""
        val networkType: String,       // e.g. "LTE (4G)"
        val generation: Int,           // 2,3,4,5 or 0 unknown
        val cellId: String,            // CI/NCI or "unknown"
        val areaCode: String,          // TAC/LAC or "unknown"
        val pci: Int?,
        val channel: Int?,             // EARFCN / NRARFCN / ARFCN / UARFCN
        val mcc: String,
        val mnc: String,
        val dbm: Int?,
        val timingAdvance: Int?,       // LTE only, null if unavailable
        val roaming: Boolean,
        val neighbours: List<Neighbour>
    ) {
        val key: String
            get() = "$mcc-$mnc-$areaCode-$cellId"
        val identifiable: Boolean
            get() = cellId != "unknown" && mcc.isNotEmpty()
        fun summary(): String {
            fun v(x: Any?): String = x?.toString() ?: "—"
            return "$operatorName $networkType · cell $cellId · " +
                "TAC/LAC $areaCode · PCI ${v(pci)} · ch ${v(channel)} · " +
                "MCC/MNC ${mcc.ifEmpty { "—" }}/${mnc.ifEmpty { "—" }} · " +
                "${v(dbm)} dBm · TA ${v(timingAdvance)} · " +
                "${neighbours.size} neighbours" +
                if (roaming) " · ROAMING" else ""
        }
    }

    data class BaselineEntry(
        val key: String,
        var firstSeen: Long,
        var lastSeen: Long,
        var pollCount: Int,
        var days: MutableSet<String>,
        var minDbm: Int?,
        var maxDbm: Int?,
        var trusted: Boolean,
        var generation: Int,
        var operatorName: String
    ) {
        val known: Boolean get() = trusted || days.size >= 3
    }

    data class StingrayFinding(val title: String, val detail: String, val points: Int)

    data class Result(
        val score: Int,
        val band: String,
        val findings: List<StingrayFinding>,
        val baselineKnown: Int,
        val baselineSeen: Int,
        val learning: Boolean
    )

    // ---------- baseline storage ----------
    // One line per cell, tab-separated:
    // key \t first \t last \t polls \t days(csv) \t minDbm \t maxDbm \t trusted \t gen \t operator
    private fun baselineFile(ctx: Context) = File(ctx.filesDir, "cell_baseline.txt")
    private fun eventsFile(ctx: Context) = File(ctx.filesDir, "cell_events.txt")

    fun loadBaseline(ctx: Context): MutableMap<String, BaselineEntry> {
        val map = mutableMapOf<String, BaselineEntry>()
        try {
            val f = baselineFile(ctx)
            if (!f.exists()) return map
            for (line in f.readLines()) {
                val p = line.split("\t")
                if (p.size < 10) continue
                map[p[0]] = BaselineEntry(
                    key = p[0],
                    firstSeen = p[1].toLongOrNull() ?: 0L,
                    lastSeen = p[2].toLongOrNull() ?: 0L,
                    pollCount = p[3].toIntOrNull() ?: 0,
                    days = p[4].split(",").filter { it.isNotEmpty() }.toMutableSet(),
                    minDbm = p[5].toIntOrNull(),
                    maxDbm = p[6].toIntOrNull(),
                    trusted = p[7] == "1",
                    generation = p[8].toIntOrNull() ?: 0,
                    operatorName = p[9]
                )
            }
        } catch (e: Exception) { /* return what we have */ }
        return map
    }

    private fun saveBaseline(ctx: Context, map: Map<String, BaselineEntry>) {
        try {
            val text = map.values.joinToString("\n") { e ->
                listOf(
                    e.key, e.firstSeen.toString(), e.lastSeen.toString(),
                    e.pollCount.toString(), e.days.joinToString(","),
                    e.minDbm?.toString() ?: "", e.maxDbm?.toString() ?: "",
                    if (e.trusted) "1" else "0", e.generation.toString(),
                    e.operatorName.replace("\t", " ").replace("\n", " ")
                ).joinToString("\t")
            }
            baselineFile(ctx).writeText(if (text.isEmpty()) "" else text + "\n")
        } catch (e: Exception) { /* non-fatal */ }
    }

    fun clearBaseline(ctx: Context) {
        try { baselineFile(ctx).delete() } catch (e: Exception) {}
        try { eventsFile(ctx).delete() } catch (e: Exception) {}
    }

    fun setCellTrusted(ctx: Context, key: String, trusted: Boolean) {
        val map = loadBaseline(ctx)
        map[key]?.trusted = trusted
        saveBaseline(ctx, map)
    }

    fun forgetCell(ctx: Context, key: String) {
        val map = loadBaseline(ctx)
        map.remove(key)
        saveBaseline(ctx, map)
    }

    // ---------- events (serving-cell changes) ----------
    // epochMillis \t key \t generation \t knownAtTime(0/1)
    data class Event(val time: Long, val key: String, val gen: Int, val known: Boolean)

    fun loadEvents(ctx: Context): List<Event> = try {
        val f = eventsFile(ctx)
        if (!f.exists()) emptyList() else f.readLines().mapNotNull { line ->
            val p = line.split("\t")
            if (p.size < 4) null else Event(
                p[0].toLongOrNull() ?: return@mapNotNull null,
                p[1], p[2].toIntOrNull() ?: 0, p[3] == "1"
            )
        }
    } catch (e: Exception) { emptyList() }

    /** Record a poll: update baseline + append event on serving change. */
    fun recordPoll(ctx: Context, cell: Cell) {
        if (!cell.identifiable) return
        val now = System.currentTimeMillis()
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val map = loadBaseline(ctx)
        val e = map.getOrPut(cell.key) {
            BaselineEntry(cell.key, now, now, 0, mutableSetOf(), null, null,
                false, cell.generation, cell.operatorName)
        }
        e.lastSeen = now
        e.pollCount += 1
        e.days.add(day)
        e.generation = cell.generation
        e.operatorName = cell.operatorName
        cell.dbm?.let { d ->
            e.minDbm = minOf(e.minDbm ?: d, d)
            e.maxDbm = maxOf(e.maxDbm ?: d, d)
        }
        saveBaseline(ctx, map)
        if (cell.neighbours.isNotEmpty()) {
            ctx.getSharedPreferences("sovereign", Context.MODE_PRIVATE)
                .edit().putBoolean("neighbours_seen", true).apply()
        }
        val events = loadEvents(ctx)
        if (events.lastOrNull()?.key != cell.key) {
            try {
                eventsFile(ctx).appendText(
                    "$now\t${cell.key}\t${cell.generation}\t" +
                        if (e.known) "1" else "0" + "\n"
                )
            } catch (ex: Exception) { /* non-fatal */ }
        }
    }

    // ---------- scoring ----------
    fun evaluate(ctx: Context, cell: Cell): Result {
        val baseline = loadBaseline(ctx)
        val events = loadEvents(ctx)
        val now = System.currentTimeMillis()
        val knownCells = baseline.values.filter { it.known }
        val learning = knownCells.size < 5
        val findings = mutableListOf<StingrayFinding>()
        val serving = baseline[cell.key]
        val servingKnown = serving?.known == true

        // Downgrade
        val baselineHasModern = knownCells.any { it.generation >= 4 } ||
            events.any { it.gen >= 4 && now - it.time < 24 * 3600_000L }
        if (cell.generation in 2..3 && baselineHasModern) {
            val pts = if (cell.generation == 2) 25 else 15
            findings += StingrayFinding(
                "Network downgrade to ${cell.networkType}",
                "Your phone is on ${cell.generation}G while your baseline / " +
                    "last 24h log shows 4G/5G service. Forced downgrade is a " +
                    "classic fake-base-station move (older generations have " +
                    "weaker/no encryption). Also happens in dead spots and " +
                    "on congested or rural coverage.",
                pts
            )
        }

        // Unknown cell
        if (cell.identifiable && !servingKnown) {
            if (learning) {
                findings += StingrayFinding(
                    "Baseline still learning",
                    "This cell isn't in your baseline yet, but the baseline " +
                        "has only ${knownCells.size} known cell(s) (5+ needed " +
                        "before unknown cells score). Keep tower tracking on " +
                        "across a few days/places, or trust cells manually. " +
                        "Scored 0 while learning.",
                    0
                )
            } else {
                val tacKnown = baseline.values.any {
                    it.key.split("-").getOrNull(2) == cell.areaCode && it.known
                }
                findings += StingrayFinding(
                    "Unknown serving cell",
                    "Cell ${cell.cellId} (TAC/LAC ${cell.areaCode}) is not in " +
                        "your baseline of ${knownCells.size} known cells." +
                        if (!tacKnown) " Its tracking area is also unknown." else "",
                    if (tacKnown) 15 else 25
                )
            }
        }

        // Operator mismatch
        if (cell.networkOperator.isNotEmpty() && cell.simOperator.isNotEmpty() &&
            cell.networkOperator != cell.simOperator && !cell.roaming
        ) {
            findings += StingrayFinding(
                "Operator mismatch",
                "Serving network MCC/MNC ${cell.networkOperator} does not " +
                    "match your SIM operator ${cell.simOperator}, and you're " +
                    "not roaming. A fake base station often broadcasts a " +
                    "mismatched or generic identity. Dual-SIM and national-" +
                    "roaming agreements can also cause this.",
                30
            )
        }

        // Lonely cell
        val neighboursSeenBefore = ctx
            .getSharedPreferences("sovereign", Context.MODE_PRIVATE)
            .getBoolean("neighbours_seen", false)
        if (cell.neighbours.isEmpty() && cell.identifiable) {
            if (neighboursSeenBefore) {
                findings += StingrayFinding(
                    "Lonely cell — no neighbours",
                    "Android reports no neighbouring cells. Real towers sit " +
                        "in clusters; a lone transmitter often stands alone. " +
                        "Some devices/firmware also restrict neighbour info.",
                    10
                )
            } else {
                findings += StingrayFinding(
                    "Neighbour info couldn't be read",
                    "This device has never reported neighbouring cells, so " +
                        "the lonely-cell check is marked couldn't-read and " +
                        "scores 0 rather than flagging every poll.",
                    0
                )
            }
        }

        // Signal anomaly (take the stronger of the two forms, not both)
        var signalPts = 0
        var signalDetail = ""
        val dbm = cell.dbm
        if (dbm != null && servingKnown && serving?.maxDbm != null &&
            dbm > (serving.maxDbm ?: dbm) + 20
        ) {
            signalPts = 10
            signalDetail = "Signal $dbm dBm is over 20 dB stronger than the " +
                "strongest ever recorded from this known cell " +
                "(${serving.maxDbm} dBm). Something much closer may be " +
                "transmitting as this cell."
        }
        if (dbm != null && !servingKnown && !learning && dbm >= -60 &&
            cell.generation >= 4
        ) {
            if (15 > signalPts) {
                signalPts = 15
                signalDetail = "Very strong signal ($dbm dBm) from an unknown " +
                    "cell. A nearby transmitter — e.g. a vehicle or room " +
                    "next door — reads exactly like this. Standing right " +
                    "next to a real tower can too."
            }
        }
        if (signalPts > 0) {
            findings += StingrayFinding("Signal anomaly", signalDetail, signalPts)
        }

        // Timing advance anomaly (weak indicator)
        val ta = cell.timingAdvance
        if (ta != null && dbm != null) {
            val farButLoud = ta >= 40 && dbm >= -70
            val nearButWeak = ta == 0 && dbm <= -110
            if (farButLoud || nearButWeak) {
                findings += StingrayFinding(
                    "Timing advance doesn't fit signal",
                    if (farButLoud)
                        "Timing advance $ta implies a distant tower, yet " +
                            "signal is very strong ($dbm dBm). Weak indicator " +
                            "only — reflections and repeaters can do this."
                    else
                        "Timing advance 0 implies the tower is right here, " +
                            "yet signal is weak ($dbm dBm). Weak indicator only.",
                    5
                )
            }
        }

        // Ping-pong: >=4 serving changes in last 10 min
        val recentChanges = events.count { now - it.time <= 10 * 60_000L }
        if (recentChanges >= 4) {
            findings += StingrayFinding(
                "Rapid cell ping-ponging",
                "$recentChanges serving-cell changes in the last 10 minutes. " +
                    "Normal when moving fast or on a coverage edge; suspicious " +
                    "if you're sitting still.",
                15
            )
        }

        // Short-lived unknown cell in last 60 min, then back to known
        var shortLived = false
        for (i in 0 until events.size - 1) {
            val a = events[i]
            val b = events[i + 1]
            if (!a.known && b.known && b.time - a.time in 1..(3 * 60_000L) &&
                now - b.time <= 60 * 60_000L
            ) { shortLived = true; break }
        }
        if (shortLived && !learning) {
            findings += StingrayFinding(
                "Short-lived unknown cell (last hour)",
                "An unknown cell served your phone for under 3 minutes, " +
                    "then handed you back to a known cell. That grab-and-" +
                    "release pattern fits an IMSI catcher harvesting " +
                    "identities — and occasionally a brief coverage blip.",
                15
            )
        }

        if (findings.none { it.points > 0 }) {
            findings += StingrayFinding(
                "No stingray tip-offs right now",
                "Current cell and recent log show none of the scored " +
                    "patterns. That is not proof no fake tower is present — " +
                    "a well-mimicked LTE cell may show nothing.",
                0
            )
        }

        val score = minOf(100, findings.sumOf { it.points })
        val band = when {
            score >= 50 -> "High"
            score >= 20 -> "Medium"
            else -> "Low"
        }
        return Result(score, band, findings, knownCells.size, baseline.size, learning)
    }

    // ---------- snapshot ----------
    @SuppressLint("MissingPermission")
    fun snapshot(ctx: Context): Cell {
        val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        val operatorName = tm.networkOperatorName?.takeIf { it.isNotBlank() }
            ?: tm.simOperatorName?.takeIf { it.isNotBlank() } ?: "unknown operator"
        val networkOperator = try { tm.networkOperator ?: "" } catch (e: Exception) { "" }
        val simOperator = try { tm.simOperator ?: "" } catch (e: Exception) { "" }
        val typeInt = try {
            @Suppress("DEPRECATION") tm.dataNetworkType
        } catch (e: Exception) { TelephonyManager.NETWORK_TYPE_UNKNOWN }
        val roaming = try { tm.isNetworkRoaming } catch (e: Exception) { false }
        val cells: List<CellInfo> = try {
            tm.allCellInfo ?: emptyList()
        } catch (e: SecurityException) { throw e }
        catch (e: Exception) { emptyList() }

        val serving = cells.firstOrNull { it.isRegistered } ?: cells.firstOrNull()
        val neighbours = cells.filter { it !== serving && !it.isRegistered }
            .map { parseNeighbour(it) }

        var cellId = "unknown"; var area = "unknown"
        var pci: Int? = null; var channel: Int? = null
        var mcc = ""; var mnc = ""; var dbm: Int? = null; var ta: Int? = null
        var genFromCell = 0

        fun cleanI(v: Int): String = if (v == Int.MAX_VALUE || v < 0) "unknown" else v.toString()
        fun cleanL(v: Long): String = if (v == Long.MAX_VALUE || v < 0) "unknown" else v.toString()
        fun okI(v: Int): Int? = if (v == Int.MAX_VALUE || v < 0) null else v
        fun dbmI(v: Int): Int? = if (v == Int.MAX_VALUE || v == 0) null else v

        when (serving) {
            is CellInfoLte -> {
                genFromCell = 4
                val id = serving.cellIdentity
                cellId = cleanI(id.ci); area = cleanI(id.tac)
                pci = okI(id.pci); channel = okI(id.earfcn)
                mcc = id.mccString ?: ""; mnc = id.mncString ?: ""
                dbm = dbmI(serving.cellSignalStrength.dbm)
                val sig = serving.cellSignalStrength as? CellSignalStrengthLte
                ta = sig?.timingAdvance?.takeIf { it != Int.MAX_VALUE && it >= 0 }
            }
            is CellInfoNr -> {
                genFromCell = 5
                val id = serving.cellIdentity as? android.telephony.CellIdentityNr
                val sig = serving.cellSignalStrength as? CellSignalStrengthNr
                if (id != null) {
                    cellId = cleanL(id.nci); area = cleanI(id.tac)
                    pci = okI(id.pci); channel = okI(id.nrarfcn)
                    mcc = id.mccString ?: ""; mnc = id.mncString ?: ""
                }
                dbm = sig?.let { dbmI(it.dbm) }
            }
            is CellInfoGsm -> {
                genFromCell = 2
                val id = serving.cellIdentity
                cellId = cleanI(id.cid); area = cleanI(id.lac)
                channel = okI(id.arfcn)
                mcc = id.mccString ?: ""; mnc = id.mncString ?: ""
                dbm = dbmI(serving.cellSignalStrength.dbm)
            }
            is CellInfoWcdma -> {
                genFromCell = 3
                val id = serving.cellIdentity
                cellId = cleanI(id.cid); area = cleanI(id.lac)
                pci = okI(id.psc); channel = okI(id.uarfcn)
                mcc = id.mccString ?: ""; mnc = id.mncString ?: ""
                dbm = dbmI(serving.cellSignalStrength.dbm)
            }
            is CellInfoTdscdma -> {
                genFromCell = 3
                val id = serving.cellIdentity
                cellId = cleanI(id.cid); area = cleanI(id.lac)
                mcc = id.mccString ?: ""; mnc = id.mncString ?: ""
                dbm = dbmI(serving.cellSignalStrength.dbm)
            }
            is CellInfoCdma -> {
                genFromCell = 2
                val id = serving.cellIdentity
                cellId = cleanI(id.basestationId); area = cleanI(id.networkId)
                dbm = dbmI(serving.cellSignalStrength.dbm)
            }
            else -> { /* unknown serving type: fields stay unknown */ }
        }
        if (mcc.isEmpty() && networkOperator.length >= 5) {
            mcc = networkOperator.substring(0, 3)
            mnc = networkOperator.substring(3)
        }
        val gen = generationOf(typeInt).takeIf { it != 0 } ?: genFromCell
        return Cell(
            operatorName, networkOperator, simOperator,
            TowerTracker.networkTypeLabel(typeInt), gen,
            cellId, area, pci, channel, mcc, mnc, dbm, ta, roaming, neighbours
        )
    }

    private fun parseNeighbour(info: CellInfo): Neighbour {
        fun okI(v: Int): Int? = if (v == Int.MAX_VALUE || v < 0) null else v
        fun dbmI(v: Int): Int? = if (v == Int.MAX_VALUE || v == 0) null else v
        return when (info) {
            is CellInfoLte -> Neighbour(
                if (info.cellIdentity.ci == Int.MAX_VALUE) "unknown"
                else info.cellIdentity.ci.toString(),
                okI(info.cellIdentity.pci), dbmI(info.cellSignalStrength.dbm)
            )
            is CellInfoNr -> {
                val id = info.cellIdentity as? android.telephony.CellIdentityNr
                val sig = info.cellSignalStrength as? CellSignalStrengthNr
                Neighbour(
                    id?.nci?.takeIf { it != Long.MAX_VALUE }?.toString() ?: "unknown",
                    id?.let { okI(it.pci) }, sig?.let { dbmI(it.dbm) }
                )
            }
            is CellInfoGsm -> Neighbour(
                info.cellIdentity.cid.toString(), null,
                dbmI(info.cellSignalStrength.dbm)
            )
            is CellInfoWcdma -> Neighbour(
                info.cellIdentity.cid.toString(), okI(info.cellIdentity.psc),
                dbmI(info.cellSignalStrength.dbm)
            )
            else -> Neighbour("unknown", null, null)
        }
    }

    private fun generationOf(type: Int): Int = when (type) {
        TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE,
        TelephonyManager.NETWORK_TYPE_CDMA, TelephonyManager.NETWORK_TYPE_1xRTT,
        TelephonyManager.NETWORK_TYPE_IDEN, TelephonyManager.NETWORK_TYPE_GSM -> 2
        TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_EVDO_0,
        TelephonyManager.NETWORK_TYPE_EVDO_A, TelephonyManager.NETWORK_TYPE_EVDO_B,
        TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSPAP,
        TelephonyManager.NETWORK_TYPE_EHRPD, TelephonyManager.NETWORK_TYPE_TD_SCDMA -> 3
        TelephonyManager.NETWORK_TYPE_LTE -> 4
        TelephonyManager.NETWORK_TYPE_NR -> 5
        else -> 0
    }

    const val HONESTY_TEXT: String =
        "Stingray watch is a separate probability indicator for fake-" +
            "base-station tip-offs, scored only from on-device cell data " +
            "(no network lookups). Android exposes no encryption status, " +
            "no tower credentials and no baseband logs, so a well-mimicked " +
            "LTE stingray may show nothing. Indicator, not proof."

    const val SCORING_TEXT: String =
        "Stingray watch scoring (separate from compromise score)\n" +
            "• Operator mismatch (serving MCC/MNC ≠ SIM, not roaming): 30\n" +
            "• Downgrade to 2G: 25 · to 3G: 15 (when baseline/log shows 4G/5G)\n" +
            "• Unknown cell: 15 · +10 if tracking area also unknown " +
            "(only once baseline has 5+ known cells)\n" +
            "• Very strong signal from unknown cell: 15 · signal >20 dB " +
            "above known cell's recorded max: 10 (stronger form only)\n" +
            "• Rapid ping-ponging (4+ cell changes / 10 min): 15\n" +
            "• Short-lived unknown cell in last hour: 15\n" +
            "• Lonely cell, no neighbours: 10 (only if this device " +
            "reports neighbours at all)\n" +
            "• Timing-advance/signal mismatch: 5 (weak indicator)\n" +
            "Bands: 0–19 Low · 20–49 Medium · 50+ High. Baseline: a cell " +
            "seen on 3+ separate days, or one you trust, counts as known."
}
