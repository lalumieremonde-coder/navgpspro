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

    /**
     * Surveillance du fil principal (celui de la carte) : s'il reste bloqué plus de 4 s, on note ce qu'il faisait
     * et l'état de la mémoire dans le rapport partageable (au plus 6 fois par lancement).
     */
    fun watchMainThread(ctx: Context) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            var reports = 0
            while (reports < 6) {
                val done = java.util.concurrent.atomic.AtomicBoolean(false)
                val t0 = android.os.SystemClock.uptimeMillis()
                main.post { done.set(true) }
                Thread.sleep(4_000)
                if (!done.get()) {
                    val trace = android.os.Looper.getMainLooper().thread.stackTrace.take(40).joinToString("\n") { "  at $it" }
                    val rt = Runtime.getRuntime()
                    val mem = "mémoire : ${(rt.totalMemory() - rt.freeMemory()) / 1_048_576} Mo utilisés / ${rt.maxMemory() / 1_048_576} Mo max"
                    runCatching { file(ctx).appendText(header(ctx) + "(carte bloquée plus de 4 s, $mem)\n$trace\n\n") }
                    reports++
                    while (!done.get()) Thread.sleep(500)
                    runCatching { file(ctx).appendText("  … débloquée après ${(android.os.SystemClock.uptimeMillis() - t0) / 1000} s\n\n") }
                } else Thread.sleep(1_000)
            }
        }, "navgps-watchdog").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    private fun header(ctx: Context): String {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        return "NavGPS Pro $v (version au moment du rapport) · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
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
                // Fermeture par Android faute de mémoire alors que l'application était en arrière-plan (ni affichée,
                // ni en guidage) : ce n'est pas un plantage, Android libère de la place ; rien à signaler
                val background = x.importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
                if (x.reason == ApplicationExitInfo.REASON_LOW_MEMORY && background) continue
                val kind = when (x.reason) {
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "Plantage natif"
                    ApplicationExitInfo.REASON_ANR -> "Blocage (ANR)"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "Fermée par Android : mémoire du téléphone insuffisante"
                    ApplicationExitInfo.REASON_CRASH -> if (parts.isEmpty()) "Plantage" else null
                    else -> null
                } ?: continue
                val trace = runCatching { x.traceInputStream?.use { it.readBytes().decodeToString().take(12_000) } }.getOrNull() ?: ""
                val state = when {
                    x.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "affichée à l'écran"
                    x.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "guidage en arrière-plan"
                    x.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "visible"
                    else -> "en arrière-plan"
                }
                parts += header(ctx) + "Survenu le : ${java.util.Date(x.timestamp)} (application $state, " +
                    "mémoire utilisée ${x.pss / 1024} Mo)\n$kind${x.description?.let { " : $it" } ?: ""}\n$trace"
            }
        }
        return parts.joinToString("\n\n----\n\n").ifBlank { null }
    }
}
