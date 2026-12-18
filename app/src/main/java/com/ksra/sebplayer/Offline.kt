package com.ksra.sebplayer

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Offline-first: core app never waits on network.
 *
 * Two different questions, kept separate on purpose:
 *  - [isOnline]: an internet-capable network exists. Gate for
 *    internet-only work (update check/download, metadata, contact,
 *    opening Letterboxd/Serializd).
 *  - [hasNetwork]: any network at all exists. Gate for LAN work
 *    (DLNA, SMB, Chromecast, local torrent peers), which must keep
 *    working on Wi-Fi with no internet — only airplane-mode-style
 *    "no network at all" fails fast there.
 *
 * Neither is proof the far end answers (captive portals exist), so
 * every caller still needs bounded socket timeouts and a plain
 * error + retry. These checks only turn a long silent wait into an
 * immediate plain message.
 */
object Offline {
    fun isOnline(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE)
            as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    /** Any active network (Wi-Fi/LAN counts, internet or not). */
    fun hasNetwork(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE)
            as ConnectivityManager
        cm.activeNetwork != null
    }.getOrDefault(false)

    fun msg(ctx: Context): String = Settings.tr(
        "You are offline. Everything on your device still works — this needs internet and will work again when you reconnect.",
        "أنت غير متصل. كل ما على جهازك يعمل — هذا يحتاج إنترنت وسيعمل عند عودة الاتصال.")

    /** For queued/paused work that keeps its progress on-device. */
    fun waitingMsg(ctx: Context): String = Settings.tr(
        "You are offline — this is saved on your device and will continue when you reconnect. Everything already downloaded still works.",
        "أنت غير متصل — ده محفوظ على جهازك وهيكمل لما النت يرجع. كل اللي نزل قبل كده شغال عادي.")

    /** For LAN features when there is no network at all. */
    fun lanMsg(ctx: Context): String = Settings.tr(
        "No Wi-Fi or network right now. Local files still work — connect to the same Wi-Fi as the other device and try again.",
        "مفيش واي فاي أو شبكة دلوقتي. ملفاتك المحلية شغالة — اتصل بنفس الواي فاي بتاع الجهاز التاني وجرّب تاني.")
}
