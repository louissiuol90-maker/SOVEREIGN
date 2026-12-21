package com.arlo.sovereign

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.CellInfo
import android.telephony.CellInfoCdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoTdscdma
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tower tracking: log-only. Polls public telephony APIs while the app
 * is in the foreground and appends an entry whenever the serving cell,
 * operator, network type or roaming state changes.
 *
 * Honest limit: Android exposes no tower credentials or authentication
 * result to ordinary apps, so this log can show that the serving cell
 * changed — it cannot prove a tower is genuine or fake. Tower entries
 * feed Stingray watch's separate score.
 */
object TowerTracker {

    data class Snapshot(
        val operator: String,
        val networkType: String,
        val cellId: String,
        val areaCode: String,
        val signalDbm: String,
        val roaming: Boolean
    ) {
        /** Change signature: signal alone does not create an entry. */
        val signature: String
            get() = "$operator|$networkType|$cellId|$areaCode|$roaming"

        fun line(timestamp: String): String =
            "$timestamp  $operator  $networkType  cell $cellId  " +
                "TAC/LAC $areaCode  $signalDbm dBm" +
                if (roaming) "  ROAMING" else ""
    }

    fun logFile(ctx: Context): File = File(ctx.filesDir, "tower_log.txt")

    fun readLog(ctx: Context): List<String> = try {
        val f = logFile(ctx)
        if (f.exists()) f.readLines().filter { it.isNotBlank() }
        else emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    fun clearLog(ctx: Context) {
        try {
            logFile(ctx).delete()
        } catch (e: Exception) {
            // Nothing sensible to do; UI re-reads the log.
        }
    }

    /** Append if changed since last entry. Returns true if appended. */
    fun appendIfChanged(ctx: Context, snap: Snapshot): Boolean {
        return try {
            val existing = readLog(ctx)
            val lastSig = existing.lastOrNull()?.let { signatureOf(it) }
            if (lastSig == snap.signature) return false
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(Date())
            logFile(ctx).appendText(snap.line(ts) + "\n")
            true
        } catch (e: Exception) {
            false
        }
    }

    // Rebuild a comparable signature from a stored line. Stored format:
    // "yyyy-MM-dd HH:mm:ss  OPERATOR  TYPE  cell ID  TAC/LAC X  N dBm[  ROAMING]"
    private fun signatureOf(line: String): String? {
        return try {
            val roaming = line.endsWith("ROAMING")
            val body = line.removeSuffix("  ROAMING")
            val parts = body.split("  ").map { it.trim() }
            // parts: [timestamp, operator, type, "cell ID", "TAC/LAC X", "N dBm"]
            if (parts.size < 5) return null
            val cell = parts[3].removePrefix("cell ")
            val area = parts[4].removePrefix("TAC/LAC ")
            "${parts[1]}|${parts[2]}|$cell|$area|$roaming"
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Read current serving-cell snapshot. Caller must hold
     * READ_PHONE_STATE + ACCESS_FINE_LOCATION. Throws SecurityException
     * if not; caller handles denial gracefully.
     */
    @SuppressLint("MissingPermission")
    fun snapshot(ctx: Context): Snapshot {
        val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE)
            as TelephonyManager
        val operator = tm.networkOperatorName?.takeIf { it.isNotBlank() }
            ?: tm.simOperatorName?.takeIf { it.isNotBlank() }
            ?: "unknown operator"
        val type = networkTypeName(
            try {
                @Suppress("DEPRECATION")
                tm.dataNetworkType
            } catch (e: Exception) {
                TelephonyManager.NETWORK_TYPE_UNKNOWN
            }
        )
        val roaming = try {
            tm.isNetworkRoaming
        } catch (e: Exception) {
            false
        }

        var cellId = "unknown"
        var area = "unknown"
        var dbm = "?"
        val cells: List<CellInfo> = try {
            tm.allCellInfo ?: emptyList()
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val serving = cells.firstOrNull { it.isRegistered }
            ?: cells.firstOrNull()
        if (serving != null) {
            val parsed = parseCell(serving)
            cellId = parsed.first
            area = parsed.second
            dbm = parsed.third
        }
        return Snapshot(operator, type, cellId, area, dbm, roaming)
    }

    private fun parseCell(info: CellInfo): Triple<String, String, String> {
        fun clean(v: Int): String =
            if (v == Int.MAX_VALUE || v < 0) "unknown" else v.toString()
        fun cleanL(v: Long): String =
            if (v == Long.MAX_VALUE || v < 0) "unknown" else v.toString()
        fun dbmOf(v: Int): String =
            if (v == Int.MAX_VALUE || v == 0) "?" else v.toString()
        return when (info) {
            is CellInfoLte -> Triple(
                clean(info.cellIdentity.ci),
                clean(info.cellIdentity.tac),
                dbmOf(info.cellSignalStrength.dbm)
            )
            is CellInfoNr -> {
                val id = info.cellIdentity as?
                    android.telephony.CellIdentityNr
                val sig = info.cellSignalStrength as? CellSignalStrengthNr
                Triple(
                    id?.let { cleanL(it.nci) } ?: "unknown",
                    id?.let { clean(it.tac) } ?: "unknown",
                    sig?.let { dbmOf(it.dbm) } ?: "?"
                )
            }
            is CellInfoGsm -> Triple(
                clean(info.cellIdentity.cid),
                clean(info.cellIdentity.lac),
                dbmOf(info.cellSignalStrength.dbm)
            )
            is CellInfoWcdma -> Triple(
                clean(info.cellIdentity.cid),
                clean(info.cellIdentity.lac),
                dbmOf(info.cellSignalStrength.dbm)
            )
            is CellInfoTdscdma -> Triple(
                clean(info.cellIdentity.cid),
                clean(info.cellIdentity.lac),
                dbmOf(info.cellSignalStrength.dbm)
            )
            is CellInfoCdma -> Triple(
                clean(info.cellIdentity.basestationId),
                clean(info.cellIdentity.networkId),
                dbmOf(info.cellSignalStrength.dbm)
            )
            else -> Triple("unknown", "unknown", "?")
        }
    }

    fun networkTypeLabel(type: Int): String = networkTypeName(type)

    private fun networkTypeName(type: Int): String = when (type) {
        TelephonyManager.NETWORK_TYPE_GPRS -> "GPRS (2G)"
        TelephonyManager.NETWORK_TYPE_EDGE -> "EDGE (2G)"
        TelephonyManager.NETWORK_TYPE_CDMA -> "CDMA (2G)"
        TelephonyManager.NETWORK_TYPE_1xRTT -> "1xRTT (2G)"
        TelephonyManager.NETWORK_TYPE_IDEN -> "iDEN (2G)"
        TelephonyManager.NETWORK_TYPE_GSM -> "GSM (2G)"
        TelephonyManager.NETWORK_TYPE_UMTS -> "UMTS (3G)"
        TelephonyManager.NETWORK_TYPE_EVDO_0,
        TelephonyManager.NETWORK_TYPE_EVDO_A,
        TelephonyManager.NETWORK_TYPE_EVDO_B -> "EVDO (3G)"
        TelephonyManager.NETWORK_TYPE_HSDPA,
        TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_HSPAP -> "HSPA (3G)"
        TelephonyManager.NETWORK_TYPE_EHRPD -> "eHRPD (3G)"
        TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "TD-SCDMA (3G)"
        TelephonyManager.NETWORK_TYPE_LTE -> "LTE (4G)"
        TelephonyManager.NETWORK_TYPE_IWLAN -> "IWLAN (Wi-Fi calling)"
        TelephonyManager.NETWORK_TYPE_NR -> "NR (5G)"
        else -> if (Build.VERSION.SDK_INT >= 26 &&
            type == TelephonyManager.NETWORK_TYPE_UNKNOWN
        ) "unknown" else "type $type"
    }

    const val HONESTY_TEXT: String =
        "Tower tracking feeds Stingray watch (separate score); " +
            "the tower log itself is log-only. " +
            "Android exposes no tower credentials to ordinary apps, so " +
            "this log shows when your serving cell changes — it cannot " +
            "prove a tower is genuine or fake. Polls every 10 seconds " +
            "while Sovereign is open; log stays on this device."
}
