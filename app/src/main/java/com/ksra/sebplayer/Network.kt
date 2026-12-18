package com.ksra.sebplayer

import android.content.Context
import android.net.Uri
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.Executors

/**
 * Local-network sources: DLNA/UPnP discovery + ContentDirectory
 * browse (pure SSDP/SOAP, no library), SMB2/3 browse via SMBJ, and
 * Chromecast via the Cast framework with a tiny LAN range server
 * for local files (the receiver pulls over HTTP).
 */
data class NetItem(val title: String, val url: String,
                   val isContainer: Boolean, val id: String = "",
                   val sizeBytes: Long = 0)

object Dlna {
    data class Server(val name: String, val controlUrl: String,
                      val location: String)

    private fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 6000
        try {
            if (c.responseCode !in 200..299)
                throw java.io.IOException("DLNA server answered " +
                    c.responseCode)
            // Device descriptions are small; cap so a broken/hostile
            // LAN host can't stream unbounded text into RAM.
            val bytes = c.inputStream.use {
                SafePaths.readCapped(it, 256 * 1024) }
                ?: throw java.io.IOException("DLNA description too large")
            return String(bytes, Charsets.UTF_8)
        } finally { runCatching { c.disconnect() } }
    }

    /** SSDP M-SEARCH for MediaServer devices (3s window). */
    fun discover(): List<Server> {
        val locations = LinkedHashSet<String>()
        runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = 700
                val msg = ("M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
                    "ST: urn:schemas-upnp-org:device:MediaServer:1\r\n\r\n")
                    .toByteArray()
                val addr = InetAddress.getByName("239.255.255.250")
                repeat(2) {
                    socket.send(DatagramPacket(msg, msg.size, addr, 1900))
                }
                val buf = ByteArray(4096)
                val deadline = System.currentTimeMillis() + 3000
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try { socket.receive(packet) } catch (e: Exception) {
                        continue
                    }
                    val text = String(packet.data, 0, packet.length)
                    Regex("(?im)^LOCATION:\\s*(\\S+)").find(text)
                        ?.groupValues?.get(1)?.let { locations += it }
                }
            }
        }
        // Bounded total: SSDP can return many locations and each
        // description fetch is sequential — without a cap/deadline
        // the Services busy indicator could spin for minutes on a
        // chatty or broken LAN. 12 servers is plenty to show.
        val deadlineMs = System.currentTimeMillis() + 12_000
        return locations.take(12).mapNotNull { loc ->
            if (System.currentTimeMillis() > deadlineMs)
                return@mapNotNull null
            runCatching {
                val xml = httpGet(loc)
                val name = Regex("<friendlyName>([^<]+)</friendlyName>")
                    .find(xml)?.groupValues?.get(1) ?: "DLNA server"
                val control = Regex(
                    "(?s)ContentDirectory.*?<controlURL>([^<]+)</controlURL>")
                    .find(xml)?.groupValues?.get(1) ?: return@runCatching null
                val base = URL(loc)
                val controlUrl = if (control.startsWith("http")) control
                    else "${base.protocol}://${base.host}:${base.port}" +
                        if (control.startsWith("/")) control else "/$control"
                Server(name, controlUrl, loc)
            }.getOrNull()
        }
    }

    private fun unescape(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&amp;", "&")

    /** BrowseDirectChildren on a container (root id "0"). */
    fun browse(server: Server, objectId: String): List<NetItem> {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
 s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>
<u:Browse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1">
<ObjectID>$objectId</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag>
<Filter>*</Filter><StartingIndex>0</StartingIndex>
<RequestedCount>200</RequestedCount><SortCriteria></SortCriteria>
</u:Browse></s:Body></s:Envelope>"""
        val c = URL(server.controlUrl).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 5000; c.readTimeout = 10000
        c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
        c.setRequestProperty("SOAPAction",
            "\"urn:schemas-upnp-org:service:ContentDirectory:1#Browse\"")
        c.doOutput = true
        val xml = try {
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode !in 200..299)
                throw java.io.IOException("DLNA server answered " +
                    c.responseCode)
            val bytes = c.inputStream.use {
                SafePaths.readCapped(it, 2 * 1024 * 1024) }
                ?: throw java.io.IOException(
                    "DLNA listing too large")
            String(bytes, Charsets.UTF_8)
        } finally { runCatching { c.disconnect() } }
        val result = Regex("(?s)<Result>(.*?)</Result>").find(xml)
            ?.groupValues?.get(1)?.let { unescape(it) } ?: return emptyList()
        val out = mutableListOf<NetItem>()
        Regex("(?s)<container[^>]*id=\"([^\"]+)\"[^>]*>(.*?)</container>")
            .findAll(result).forEach { m ->
                val title = Regex("<dc:title>([^<]+)</dc:title>")
                    .find(m.groupValues[2])?.groupValues?.get(1)
                    ?.let { unescape(it) } ?: "Folder"
                out += NetItem(title, "", true, m.groupValues[1])
            }
        Regex("(?s)<item[^>]*id=\"([^\"]+)\"[^>]*>(.*?)</item>")
            .findAll(result).forEach { m ->
                val inner = m.groupValues[2]
                val title = Regex("<dc:title>([^<]+)</dc:title>")
                    .find(inner)?.groupValues?.get(1)
                    ?.let { unescape(it) } ?: "Video"
                val res = Regex("<res[^>]*>([^<]+)</res>")
                    .find(inner)?.groupValues?.get(1)
                    ?.let { unescape(it) } ?: return@forEach
                val size = Regex("size=\"(\\d+)\"").find(inner)
                    ?.groupValues?.get(1)?.toLongOrNull() ?: 0
                out += NetItem(title, res, false, m.groupValues[1], size)
            }
        return out
    }
}

object Smb {
    data class Entry(val name: String, val path: String,
                     val isDirectory: Boolean, val sizeBytes: Long)

    private fun <T> withShare(host: String, share: String, user: String,
                              pass: String, soTimeoutSec: Long = 15,
                              block: (com.hierynomus.smbj.share.DiskShare) -> T): T {
        // Explicit bounded timeouts: SMBJ defaults are far longer,
        // so a wrong/unreachable host (or Wi-Fi dropping mid-browse)
        // left Services spinning with no plain error for minutes.
        val config = com.hierynomus.smbj.SmbConfig.builder()
            .withTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .withSoTimeout(soTimeoutSec,
                java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val client = com.hierynomus.smbj.SMBClient(config)
        client.connect(host).use { connection ->
            val auth = if (user.isBlank())
                com.hierynomus.smbj.auth.AuthenticationContext.anonymous()
            else com.hierynomus.smbj.auth.AuthenticationContext(
                user, pass.toCharArray(), "")
            val session = connection.authenticate(auth)
            val disk = session.connectShare(share)
                as com.hierynomus.smbj.share.DiskShare
            return disk.use(block)
        }
    }

    fun list(host: String, share: String, user: String, pass: String,
             path: String): List<Entry> = withShare(host, share, user, pass) { disk ->
        disk.list(path).filter {
            it.fileName != "." && it.fileName != ".."
        }.map { info ->
            val isDir = info.fileAttributes and
                com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
            Entry(info.fileName,
                if (path.isBlank()) info.fileName
                else "$path\\${info.fileName}",
                isDir, info.endOfFile)
        }.sortedWith(compareByDescending<Entry> { it.isDirectory }
            .thenBy { it.name.lowercase() })
    }

    /** Copy already fetched to this phone, if any. Lets Services
     *  play it offline instead of failing on the SMB connect. */
    fun cachedFile(ctx: Context, path: String): File? {
        val name = SafePaths.fileName(
            path.replace('/', '\\').substringAfterLast('\\'), "smb-file")
        val dest = SafePaths.child(File(ctx.cacheDir, "smb"), name,
            "smb-file")
        return dest.takeIf { it.isFile && it.length() > 0 }
    }

    /**
     * Stream an SMB file into the app cache, then play the cache
     * copy (seekable, no custom ExoPlayer data source needed).
     * Returns the local file. Progress via [onProgress] 0..1.
     */
    fun fetchToCache(ctx: Context, host: String, share: String,
                     user: String, pass: String, path: String,
                     onProgress: (Float) -> Unit): File =
        withShare(host, share, user, pass, soTimeoutSec = 60) { disk ->
            val name = SafePaths.fileName(
                path.replace('/', '\\').substringAfterLast('\\'), "smb-file")
            val dir = File(ctx.cacheDir, "smb").apply { mkdirs() }
            val dest = SafePaths.child(dir, name, "smb-file")
            val info = disk.getFileInformation(path)
            val total = info.standardInformation.endOfFile
            if (dest.exists() && dest.length() == total && total > 0)
                return@withShare dest
            disk.openFile(path,
                setOf(com.hierynomus.msdtyp.AccessMask.GENERIC_READ),
                null,
                com.hierynomus.mssmb2.SMB2ShareAccess.ALL,
                com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN,
                null).use { file ->
                file.inputStream.use { input ->
                    dest.outputStream().buffered(1024 * 1024).use { out ->
                        val buf = ByteArray(1024 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) onProgress(
                                (done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            dest
        }
}

/** Cast options: Google's Default Media Receiver (no custom receiver). */
class SebCastOptionsProvider :
    com.google.android.gms.cast.framework.OptionsProvider {
    override fun getCastOptions(ctx: Context):
            com.google.android.gms.cast.framework.CastOptions =
        com.google.android.gms.cast.framework.CastOptions.Builder()
            .setReceiverApplicationId(
                com.google.android.gms.cast.CastMediaControlIntent
                    .DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .build()
    override fun getAdditionalSessionProviders(ctx: Context) = null
}

/**
 * Tiny LAN HTTP range server so a Chromecast can pull a local file.
 * Serves exactly one content URI, random port, stops on demand.
 */
object CastServer {
    private var server: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(4)
    private val active = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var token: String = ""

    fun start(ctx: Context, uri: Uri, mime: String): String? {
        stop()
        val ip = localIp() ?: return null
        // Random per-session token path: LAN neighbours who find the
        // port cannot fetch the file without the unguessable URL.
        token = java.security.SecureRandom().let { r ->
            ByteArray(18).also { r.nextBytes(it) }
                .joinToString("") { "%02x".format(it) } }
        val socket = ServerSocket(0, 8)
        server = socket
        val tok = token
        pool.execute {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull()
                    ?: break
                if (active.incrementAndGet() > 4) {
                    active.decrementAndGet()
                    runCatching { client.close() }; continue
                }
                pool.execute {
                    try { serve(ctx, uri, mime, client, tok) }
                    finally { active.decrementAndGet() } }
            }
        }
        return "http://$ip:${socket.localPort}/$tok/media"
    }

    fun stop() {
        token = ""
        runCatching { server?.close() }; server = null
    }

    private fun localIp(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress &&
                it is java.net.Inet4Address }?.hostAddress
    }.getOrNull()

    private fun serve(ctx: Context, uri: Uri, mime: String,
                      client: java.net.Socket, tok: String) {
        runCatching {
            client.use { sock ->
                sock.soTimeout = 15_000
                val reader = sock.getInputStream().bufferedReader()
                val request = reader.readLine()?.take(2048) ?: return
                val path = request.split(' ').getOrNull(1) ?: ""
                var rangeStart = 0L; var rangeEnd = -1L; var suffix = -1L
                var headers = 0
                while (true) {
                    val line = reader.readLine()?.take(2048) ?: break
                    if (line.isBlank()) break
                    if (++headers > 32) return
                    if (line.startsWith("Range:", true)) {
                        val m = Regex("bytes=(\\d*)-(\\d*)").find(line)
                        val a = m?.groupValues?.get(1) ?: ""
                        val b = m?.groupValues?.get(2) ?: ""
                        if (a.isEmpty() && b.isNotEmpty())
                            suffix = b.toLongOrNull() ?: -1
                        else {
                            rangeStart = a.toLongOrNull() ?: 0
                            rangeEnd = b.toLongOrNull() ?: -1
                        }
                    }
                }
                val out = sock.getOutputStream()
                if (tok.isEmpty() || path != "/$tok/media") {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush(); return
                }
                val total = ctx.contentResolver
                    .openAssetFileDescriptor(uri, "r")?.use { it.length }
                    ?: -1L
                if (suffix >= 0 && total > 0) {
                    rangeStart = maxOf(0, total - suffix); rangeEnd = total - 1
                }
                // Clamp range to the real file; unsatisfiable -> 416.
                if (total > 0) {
                    if (rangeStart >= total || rangeStart < 0) {
                        out.write(("HTTP/1.1 416 Range Not Satisfiable\r\n" +
                            "Content-Range: bytes */$total\r\nContent-Length: 0\r\n" +
                            "Connection: close\r\n\r\n").toByteArray())
                        out.flush(); return
                    }
                    if (rangeEnd >= total) rangeEnd = total - 1
                    if (rangeEnd in 0 until rangeStart) rangeEnd = rangeStart
                }
                val end = if (rangeEnd >= 0) rangeEnd
                    else if (total > 0) total - 1 else -1
                val length = if (total > 0) end - rangeStart + 1 else -1
                val partial = total > 0 && (rangeStart > 0 || end < total - 1)
                val safeMime = mime.replace(Regex("[^A-Za-z0-9!#&^_.+/-]"), "")
                    .ifBlank { "video/mp4" }
                val head = buildString {
                    append(if (partial) "HTTP/1.1 206 Partial Content\r\n"
                        else "HTTP/1.1 200 OK\r\n")
                    append("Content-Type: $safeMime\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    if (length > 0) append("Content-Length: $length\r\n")
                    if (partial)
                        append("Content-Range: bytes $rangeStart-$end/$total\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(head.toByteArray())
                if (!request.startsWith("HEAD")) {
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        var skipped = 0L
                        while (skipped < rangeStart) {
                            val n = input.skip(rangeStart - skipped)
                            if (n <= 0) break; skipped += n
                        }
                        val buf = ByteArray(64 * 1024)
                        var remaining = if (length > 0) length
                            else Long.MAX_VALUE
                        while (remaining > 0) {
                            val n = input.read(buf, 0,
                                minOf(buf.size.toLong(), remaining).toInt())
                            if (n < 0) break
                            out.write(buf, 0, n); remaining -= n
                        }
                    }
                }
                out.flush()
            }
        }
    }


    /**
     * Open the Cast route picker WITHOUT MediaRouteButton: that
     * view's constructor throws IllegalArgumentException
     * ("background can not be translucent: #0") under this app's
     * theme and crashed PlayerActivity on episode tap (v2.6.1).
     * Fully custom dialog: MediaRouter discovery + plain
     * AlertDialog, created lazily on explicit tap, themed opaque,
     * fully guarded — failure returns false, never crashes.
     * Chromecast feature itself is kept.
     */
    fun showChooser(ctx: Context): Boolean = runCatching {
        val themed = android.view.ContextThemeWrapper(
            ctx, R.style.Theme_SeBPlayer)
        val selector = androidx.mediarouter.media.MediaRouteSelector
            .Builder()
            .addControlCategory(
                com.google.android.gms.cast.CastMediaControlIntent
                    .categoryForCast(
                        com.google.android.gms.cast
                            .CastMediaControlIntent
                            .DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
            .build()
        val router = androidx.mediarouter.media.MediaRouter
            .getInstance(ctx)
        fun castRoutes() = router.routes.filter {
            !it.isDefault && it.matchesSelector(selector) }
        val names = mutableListOf<String>()
        val adapter = android.widget.ArrayAdapter(
            themed, android.R.layout.simple_list_item_1, names)
        fun refresh() {
            names.clear()
            val found = castRoutes()
            if (found.isEmpty()) names.add("Searching for TVs…")
            else found.forEach { names.add(it.name) }
            adapter.notifyDataSetChanged()
        }
        lateinit var dialog: android.app.AlertDialog
        val callback = object :
            androidx.mediarouter.media.MediaRouter.Callback() {
            override fun onRouteAdded(
                r: androidx.mediarouter.media.MediaRouter,
                route: androidx.mediarouter.media.MediaRouter.RouteInfo) =
                refresh()
            override fun onRouteRemoved(
                r: androidx.mediarouter.media.MediaRouter,
                route: androidx.mediarouter.media.MediaRouter.RouteInfo) =
                refresh()
            override fun onRouteChanged(
                r: androidx.mediarouter.media.MediaRouter,
                route: androidx.mediarouter.media.MediaRouter.RouteInfo) =
                refresh()
            override fun onRouteSelected(
                r: androidx.mediarouter.media.MediaRouter,
                route: androidx.mediarouter.media.MediaRouter.RouteInfo,
                reason: Int) { runCatching { dialog.dismiss() } }
        }
        dialog = android.app.AlertDialog.Builder(themed)
            .setTitle("Cast to TV")
            .setAdapter(adapter) { _, which ->
                castRoutes().getOrNull(which)?.let { router.selectRoute(it) }
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener {
                runCatching { router.removeCallback(callback) } }
            .create()
        router.addCallback(selector, callback,
            androidx.mediarouter.media.MediaRouter
                .CALLBACK_FLAG_REQUEST_DISCOVERY)
        refresh()
        dialog.show()
        // Bounded searching state: if discovery finds nothing in
        // 15s, replace the eternal "Searching for TVs…" row with a
        // plain explanation (routes arriving later still refresh).
        android.os.Handler(android.os.Looper.getMainLooper())
            .postDelayed({
                if (dialog.isShowing && castRoutes().isEmpty()) {
                    names.clear()
                    names.add(if (!Offline.hasNetwork(ctx))
                        "No Wi-Fi right now — Cast needs the same " +
                            "Wi-Fi as the TV."
                    else "No TV found. Same Wi-Fi as the TV? " +
                        "Is the TV on? Cancel and try again.")
                    adapter.notifyDataSetChanged()
                }
            }, 15_000)
        true
    }.getOrElse {
        CrashLog.record(ctx, "cast-chooser", it)
        false
    }

    /** Load [url] on the connected Cast session. False if none. */
    fun castUrl(ctx: Context, url: String, title: String,
                mime: String, positionMs: Long): Boolean {
        val session = runCatching {
            com.google.android.gms.cast.framework.CastContext
                .getSharedInstance(ctx).sessionManager
                .currentCastSession
        }.getOrNull() ?: return false
        val client = session.remoteMediaClient ?: return false
        val metadata = com.google.android.gms.cast.MediaMetadata(
            com.google.android.gms.cast.MediaMetadata.MEDIA_TYPE_MOVIE)
        metadata.putString(
            com.google.android.gms.cast.MediaMetadata.KEY_TITLE, title)
        val info = com.google.android.gms.cast.MediaInfo.Builder(url)
            .setStreamType(
                com.google.android.gms.cast.MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(mime)
            .setMetadata(metadata)
            .build()
        client.load(com.google.android.gms.cast.MediaLoadRequestData
            .Builder()
            .setMediaInfo(info)
            .setAutoplay(true)
            .setCurrentTime(positionMs)
            .build())
        return true
    }
}
