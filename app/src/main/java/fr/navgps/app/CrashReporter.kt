package fr.navgps.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Rapports de plantage : erreurs Java/Kotlin interceptées, et (Android 11+) plantages natifs et blocages
 * relevés par le système. Au lancement suivant, l'application propose de partager le rapport.
 */
object CrashReporter {
    private fun file(ctx: Context) = File(ctx.filesDir, "crash-report.txt")
    private fun stamp(ctx: Context) = File(ctx.filesDir, "crash-last-check.txt")

    fun install(ctx: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                file(ctx).writeText(header(ctx) + "Fil : ${t.name}\n\n$sw")
            }
            previous?.uncaughtException(t, e)
        }
    }

    private fun header(ctx: Context): String {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        return "NavGPS Pro $v · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
            "Date : ${java.util.Date()}\n"
    }

    /** Erreur rattrapée (l'application continue) : ajoutée au rapport partageable. */
    fun recordNonFatal(ctx: Context, t: Throwable) {
        android.util.Log.e("NavGPS", "Erreur rattrapée", t)
        runCatching {
            val sw = java.io.StringWriter()
            t.printStackTrace(java.io.PrintWriter(sw))
            file(ctx).appendText(header(ctx) + "(erreur rattrapée, l'application a continué)\n\n" + sw + "\n")
        }
    }

    /** Rapport en attente (puis effacé), ou null. */
    fun takePending(ctx: Context): String? {
        val parts = ArrayList<String>()
        file(ctx).takeIf { it.exists() }?.let { parts += it.readText(); it.delete() }
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val since = stamp(ctx).takeIf { it.exists() }?.readText()?.toLongOrNull() ?: 0L
            val am = ctx.getSystemService(ActivityManager::class.java)
            val exits = am.getHistoricalProcessExitReasons(null, 0, 5)
            stamp(ctx).writeText(System.currentTimeMillis().toString())
            if (since > 0) for (x in exits) {
                if (x.timestamp <= since) continue
                val kind = when (x.reason) {
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "Plantage natif"
                    ApplicationExitInfo.REASON_ANR -> "Blocage (ANR)"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "Mémoire insuffisante"
                    ApplicationExitInfo.REASON_CRASH -> if (parts.isEmpty()) "Plantage" else null
                    else -> null
                } ?: continue
                val trace = runCatching { x.traceInputStream?.use { it.readBytes().decodeToString().take(12_000) } }.getOrNull() ?: ""
                parts += header(ctx) + "$kind : ${x.description ?: ""}\n$trace"
            }
        }
        return parts.joinToString("\n\n----\n\n").ifBlank { null }
    }
}
