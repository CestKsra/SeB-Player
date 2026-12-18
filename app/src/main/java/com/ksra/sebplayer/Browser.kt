package com.ksra.sebplayer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.async
import org.json.JSONArray
import org.json.JSONObject

/* In-app browser (SnapTube-style), discreet: opened from the drawer,
   Downloads, or by tapping the SeB Player logo/title (tutorial reveals
   it). On a video page a floating download button appears bottom-right
   and hands the page URL to the Seal/yt-dlp link engine. Only download
   content you own or have the right to download (Terms). */

/** Discreet bookmarks + history: encrypted on-device (SecureStore),
 *  never shown on Home, capped, and clearable in one tap. */
object BrowserStore {
    data class Entry(val url: String, val title: String, val at: Long)
    private fun prefs(ctx: android.content.Context) =
        ctx.getSharedPreferences("seb_browser", android.content.Context.MODE_PRIVATE)
    private fun read(ctx: android.content.Context, key: String): List<Entry> = try {
        val a = JSONArray(SecureStore.getString(prefs(ctx), key, "[]") ?: "[]")
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Entry(o.optString("u"), o.optString("t"), o.optLong("at"))
                .takeIf { it.url.isNotBlank() }
        }
    } catch (e: Exception) { emptyList() }
    private fun write(ctx: android.content.Context, key: String, list: List<Entry>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("u", it.url).put("t", it.title).put("at", it.at)) }
        val e = prefs(ctx).edit(); SecureStore.putString(e, key, a.toString()); e.apply()
    }
    fun bookmarks(ctx: android.content.Context) = read(ctx, "bookmarks")
    fun history(ctx: android.content.Context) = read(ctx, "history")
    fun isBookmarked(ctx: android.content.Context, url: String) =
        bookmarks(ctx).any { it.url == url }
    fun toggleBookmark(ctx: android.content.Context, url: String, title: String): Boolean {
        val cur = bookmarks(ctx)
        return if (cur.any { it.url == url }) {
            write(ctx, "bookmarks", cur.filterNot { it.url == url }); false
        } else {
            write(ctx, "bookmarks",
                (listOf(Entry(url, title.ifBlank { url }, System.currentTimeMillis())) + cur)
                    .distinctBy { it.url }.take(100)); true
        }
    }
    fun removeBookmark(ctx: android.content.Context, url: String) =
        write(ctx, "bookmarks", bookmarks(ctx).filterNot { it.url == url })
    fun recordHistory(ctx: android.content.Context, url: String, title: String) {
        if (!url.startsWith("http")) return
        val cur = history(ctx).filterNot { it.url == url }
        write(ctx, "history",
            (listOf(Entry(url, title.ifBlank { url }, System.currentTimeMillis())) + cur)
                .take(100))
    }
    fun clearHistory(ctx: android.content.Context) = write(ctx, "history", emptyList())
    fun clearAll(ctx: android.content.Context) {
        write(ctx, "history", emptyList()); write(ctx, "bookmarks", emptyList())
    }
}

/** Robust video-page detection: known hosts, generic URL patterns
 *  (view_video, /watch, /video/, /reel, /shorts, embeds, players),
 *  direct media files, and video-like paths. The live <video> probe
 *  in BrowserScreen covers everything else (SPA pages included). */
private fun isVideoPage(url: String): Boolean {
    val u = url.lowercase()
    val path = u.substringBefore('?').substringBefore('#')
    if (listOf(".mp4", ".mkv", ".webm", ".mov", ".m4v", ".mp3", ".m4a",
            ".m3u8", ".mpd").any { path.endsWith(it) }) return true
    val patterns = listOf(
        "youtube.com/watch", "youtube.com/shorts/", "youtube.com/live/",
        "youtube.com/embed/", "youtu.be/", "vimeo.com/", "player.vimeo.com",
        "dailymotion.com/video", "twitch.tv/videos", "twitch.tv/",
        "facebook.com/watch", "facebook.com/reel", "instagram.com/reel",
        "instagram.com/tv/", "tiktok.com/@", "tiktok.com/v/",
        "view_video", "viewvideo", "/watch", "watch?v=", "/video/",
        "/videos/", "/reel/", "/reels/", "/shorts/", "/embed/", "/player",
        "video.php", "play_video", "/stream/", "/episode/", "/episodes/")
    return patterns.any { it in u }
}

private fun isMediaUrl(u: String): Boolean {
    val path = u.lowercase().substringBefore('?').substringBefore('#')
    return listOf(".mp4", ".mkv", ".webm", ".mov", ".m4v", ".mp3", ".m4a",
        ".m3u8", ".mpd").any { path.endsWith(it) }
}

/** What to hand yt-dlp: the page URL for known/generic video pages
 *  (best quality + subtitles), or the direct media file when the page
 *  itself is just a player around one. Never shown in the UI. */
private fun downloadTarget(pageUrl: String, videoSrc: String): String {
    if (isMediaUrl(pageUrl)) return pageUrl
    val host = hostOf(pageUrl)
    val known = listOf("youtube.com", "youtu.be", "vimeo.com",
        "dailymotion.com", "twitch.tv", "facebook.com", "instagram.com",
        "tiktok.com").any { hostIs(host, it) }
    if (!known && videoSrc.startsWith("http") && isMediaUrl(videoSrc))
        return videoSrc
    return pageUrl
}

/** One-shot page for the internal browser (e.g. a trailer). */
object BrowserOpenRequest { var url: String? = null }

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(onBack: () -> Unit, onOpenDownloads: () -> Unit) {
    val ctx = LocalContext.current
    var url by remember {
        mutableStateOf(BrowserOpenRequest.url
            ?: "https://www.google.com/?hl=en&gl=US")
            .also { BrowserOpenRequest.url = null } }
    var address by remember { mutableStateOf(url) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf("") }
    var canBack by remember { mutableStateOf(false) }
    var showDl by remember { mutableStateOf(false) }
    var dlUrl by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("") }
    var showLibrary by remember { mutableStateOf(false) }
    var libraryTab by remember { mutableStateOf("Bookmarks") }
    var bookmarkTick by remember { mutableIntStateOf(0) }
    // Incognito: no history is recorded, bookmarks are cancelled
    // (star/library disabled), and everything is cleared on exit.
    var incognito by remember { mutableStateOf(true) }
    // Live page probe (SPA-safe): a real <video> element / og:type.
    var hasVideoElement by remember { mutableStateOf(false) }
    var videoSrc by remember { mutableStateOf("") }
    var videoPoster by remember { mutableStateOf("") }
    val toolbarVisible = remember { mutableStateOf(true) }
    val incognitoRef = remember { mutableStateOf(true) }
    val coachBounds = remember {
        mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    var showTutorial by remember { mutableStateOf(
        !ctx.getSharedPreferences("seb_tutorials", android.content.Context.MODE_PRIVATE)
            .getBoolean("browser_seen", false)) }
    val webRef = remember { arrayOfNulls<WebView>(1) }

    fun go(target: String) {
        val t = target.trim()
        if (t.isEmpty()) return
        val dest = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            "." in t && " " !in t -> "https://$t"
            else -> "https://www.google.com/search?hl=en&gl=US&q=" +
                java.net.URLEncoder.encode(t, "UTF-8")
        }
        url = dest; address = dest; loadError = ""
        toolbarVisible.value = true
        webRef[0]?.loadUrl(dest)
    }

    /** Incognito wipe: session data only. Bookmarks are the user's
     *  saved pages and must NEVER be wiped by incognito clear. */
    // CookieManager/WebStorage are process-global (no WebView
    // profiles without androidx.webkit), so an incognito wipe
    // also drops normal-mode logins. Only wipe when this
    // incognito session actually loaded a page (dirty flag,
    // persisted so a process death mid-session still wipes on
    // next open — but a clean open never destroys logins).
    fun incognitoDirty(): Boolean = ctx.getSharedPreferences(
        "seb_browser", android.content.Context.MODE_PRIVATE)
        .getBoolean("incognito_dirty", false)
    fun setIncognitoDirty(dirty: Boolean) {
        ctx.getSharedPreferences("seb_browser",
            android.content.Context.MODE_PRIVATE).edit()
            .putBoolean("incognito_dirty", dirty).apply()
    }
    fun clearIncognitoData(touchUi: Boolean = true) {
        setIncognitoDirty(false)
        // Session data only: normal-mode history/bookmarks survive
        // incognito use (previously wiped unconditionally).
        if (touchUi) bookmarkTick++
        webRef[0]?.apply {
            clearCache(true); clearHistory(); clearFormData()
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            @Suppress("DEPRECATION") settings.saveFormData = false
        }
        runCatching {
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            android.webkit.CookieManager.getInstance().flush()
            android.webkit.WebStorage.getInstance().deleteAllData()
        }
    }

    fun exitBrowser() {
        if (incognitoRef.value && incognitoDirty())
            clearIncognitoData()
        onBack()
    }

    fun probeVideo() {
        val w = webRef[0] ?: return
        val js = "(function(){var v=document.querySelector('video');" +
            "var og=document.querySelector('meta[property=\"og:type\"]');" +
            "return JSON.stringify({v:!!v," +
            "src:v?(v.currentSrc||v.src||''):'' ," +
            "poster:v?(v.poster||''):'' ," +
            "img:(document.querySelector('meta[property=\"og:image\"]')||{}).content||''," +
            "og:og?(og.content||''):''});})()"
        w.evaluateJavascript(js) { result ->
            runCatching {
                val inner = org.json.JSONTokener(result).nextValue() as? String
                    ?: return@runCatching
                val o = JSONObject(inner)
                hasVideoElement = o.optBoolean("v") ||
                    o.optString("og").startsWith("video")
                videoSrc = o.optString("src")
                videoPoster = o.optString("poster").ifBlank { o.optString("img") }
            }
        }
    }

    // SPA recheck: single-page apps (YouTube etc.) swap content without
    // a page load, so re-probe on URL change and every few seconds.
    LaunchedEffect(url) { probeVideo() }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(2500)
            probeVideo()
        }
    }
    LaunchedEffect(showTutorial) { if (showTutorial) toolbarVisible.value = true }
    LaunchedEffect(incognito) { incognitoRef.value = incognito }

    BackHandler {
        val w = webRef[0]
        if (w != null && w.canGoBack()) w.goBack() else exitBrowser()
    }

    if (showDl) {
        DownloadSheet(
            pageUrl = dlUrl.ifBlank { url },
            pageTitle = pageTitle, pageThumb = videoPoster,
            onDismiss = { showDl = false },
            onOpenDownloads = {
                showDl = false
                if (incognitoRef.value && incognitoDirty())
                    clearIncognitoData()
                onOpenDownloads()
            }
        )
    }

    if (showLibrary) {
        val bookmarks = remember(bookmarkTick, incognito) {
            if (incognito) emptyList() else BrowserStore.bookmarks(ctx) }
        val history = remember(bookmarkTick, incognito) {
            if (incognito) emptyList() else BrowserStore.history(ctx) }
        val entries = if (libraryTab == "Bookmarks") bookmarks else history
        ModalBottomSheet(onDismissRequest = { showLibrary = false }, containerColor = Card) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    listOf("Bookmarks", "History").forEach { tabName ->
                        FilterChip(selected = libraryTab == tabName,
                            onClick = { libraryTab = tabName },
                            modifier = Modifier.heightIn(min = 48.dp).heightIn(min = 48.dp),
                            label = { SebChipLabel(tabName, 13.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Amber,
                                selectedLabelColor = Color.Black,
                                labelColor = TextMuted, containerColor = Bg))
                        Spacer(Modifier.width(8.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    if (entries.isNotEmpty()) TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        if (libraryTab == "History") BrowserStore.clearHistory(ctx)
                        else BrowserStore.clearAll(ctx)
                        bookmarkTick++
                    }) {
                        SebLabel(if (libraryTab == "History")
                            "Clear history" else "Clear all",
                            color = Amber, fontSize = 13.sp)
                    }
                }
                Text(if (incognito)
                    "Incognito: nothing is recorded, bookmarks are off, and everything clears when you leave."
                    else "Stored encrypted on this phone only — never on Home.",
                    color = TextMuted, fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 6.dp))
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    runCatching { ctx.startActivity(android.content.Intent(
                        android.provider.Settings.ACTION_WIRELESS_SETTINGS)) }
                }) { Text("Private DNS (DNS-over-TLS): open phone settings › " +
                    "Network › Private DNS — your choice, e.g. one.one.one.one",
                    color = Amber, fontSize = 12.sp) }
                if (entries.isEmpty()) Text(
                    if (libraryTab == "Bookmarks")
                        "No bookmarks yet. Tap the star on any page to keep it here."
                    else "No history yet.",
                    color = TextMuted, fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 12.dp))
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(entries, key = { it.url }) { entry ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp)).background(Bg)
                            .border(1.dp, GoldBorder, RoundedCornerShape(14.dp))
                            .clickable { showLibrary = false; go(entry.url) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (libraryTab == "Bookmarks") Icons.Outlined.Star
                                else Icons.Outlined.History,
                                null, tint = Amber, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, color = TextMain, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                                Text(entry.url, color = TextMuted, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                            }
                            if (libraryTab == "Bookmarks") IconButton(onClick = {
                                BrowserStore.removeBookmark(ctx, entry.url)
                                bookmarkTick++
                            }) {
                                Icon(Icons.Outlined.Close, "Remove bookmark",
                                    tint = TextMuted, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Bg).sebSpecBackground()) {
    Column(Modifier.fillMaxSize()) {
        // Compact toolbar: one slim row, auto-hides while scrolling
        // down the page and returns on scroll up / near the top.
        AnimatedVisibility(
            visible = toolbarVisible.value || showTutorial,
            enter = expandVertically(
                androidx.compose.animation.core.tween(
                    Motion.screenMs)) +
                fadeIn(androidx.compose.animation.core.tween(
                    Motion.screenMs)),
            exit = shrinkVertically(
                androidx.compose.animation.core.tween(
                    Motion.screenMs)) +
                fadeOut(androidx.compose.animation.core.tween(
                    Motion.screenMs))
        ) {
        // New-style browser header: Card bar, GoldBorder
        // hairline under it, 40dp targets, pill address field.
        Column(Modifier.fillMaxWidth().background(Card)) {
        Row(Modifier.fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { exitBrowser() }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back",
                    tint = TextMain, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = { webRef[0]?.goBack() }, enabled = canBack,
                modifier = Modifier.size(32.dp)) {
                Icon(Icons.Outlined.ChevronLeft, "Previous page",
                    tint = if (canBack) TextMain else TextMuted,
                    modifier = Modifier.size(20.dp))
            }
            // Custom field: Material OutlinedTextField at 40dp clips the
            // URL text vertically (its internal padding exceeds the
            // height). BasicTextField centred in a pill never clips.
            BasicTextField(
                value = address, onValueChange = { address = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontFamily = SebSpec.Inter,
                    color = TextMain, fontSize = 13.sp, lineHeight = 18.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go(address) }),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Amber),
                modifier = Modifier.weight(1f).height(48.dp)
                    .coachTarget(coachBounds, "address"),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(999.dp))
                        .background(Bg)
                        .border(1.dp, GoldBorder, RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.CenterStart) {
                        if (address.isEmpty()) Text("Search or type a link",
                            color = TextMuted, fontSize = 13.sp, maxLines = 1)
                        inner()
                    }
                }
            )
            val bookmarked = remember(url, bookmarkTick, incognito) {
                !incognito && BrowserStore.isBookmarked(ctx, url) }
            IconButton(onClick = {
                if (incognito) {
                    Toast.makeText(ctx,
                        "Bookmarks are off in incognito", Toast.LENGTH_SHORT).show()
                    return@IconButton
                }
                val now = BrowserStore.toggleBookmark(ctx, url, pageTitle)
                bookmarkTick++
                Toast.makeText(ctx,
                    if (now) "Bookmarked — kept discreetly in the browser"
                    else "Bookmark removed", Toast.LENGTH_SHORT).show()
            }, modifier = Modifier.size(36.dp).coachTarget(coachBounds, "bookmark")) {
                Icon(if (bookmarked) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                    "Bookmark this page", tint = Amber,
                    modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = { showLibrary = true },
                modifier = Modifier.size(36.dp).coachTarget(coachBounds, "library")) {
                Icon(Icons.Outlined.History, "Bookmarks & history",
                    tint = if (incognito) TextMuted else TextMain,
                    modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = {
                val next = !incognito
                incognito = next
                incognitoRef.value = next // directly, not via effect lag
                webRef[0]?.settings?.apply {
                    cacheMode = if (next) WebSettings.LOAD_NO_CACHE
                        else WebSettings.LOAD_DEFAULT
                    @Suppress("DEPRECATION") saveFormData = false
                }
                // Leaving incognito wipes its session (only if
                // it loaded anything). Entering incognito must
                // NOT wipe the normal session/logins.
                if (!next && incognitoDirty()) clearIncognitoData()
                webRef[0]?.settings?.cacheMode = if (next)
                    WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
                Toast.makeText(ctx, if (incognito)
                    "Incognito on — no history, bookmarks off, clears on exit"
                    else "Incognito off — session cleared", Toast.LENGTH_SHORT).show()
            }, modifier = Modifier.size(36.dp).coachTarget(coachBounds, "incognito")) {
                Icon(Icons.Outlined.VisibilityOff, "Incognito",
                    tint = if (incognito) Amber else TextMuted,
                    modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = { showTutorial = true },
                modifier = Modifier.size(40.dp).coachTarget(coachBounds, "help")) {
                Icon(Icons.Outlined.HelpOutline, "Browser tutorial",
                    tint = TextMuted, modifier = Modifier.size(20.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(GoldBorder))
        }
        }
        if (incognito) Row(
            Modifier.fillMaxWidth().background(Color.Black)
                .padding(horizontal = 12.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.VisibilityOff, null, tint = Amber,
                modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
            Text("Incognito — clears on exit", color = Amber, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold)
        }
        if (Settings.adBlock && AdBlock.blockedCount > 0) Row(
            Modifier.fillMaxWidth().background(Color.Black)
                .padding(horizontal = 12.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Shield, null, tint = Amber,
                modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
            Text("${AdBlock.blockedCount} ads/trackers blocked",
                color = Amber, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold)
        }
        // Page loading uses the S spinner (SebLoading, overlaid
        // on the page below), not a generic progress bar.
        if (loadError.isNotBlank() || !Offline.isOnline(ctx)) Row(
            Modifier.fillMaxWidth().background(Card)
                .border(1.dp, GoldBorder)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CloudOff, null, tint = Amber,
                modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(9.dp))
            Text(loadError.ifBlank {
                    "You are offline. Pages need internet — " +
                    "everything already on your device still works." },
                color = TextMain, fontSize = 12.5.sp, lineHeight = 17.sp,
                modifier = Modifier.weight(1f))
            TextButton(onClick = {
                loadError = ""; webRef[0]?.reload() ?: go(address)
            }, modifier = Modifier.heightIn(min = 48.dp).height(44.dp)) {
                SebLabel("Retry", color = Amber, fontSize = 13.5.sp)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { c ->
                    WebView(c).apply {
                        webRef[0] = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        @Suppress("DEPRECATION")
                        settings.saveFormData = false
                        settings.cacheMode = if (incognitoRef.value)
                            WebSettings.LOAD_NO_CACHE
                        else WebSettings.LOAD_DEFAULT
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        // Scrollbar glitch fix: no native scrollbars, no
                        // overscroll glow fighting the page scroll.
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        scrollBarStyle = android.view.View.SCROLLBARS_INSIDE_OVERLAY
                        overScrollMode = android.view.View.OVER_SCROLL_NEVER
                        var scrollAccum = 0
                        setOnScrollChangeListener { _, _, scrollY, _, oldY ->
                            val dy = scrollY - oldY
                            if (scrollY < 80) {
                                toolbarVisible.value = true; scrollAccum = 0
                            } else {
                                scrollAccum += dy
                                if (scrollAccum > 60) {
                                    toolbarVisible.value = false; scrollAccum = 0
                                } else if (scrollAccum < -40) {
                                    toolbarVisible.value = true; scrollAccum = 0
                                }
                            }
                        }
                        settings.setSupportMultipleWindows(false)
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        webChromeClient = object : WebChromeClient() {
                            override fun onCreateWindow(
                                v: WebView?, isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: android.os.Message?): Boolean {
                                if (Settings.adBlock) {
                                    AdBlock.blockedCount++
                                    return false // popup blocked
                                }
                                return super.onCreateWindow(
                                    v, isDialog, isUserGesture, resultMsg)
                            }
                            override fun onReceivedTitle(v: WebView?, t: String?) {
                                if (!t.isNullOrBlank()) pageTitle = t
                                probeVideo()
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?, req: WebResourceRequest?
                            ): android.webkit.WebResourceResponse? {
                                val u = req?.url?.toString() ?: return null
                                if (req.isForMainFrame != true &&
                                    AdBlock.isBlocked(u)) {
                                    AdBlock.blockedCount++
                                    return android.webkit.WebResourceResponse(
                                        "text/plain", "utf-8",
                                        java.io.ByteArrayInputStream(
                                            ByteArray(0)))
                                }
                                return null
                            }
                            override fun shouldOverrideUrlLoading(
                                view: WebView?, req: WebResourceRequest?
                            ): Boolean {
                                val u = req?.url?.toString() ?: return false
                                return !(u.startsWith("http://") || u.startsWith("https://"))
                            }
                            override fun onReceivedError(
                                v: WebView?,
                                req: android.webkit.WebResourceRequest?,
                                err: android.webkit.WebResourceError?
                            ) {
                                if (req?.isForMainFrame == true) {
                                    loading = false
                                    loadError = if (!Offline.isOnline(ctx))
                                        "You are offline. This page needs " +
                                            "internet — reconnect, then Retry."
                                    else "This page could not load. " +
                                        "Check the link or your connection, " +
                                        "then Retry."
                                }
                            }
                            override fun onPageStarted(v: WebView?, u: String?, f: Bitmap?) {
                                loading = true
                                hasVideoElement = false; videoSrc = ""
                                if (u != null) { url = u; address = u }
                            }
                            override fun onPageFinished(v: WebView?, u: String?) {
                                loading = false
                                if (Offline.isOnline(ctx)) loadError = ""
                                pageTitle = v?.title ?: pageTitle
                                if (u != null) {
                                    url = u; address = u
                                    if (incognitoRef.value)
                                        setIncognitoDirty(true)
                                    else
                                        BrowserStore.recordHistory(ctx, u, pageTitle)
                                }
                                canBack = v?.canGoBack() == true
                                if (Settings.adBlock) v?.evaluateJavascript(
                                    AdBlock.COSMETIC_JS, null)
                                probeVideo()
                            }
                            override fun doUpdateVisitedHistory(
                                v: WebView?, u: String?, reload: Boolean
                            ) {
                                if (u != null && u != url) { url = u; address = u }
                                canBack = v?.canGoBack() == true
                                probeVideo()
                            }
                        }
                        // Wipe before first load ONLY if a previous
                        // incognito session died dirty; wiping on
                        // every open destroyed normal-mode logins
                        // (incognito is the default mode).
                        if (incognitoRef.value && incognitoDirty())
                            runCatching {
                            android.webkit.CookieManager.getInstance()
                                .removeAllCookies(null)
                            android.webkit.WebStorage.getInstance()
                                .deleteAllData()
                            clearCache(true); clearHistory()
                        }
                        loadUrl(url)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            // S-spinner overlay AFTER AndroidView so it draws
            // above the WebView, never under it.
            if (loading) Box(Modifier.align(Alignment.TopCenter)
                .padding(top = 14.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.Black.copy(alpha = 0.55f))
                .border(1.dp, GoldBorder, RoundedCornerShape(50))
                .padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SebLoading(size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    SebLabel("Loading…", color = TextMain, fontSize = 12.5.sp)
                }
            }
            val showFab = isVideoPage(url) || hasVideoElement || showTutorial
            if (showFab) {
                val onYouTube = "youtube.com" in url || "youtu.be" in url
                Box(
                    Modifier.align(Alignment.BottomEnd)
                        .padding(end = 14.dp,
                            bottom = if (onYouTube) 76.dp else 18.dp)
                        .size(50.dp).clip(CircleShape).background(Amber)
                        .border(1.dp, Color.Black.copy(alpha = 0.35f), CircleShape)
                        .coachTarget(coachBounds, "download")
                        .clickable {
                            dlUrl = downloadTarget(url, videoSrc)
                            showDl = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.Download, "Download this video",
                        tint = Color.Black, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
    if (showTutorial) {
        val steps = remember { listOf(
            CoachStep("Search or type a link",
                "The hidden browser: YouTube and the web inside SeB. " +
                "Type a search or paste a link here. The bar hides while " +
                "you scroll down and comes back when you scroll up.", "address"),
            CoachStep("Bookmark discreetly",
                "Tap the star to keep a page. Bookmarks and history are " +
                "encrypted on this phone and never shown on Home.", "bookmark"),
            CoachStep("Bookmarks & history",
                "Open them here, remove a bookmark, or clear history in " +
                "one tap whenever you want a clean slate.", "library"),
            CoachStep("Incognito",
                "Tap the eye-off icon for incognito: no history is kept, " +
                "bookmarks are off, and everything clears when you leave " +
                "the browser.", "incognito"),
            CoachStep("Download from video pages",
                "On a video page a small gold download button appears " +
                "above the site's own bar. Tap it for Video / Audio / " +
                "Subtitles quality cards. Only download content you own " +
                "or may legally download.", "download"),
            CoachStep("Replay anytime",
                "Tap ? whenever you want this tour again.", "help")
        ) }
        CoachMarkTour(steps, coachBounds,
            introTitle = "Browser",
            introBody = "YouTube and the web inside SeB, with a download button on video pages. It opens on Google and keeps nothing when you leave.") {
            showTutorial = false
            ctx.getSharedPreferences("seb_tutorials", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("browser_seen", true).apply()
        }
    }
    }
    DisposableEffect(Unit) {
        onDispose {
            // Every exit path (including parent removing this screen)
            // wipes the incognito session; bookmarks are kept.
            if (incognitoRef.value && incognitoDirty())
                clearIncognitoData(touchUi = false)
            webRef[0]?.destroy()
            webRef[0] = null
        }
    }
}


/** YouTube thumbnail straight from the video id - instant, no fetch. */
private fun youtubeThumb(url: String): String {
    val id = Regex("(?:v=|youtu\\.be/|shorts/|embed/)([A-Za-z0-9_-]{6,})")
        .find(url)?.groupValues?.get(1) ?: return ""
    return "https://i.ytimg.com/vi/$id/hqdefault.jpg"
}

/** og:image / twitter:image / video poster from the page HTML. */
private fun fetchOgImage(pageUrl: String): String = runCatching<String> {
    val c = java.net.URL(pageUrl).openConnection()
        as java.net.HttpURLConnection
    c.connectTimeout = 8000; c.readTimeout = 10000
    c.instanceFollowRedirects = true
    c.setRequestProperty("User-Agent",
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
    val html = c.inputStream.bufferedReader().use { r ->
        val buf = CharArray(65536); val n = r.read(buf)
        if (n > 0) String(buf, 0, n) else ""
    }
    val q = "[\"']"
    val patterns = listOf(
        Regex("<meta[^>]+property=$q" + "og:image(?::secure_url)?$q[^>]+content=$q([^\"']+)$q", RegexOption.IGNORE_CASE),
        Regex("<meta[^>]+content=$q([^\"']+)$q[^>]+property=$q" + "og:image$q", RegexOption.IGNORE_CASE),
        Regex("<meta[^>]+name=$q" + "twitter:image$q[^>]+content=$q([^\"']+)$q", RegexOption.IGNORE_CASE),
        Regex("<video[^>]+poster=$q([^\"']+)$q", RegexOption.IGNORE_CASE))
    var found = ""
    for (p in patterns) {
        val m = p.find(html)?.groupValues?.get(1)
            ?.replace("&amp;", "&")?.trim().orEmpty()
        found = when {
            m.startsWith("http") -> m
            m.startsWith("//") -> "https:$m"
            m.startsWith("/") ->
                java.net.URL(java.net.URL(pageUrl), m).toString()
            else -> ""
        }
        if (found.isNotEmpty()) break
    }
    found
}.getOrDefault("")

/** og:image + og:video:duration + og:title in one fetch, so the
 *  sheet can show the real thumbnail and estimate sizes even when
 *  the extractor fails (TikTok trial: generic rows, size unknown). */
private data class OgMeta(val thumb: String, val durationSec: Long,
                          val title: String)
private fun fetchOgMeta(pageUrl: String): OgMeta {
    // TikTok oEmbed: reliable thumbnail/title without cookies.
    if (isTikTokHost(pageUrl)) {
        val o = runCatching {
            val u = "https://www.tiktok.com/oembed?url=" +
                java.net.URLEncoder.encode(pageUrl, "UTF-8")
            val c = java.net.URL(u).openConnection()
                as java.net.HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 10000
            c.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            val body = c.inputStream.bufferedReader().use { it.readText() }
            val j = org.json.JSONObject(body)
            OgMeta(j.optString("thumbnail_url"), 0L, j.optString("title"))
        }.getOrNull()
        if (o != null && o.thumb.startsWith("http")) {
            val d = runCatching { fetchOgDuration(pageUrl) }.getOrDefault(0L)
            return o.copy(durationSec = d)
        }
    }
    val thumb = fetchOgImage(pageUrl)
    return OgMeta(thumb, runCatching { fetchOgDuration(pageUrl) }
        .getOrDefault(0L), "")
}
private fun fetchOgDuration(pageUrl: String): Long = runCatching {
    val c = java.net.URL(pageUrl).openConnection()
        as java.net.HttpURLConnection
    c.connectTimeout = 8000; c.readTimeout = 10000
    c.instanceFollowRedirects = true
    c.setRequestProperty("User-Agent",
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
    val html = c.inputStream.bufferedReader().use { r ->
        val buf = CharArray(131072); val n = r.read(buf)
        if (n > 0) String(buf, 0, n) else ""
    }
    val m = Regex("""og:video:duration[^>]+content=["'](\d+)""",
        RegexOption.IGNORE_CASE).find(html)
        ?: Regex("""content=["'](\d+)["'][^>]+og:video:duration""",
            RegexOption.IGNORE_CASE).find(html)
        ?: Regex(""""duration"\s*:\s*(\d{1,5})""").find(html)
    m?.groupValues?.get(1)?.toLongOrNull() ?: 0L
}.getOrDefault(0L)

/** Polished download sheet: thumbnail, title, duration and
    Video / Audio / Subtitles tabs with quality cards + sizes.
    The raw URL is never shown. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadSheet(pageUrl: String, pageTitle: String, pageThumb: String = "",
                          onDismiss: () -> Unit, onOpenDownloads: () -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf("Video") }
    var info by remember(pageUrl) { mutableStateOf<DlInfo?>(null) }
    var loadingInfo by remember(pageUrl) { mutableStateOf(true) }
    var selected by remember(pageUrl) { mutableStateOf<String?>(null) }
    var retryTick by remember(pageUrl) { mutableIntStateOf(0) }

    var ogThumb by remember(pageUrl) { mutableStateOf("") }
    var ogDuration by remember(pageUrl) { mutableLongStateOf(0L) }
    var ogTitle by remember(pageUrl) { mutableStateOf("") }
    LaunchedEffect(pageUrl, retryTick) {
        ogThumb = pageThumb.ifBlank { youtubeThumb(pageUrl) }
        if (ogThumb.startsWith("//")) ogThumb = "https:$ogThumb"
        if (ogThumb.startsWith("/")) ogThumb = runCatching {
            java.net.URL(java.net.URL(pageUrl), ogThumb).toString() }.getOrDefault("")
        loadingInfo = true
        // Thumbnail and qualities in parallel — neither waits for the other.
        kotlinx.coroutines.coroutineScope {
            val infoJob = async { LinkDownloads.fetchInfo(ctx, pageUrl) }
            val ogJob = async(kotlinx.coroutines.Dispatchers.IO) {
                fetchOgMeta(pageUrl) }
            val og = ogJob.await()
            if (ogThumb.isBlank()) ogThumb = og.thumb
            ogDuration = og.durationSec; ogTitle = og.title
            info = infoJob.await()
        }
        loadingInfo = false
    }

    // Real content only: no generic Video/Audio/Subtitles fallback.
    // A photo carousel must land on Images alone, and an unreadable
    // link gets a plain error + Retry — never invented quality rows
    // with invented sizes (the old fallback priced an Instagram
    // image carousel at Best ~107 MB from a made-up 180 s duration).
    val availableTabs = if (loadingInfo || info == null) emptyList()
        else buildList {
            if (info!!.video.isNotEmpty()) add("Video")
            if (info!!.audio.isNotEmpty()) add("Audio")
            if (info!!.images.isNotEmpty()) add("Images")
            if (info!!.subtitles.isNotEmpty()) add("Subtitles")
        }
    LaunchedEffect(availableTabs) {
        if (availableTabs.isNotEmpty() && tab !in availableTabs) {
            tab = availableTabs.first(); selected = null
        }
    }
    // No one-frame Video flash before the tab correction lands.
    val effectiveTab = if (tab in availableTabs) tab
        else availableTabs.firstOrNull() ?: tab
    val options = when (effectiveTab) {
        "Audio" -> info?.audio ?: emptyList()
        "Subtitles" -> info?.subtitles ?: emptyList()
        else -> info?.video ?: emptyList()
    }
    val chosen = options.firstOrNull { it.id == selected }
        ?: options.firstOrNull()
    val title = info?.title?.takeIf { it.isNotBlank() }
        ?: ogTitle.takeIf { it.isNotBlank() }
        ?: pageTitle.takeIf { it.isNotBlank() }
        ?: info?.uploader?.takeIf { it.isNotBlank() }
        ?: when {
            isTikTokHost(pageUrl) && pageUrl.contains("/photo/") ->
                "TikTok photo post"
            isTikTokHost(pageUrl) -> "TikTok video"
            isInstagramHost(pageUrl) -> "Instagram post"
            hostIs(hostOf(pageUrl), "youtube.com") ||
                hostIs(hostOf(pageUrl), "youtu.be") ->
                "YouTube video"
            else -> "Download"
        }
    val durationLabel = (info?.durationSec?.takeIf { it > 0 } ?: ogDuration)
        .takeIf { it > 0 }?.let { fmtDuration(it * 1000) } ?: ""

    ModalBottomSheet(onDismissRequest = onDismiss,
        containerColor = SebSpec.SurfaceLo) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)
            .padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverArt(info?.images?.firstOrNull()
                    ?: info?.thumbnail?.takeIf { it.isNotBlank() }
                    ?: ogThumb, title,
                    Modifier.width(112.dp).aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp)), exactOnly = true)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = SebSpecType.rowName,
                        color = TextMain, fontSize = 16.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    val meta = listOf(info?.uploader ?: "", durationLabel)
                        .filter { it.isNotBlank() }.joinToString(" • ")
                    if (meta.isNotBlank()) Text(meta,
                        style = SebSpecType.rowMeta, color = TextMuted,
                        fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                    if (loadingInfo) Row(
                        Modifier.padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        SebLoading(size = 14.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Reading this link…", color = TextMuted, fontSize = 12.sp)
                    }
                }
            }
            if (!Offline.isOnline(ctx)) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(Bg).border(1.dp, GoldBorder,
                        RoundedCornerShape(14.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.CloudOff, null, tint = Amber,
                        modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("You are offline, so this link can't be " +
                        "read yet. Queue it in Downloads and tap " +
                        "Resume / Retry there when you reconnect.",
                        color = TextMain, fontSize = 12.5.sp,
                        lineHeight = 17.sp)
                }
            }
            // Tabs only for real content: hidden while reading and
            // on error, so a photo post never flashes Video/Audio.
            if (availableTabs.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(Bg).border(1.dp, GoldBorder, RoundedCornerShape(14.dp))
                .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                availableTabs.forEach { t ->
                    val active = effectiveTab == t
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                        .background(if (active) Amber else Color.Transparent)
                        .clickable { tab = t; selected = null }
                        .heightIn(min = 48.dp).padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center) {
                        SebLabel(t, fontSize = 13.5.sp,
                            color = if (active) Color.Black else TextMuted)
                    }
                }
            }
            }
            Spacer(Modifier.height(12.dp))
            if (loadingInfo) {
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    SebLoading(size = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Reading this link…", color = TextMuted,
                        fontSize = 14.sp)
                }
            } else if (info == null || availableTabs.isEmpty()) {
                // Plain error + Retry; no fake tabs/qualities/sizes.
                Column(Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp)).background(Bg)
                    .border(1.dp, GoldBorder, RoundedCornerShape(14.dp))
                    .padding(14.dp)) {
                    Text("Couldn't read this link", color = TextMain,
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (!Offline.isOnline(ctx))
                        "You are offline. Reconnect and tap Retry, " +
                            "or queue the link in Downloads for later."
                        else LinkDownloads.lastReadErrorFor(pageUrl)
                            ?: "The site may need sign-in, may be " +
                            "blocking downloads, or this post may " +
                            "have nothing downloadable. Check your " +
                            "connection and try again.",
                        color = TextMuted, fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(top = 6.dp))
                    LinkDownloads.lastReadTechFor(pageUrl)?.takeIf {
                        it.isNotBlank() }?.let { tech ->
                        Text(tech.take(160),
                            color = TextMuted.copy(alpha = .6f),
                            fontSize = 10.sp, maxLines = 2,
                            fontFamily = androidx.compose.ui.text
                                .font.FontFamily.Monospace,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { retryTick++ },
                        modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber,
                            contentColor = Color.Black)) {
                        SebLabel("Retry", fontSize = 14.5.sp)
                    }
                    TextButton(onClick = {
                        LinkDownloads.enqueue(ctx, pageUrl, "Best",
                            subs = true, thumb = false,
                            displayTitle = title)
                        Toast.makeText(ctx,
                            "Queued — progress in Downloads",
                            Toast.LENGTH_LONG).show()
                        onDismiss()
                    }, modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth()) {
                        SebLabel("Queue download anyway",
                            color = Amber, fontSize = 13.sp)
                    }
                }
            } else if (effectiveTab == "Images") {
                val imgs = info?.images ?: emptyList()
                var selectedImgs by remember(pageUrl, imgs.size) {
                    mutableStateOf(imgs.toSet()) }
                if (imgs.isEmpty()) Text(
                    "No images found on this link.",
                    color = TextMuted, fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 10.dp))
                else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${imgs.size} image(s) • " +
                            "${selectedImgs.size} selected • " +
                            (info?.imagesTotalLabel(
                                imgs.indices.filter { imgs[it] in selectedImgs })
                                ?: "total size unknown"),
                            color = TextMain, fontSize = 14.sp,
                            modifier = Modifier.weight(1f))
                        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { selectedImgs = imgs.toSet() }) {
                            SebLabel("Select all", color = Amber, fontSize = 13.sp) }
                        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { selectedImgs = emptySet() }) {
                            SebLabel("None", color = TextMuted, fontSize = 13.sp) }
                    }
                    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                        columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),
                        modifier = Modifier.heightIn(max = 320.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(imgs.size) { idx ->
                            val img = imgs[idx]
                            val sel = img in selectedImgs
                            Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                                .border(if (sel) 2.dp else 1.dp,
                                    if (sel) Amber else GoldBorder, RoundedCornerShape(12.dp))
                                .clickable {
                                    selectedImgs = if (sel) selectedImgs - img
                                        else selectedImgs + img
                                }) {
                                CoverArt(img, title, Modifier.fillMaxSize())
                                Text(info?.imageSizeLabel(idx) ?: "size unknown",
                                    color = Color.White, fontSize = 12.sp,
                                    modifier = Modifier.align(Alignment.BottomStart)
                                        .padding(6.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color.Black.copy(alpha = 0.65f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp))
                                if (sel) Icon(Icons.Outlined.CheckCircle, "Selected",
                                    tint = Amber, modifier = Modifier.align(Alignment.TopEnd)
                                        .padding(4.dp).size(20.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        val picked = imgs.indices.filter { imgs[it] in selectedImgs }
                        LinkDownloads.downloadImages(ctx,
                            picked.map { imgs[it] }, title,
                            picked.map { info?.imageSizes?.getOrElse(it) { 0L } ?: 0L })
                        Toast.makeText(ctx, "Downloading images — progress in notifications",
                            Toast.LENGTH_LONG).show()
                        onDismiss()
                    }, enabled = selectedImgs.isNotEmpty(),
                        modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Color.Black)) {
                        Icon(Icons.Outlined.Download, null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        SebLabel("Download ${selectedImgs.size} image(s)",
                            fontSize = 14.5.sp)
                    }
                }
            } else {
                LazyColumn(Modifier.heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(options, key = { it.id }) { opt ->
                        val active = chosen?.id == opt.id
                        Row(Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (active)
                                Amber.copy(alpha = 0.13f) else Bg)
                            .border(1.dp,
                                if (active) Amber else GoldBorder,
                                RoundedCornerShape(14.dp))
                            .clickable { selected = opt.id }
                            .heightIn(min = 64.dp)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                when (effectiveTab) {
                                    "Audio" -> Icons.Outlined.MusicNote
                                    "Subtitles" -> Icons.Outlined.Subtitles
                                    else -> Icons.Outlined.Movie
                                },
                                null, tint = Amber,
                                modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(opt.label, color = TextMain, fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold)
                                if (opt.detail.isNotBlank()) Text(opt.detail,
                                    color = TextMuted, fontSize = 12.sp)
                            }
                            // Size only as reported/probed, or
                            // approx. from a reported bitrate (parsed
                            // upstream). Unknown stays unknown --
                            // never invent duration/bitrate here.
                            Text(opt.sizeLabel, color = Amber,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold)
                            if (active) {
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.Outlined.CheckCircle, "Selected",
                                    tint = Amber, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
            if (!loadingInfo && info != null &&
                availableTabs.isNotEmpty() && effectiveTab != "Images") {
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    val opt = chosen ?: return@Button
                    if (!LinkDownloads.isValidUrl(pageUrl)) {
                        Toast.makeText(ctx, "That link can't be downloaded",
                            Toast.LENGTH_LONG).show()
                        return@Button
                    }
                    when (effectiveTab) {
                        "Subtitles" -> LinkDownloads.enqueue(ctx, pageUrl,
                            "Subtitles ${opt.label}", subs = true, thumb = false,
                            subLangs = opt.subLang ?: "ar.*,en.*",
                            subsOnly = true, autoSubs = opt.autoSubs,
                            displayTitle = title, expectedBytes = opt.sizeBytes)
                        "Audio" -> LinkDownloads.enqueue(ctx, pageUrl,
                            opt.label, subs = false, thumb = false,
                            formatSelector = opt.selector,
                            extractAudio = opt.extractAudio,
                            displayTitle = title, expectedBytes = opt.sizeBytes)
                        else -> LinkDownloads.enqueue(ctx, pageUrl,
                            opt.label, subs = true, thumb = false,
                            formatSelector = opt.selector,
                            displayTitle = title, expectedBytes = opt.sizeBytes)
                    }
                    Toast.makeText(ctx,
                        "Download started — progress in Downloads & notifications",
                        Toast.LENGTH_LONG).show()
                    onDismiss()
                },
                enabled = chosen != null &&
                    !(effectiveTab == "Subtitles" && info != null &&
                        info!!.subtitles.isEmpty() && !loadingInfo),
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Amber, contentColor = Color.Black)
            ) {
                Icon(Icons.Outlined.Download, null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                SebLabel(when (effectiveTab) {
                    "Audio" -> "Download audio"
                    "Subtitles" -> "Download subtitles"
                    else -> "Download video"
                }, fontSize = 14.5.sp)
            }
            Row(Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Only download content you own or may legally download.",
                    color = TextMuted, fontSize = 12.sp,
                    modifier = Modifier.weight(1f))
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onOpenDownloads) {
                    SebLabel("Downloads", color = Amber, fontSize = 13.sp)
                }
            }
            }
        }
    }
}

/** In-app browser ad/tracker blocker: domain + path rules, cosmetic
 *  hiding, popup blocking. Count is per browser session. */
object AdBlock {
    var blockedCount by androidx.compose.runtime.mutableIntStateOf(0)
    private val domains = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google", "pagead2.googlesyndication.com",
        "amazon-adsystem.com", "adsystem.com", "adnxs.com", "adsrvr.org",
        "taboola.com", "outbrain.com", "criteo.com", "criteo.net",
        "pubmatic.com", "rubiconproject.com", "openx.net", "smartadserver.com",
        "adform.net", "yieldmo.com", "sharethrough.com", "teads.tv",
        "moatads.com", "adsafeprotected.com", "scorecardresearch.com",
        "quantserve.com", "hotjar.com", "fullstory.com", "mixpanel.com",
        "segment.io", "amplitude.com", "branch.io", "appsflyer.com",
        "adjust.com", "kochava.com", "facebook.net/tr", "connect.facebook.net",
        "analytics.twitter.com", "ads.twitter.com", "ads.linkedin.com",
        "snap.licdn.com", "bat.bing.com", "clarity.ms", "mc.yandex",
        "popads.net", "popcash.net", "propellerads.com", "adsterra.com",
        "exoclick.com", "juicyads.com", "trafficjunky.net", "hilltopads.com",
        "clickadu.com", "adcash.com", "mgid.com", "revcontent.com",
        "zedo.com", "casalemedia.com", "contextweb.com", "lijit.com",
        "sovrn.com", "indexww.com", "33across.com", "triplelift.com")
    private val pathHints = listOf(
        "/ads/", "/ad/", "/advert", "/banner", "/popunder", "/popup",
        "/track", "/pixel", "/analytics", "/beacon", "adframe", "adslot")
    fun isBlocked(url: String): Boolean {
        if (!Settings.adBlock) return false
        val u = url.lowercase()
        val host = runCatching { java.net.URL(u).host }.getOrDefault("")
        if (domains.any { host == it || host.endsWith(".$it") ||
                u.contains(it) }) return true
        // Path hints only on non-main-frame style resources.
        return pathHints.any { u.contains(it) } &&
            !u.contains("youtube.com") && !u.contains("google.com/search")
    }
    const val COSMETIC_JS = """
        (function(){try{
          var css='[id*="ad-"],[id*="-ad"],[class*="ad-"],[class*="-ad"],'+
            '[class*="advert"],[id*="advert"],ins.adsbygoogle,'+
            'iframe[src*="doubleclick"],iframe[src*="googlesyndication"],'+
            '[class*="banner-ad"],[id*="banner"],[class*="popup"],'+
            '[id*="popup"],[class*="cookie-consent"],[id*="cookie-banner"]'+
            '{display:none!important;visibility:hidden!important;}';
          var st=document.createElement('style');st.textContent=css;
          document.head&&document.head.appendChild(st);
          window.open=function(){return null;};
        }catch(e){}})();
    """
}
