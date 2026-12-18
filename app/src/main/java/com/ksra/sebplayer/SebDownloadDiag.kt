package com.ksra.sebplayer

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Why a download actually failed, in words, on the phone.
 *
 * The diagnostics showed "Download could not finish — tap Retry"
 * with no URL, no HTTP code and no exception class, and the same
 * job restored and re-queued on the next launch. That message is
 * not debuggable: this file keeps the last 20 real causes locally,
 * so the next diagnostics carries the answer.
 *
 * Also owns the retry rule: one automatic retry, then park.
 * A job that fails 4 times in a row at 1 second each is not
 * "retrying", it is burning battery on a weak phone.
 */
object SebDownloadDiag {

    private const val MAX_LINES = 20
    private const val MAX_AUTO_RETRIES = 1

    private fun prefs(ctx: Context) = ctx.applicationContext
        .getSharedPreferences("seb_dl_diag", Context.MODE_PRIVATE)

    fun note(
        ctx: Context,
        jobId: String,
        kind: String,
        url: String,
        cause: Throwable? = null,
        httpCode: Int? = null,
    ) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
            Locale.US).format(Date())
        val line = buildString {
            append(stamp).append(" [").append(kind).append("] ")
            append(jobId.take(8)).append(" ")
            if (httpCode != null) append("http=").append(httpCode).append(" ")
            if (cause != null) {
                append(cause.javaClass.simpleName)
                val msg = cause.message
                if (!msg.isNullOrBlank()) {
                    append(": ")
                    append(msg.take(120))
                }
            } else {
                append(explain(null, httpCode))
            }
            append(" url=")
            append(runCatching { java.net.URI(url).host }.getOrNull() ?: "link")
        }
        val old = prefs(ctx).getString("log", "").orEmpty()
        val kept = (old.lines() + line)
            .filter { it.isNotBlank() }
            .takeLast(MAX_LINES)
        prefs(ctx).edit().putString("log", kept.joinToString("\n"))
            .apply()
    }

    /** The last lines, newest last: paste this into diagnostics. */
    fun recent(ctx: Context, n: Int = 5): List<String> =
        prefs(ctx).getString("log", "").orEmpty()
            .lines().filter { it.isNotBlank() }.takeLast(n)

    /** One automatic retry, then the job waits for a human. */
    fun shouldRetry(attempt: Int): Boolean = attempt < MAX_AUTO_RETRIES

    /** Plain words for the failure card. Never a stack trace. */
    fun explain(cause: Throwable?, httpCode: Int?): String {
        if (httpCode != null) return when (httpCode) {
            403, 401 -> "The site refused the download (needs a login)."
            404 -> "The link is gone."
            410 -> "The link expired."
            in 500..599 -> "The site is having a problem. Try later."
            429 -> "The site is rate-limiting this phone. Wait a bit."
            else -> "The site answered $httpCode."
        }
        val text = (cause?.message ?: "").lowercase()
        return when {
            cause == null -> "Download could not finish."
            text.contains("enospc") || text.contains("no space") ->
                "No space left on the phone."
            text.contains("ssl") || text.contains("certificate") ->
                "The connection was not secure."
            text.contains("timeout") || text.contains("timed out") ->
                "The connection timed out."
            text.contains("unknownhost") || text.contains("unable to resolve") ->
                "No internet, or the site could not be found."
            else -> cause.javaClass.simpleName
        }
    }
}
