package com.ksra.sebplayer

/* Page-metadata fallback for the download sheet.
 *
 * yt-dlp alone is not enough: TikTok PHOTO posts (carousel) often make
 * the extractor fail or return no images, and then the sheet showed a
 * generic blue-arrow icon, the title "Download", generic quality rows
 * and "No images found" (phone trial 2026-12-12). This fetches the
 * public page HTML (no login) and parses:
 *  - og:/twitter: meta (title, image, video duration)
 *  - TikTok __UNIVERSAL_DATA_FOR_REHYDRATION__ / SIGI_STATE JSON
 *    (itemStruct.imagePost.images[].imageURL.urlList, desc, author,
 *    video cover/duration)
 *  - Instagram carousel JSON (carousel_media / edge_sidecar children,
 *    display_url, image_versions2 candidates)
 *  - TikTok oEmbed (title/thumbnail) with the resolved canonical URL
 * Pure parsing (parsePageMeta) is separated from fetching so it can be
 * unit-tested off-device with fixtures. */

data class PageMeta(val title: String = "", val thumbnail: String = "",
                    val durationSec: Long = 0L, val uploader: String = "",
                    val images: List<String> = emptyList(),
                    /** TikTok playAddr/downloadAddr from the public
                     *  page JSON — the video fallback when the
                     *  extractor is bot-walled. */
                    val videoUrl: String = "")

/** Merge two reads of the same post: first non-blank field wins,
 *  images keep the longer carousel, and [PageMeta.videoUrl] is
 *  carried through (the old hand-rolled merges dropped it, so a
 *  desktop-UA read that found playAddr lost it to the mobile-UA /
 *  oEmbed merge and the direct-video fallback never appeared). */
fun mergePageMeta(first: PageMeta, second: PageMeta): PageMeta =
    PageMeta(
        title = first.title.ifBlank { second.title },
        thumbnail = first.thumbnail.ifBlank { second.thumbnail }
            .ifBlank {
                (if (first.images.isNotEmpty()) first.images
                 else second.images).firstOrNull() ?: "" },
        durationSec = if (first.durationSec > 0) first.durationSec
            else second.durationSec,
        uploader = first.uploader.ifBlank { second.uploader },
        images = if (second.images.size > first.images.size)
            second.images else first.images,
        videoUrl = first.videoUrl.ifBlank { second.videoUrl })

private fun htmlUnescape(s: String): String = s
    .replace("&amp;", "&").replace("&quot;", "\"")
    .replace("&#39;", "'").replace("&apos;", "'")
    .replace("&lt;", "<").replace("&gt;", ">")
    .replace("\\u002F", "/").replace("\\/", "/")
    .trim()

private fun metaTags(html: String): Map<String, String> {
    val out = mutableMapOf<String, String>()
    val tagRe = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
    val attrRe = Regex("""([\w:-]+)\s*=\s*["']([^"']*)["']""")
    for (tag in tagRe.findAll(html.take(400_000))) {
        val attrs = attrRe.findAll(tag.value)
            .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
        val key = (attrs["property"] ?: attrs["name"] ?: "").lowercase()
        val content = attrs["content"] ?: continue
        if (key.isNotBlank() && content.isNotBlank() && key !in out)
            out[key] = htmlUnescape(content)
    }
    return out
}

private fun scriptJson(html: String, id: String): org.json.JSONObject? {
    val re = Regex(
        "<script[^>]*\\bid\\s*=\\s*[\"']" + Regex.escape(id) +
            "[\"'][^>]*>(.*?)</script>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    val body = re.find(html)?.groupValues?.get(1)?.trim() ?: return null
    return runCatching { org.json.JSONObject(body) }.getOrNull()
}

/** Parse public page HTML into sheet metadata. Never throws. */
fun parsePageMeta(htmlRaw: String, pageUrl: String): PageMeta {
    return runCatching {
        val html = htmlRaw
        val meta = metaTags(html)
        var title = meta["og:title"] ?: meta["twitter:title"] ?: ""
        if (title.isBlank()) title = Regex(
            "<title[^>]*>(.*?)</title>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)
            ?.let { htmlUnescape(it) } ?: ""
        var thumb = meta["og:image:secure_url"] ?: meta["og:image"]
            ?: meta["twitter:image"] ?: ""
        var duration = (meta["og:video:duration"]
            ?: meta["video:duration"])?.toLongOrNull() ?: 0L
        var uploader = ""
        var videoUrl = ""
        val images = mutableListOf<String>()
        fun addImage(u: String) {
            val clean = htmlUnescape(u)
            if (!clean.startsWith("http")) return
            // Dedupe by path: CDN variants of one photo differ only
            // in the signed query string.
            val path = imageDedupeKey(clean)
            if (images.none { imageDedupeKey(it) == path } &&
                images.size < 35) images += clean
        }
        fun urlListFirst(o: org.json.JSONObject?): String {
            val arr = o?.optJSONArray("urlList") ?: return ""
            for (i in 0 until arr.length()) {
                val u = arr.optString(i)
                if (u.startsWith("http")) return u
            }
            return ""
        }

        var nodes = 0
        var carouselSeen = false
        var itemSeen = false
        fun walk(node: Any?, depth: Int) {
            if (depth > 14 || nodes++ > 60_000) return
            when (node) {
                is org.json.JSONArray ->
                    for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                is org.json.JSONObject -> {
                    // TikTok photo post: imagePost.images[]. First
                    // carousel only — related posts further down the
                    // page JSON must not append their photos.
                    if (!carouselSeen)
                        node.optJSONObject("imagePost")?.let { post ->
                            val arr = post.optJSONArray("images")
                            if (arr != null && arr.length() > 0) {
                                carouselSeen = true
                                for (i in 0 until arr.length()) {
                                    val img = arr.optJSONObject(i)
                                        ?: continue
                                    // ONE url per slide: imageURL,
                                    // displayImage and the string
                                    // form are variants of the same
                                    // photo with different CDN paths,
                                    // so adding all three tripled
                                    // the carousel.
                                    addImage(urlListFirst(
                                        img.optJSONObject("imageURL"))
                                        .ifBlank { urlListFirst(
                                            img.optJSONObject(
                                                "displayImage")) }
                                        .ifBlank {
                                            img.optString("imageURL")
                                                .takeIf {
                                                    it.startsWith(
                                                        "http") }
                                                ?: "" })
                                }
                            }
                        }
                    // Instagram carousel: explicit containers only.
                    // (Generic display_url/imageURL anywhere in the
                    // page also matches related posts and covers —
                    // a real TikTok video page yielded 4 fake
                    // "images" that way.)
                    fun igBest(item: org.json.JSONObject): String {
                        var best = item.optString("display_url")
                        item.optJSONObject("image_versions2")
                            ?.optJSONArray("candidates")?.let { cands ->
                                var bestW = -1
                                for (i in 0 until cands.length()) {
                                    val c = cands.optJSONObject(i)
                                        ?: continue
                                    val u = c.optString("url")
                                    val w = c.optInt("width")
                                    if (u.startsWith("http") &&
                                        w >= bestW) {
                                        best = u; bestW = w
                                    }
                                }
                            }
                        return best
                    }
                    if (!carouselSeen) {
                        val carousel = node.optJSONArray("carousel_media")
                        val edges = node
                            .optJSONObject("edge_sidecar_to_children")
                            ?.optJSONArray("edges")
                        when {
                            carousel != null && carousel.length() > 0 -> {
                                carouselSeen = true
                                for (i in 0 until carousel.length())
                                    carousel.optJSONObject(i)?.let {
                                        addImage(igBest(it)) }
                            }
                            edges != null && edges.length() > 0 -> {
                                carouselSeen = true
                                for (i in 0 until edges.length())
                                    edges.optJSONObject(i)
                                        ?.optJSONObject("node")?.let {
                                            addImage(igBest(it)) }
                            }
                            // Single IG image post object.
                            node.has("image_versions2") &&
                                (node.has("code") ||
                                    node.has("shortcode")) &&
                                isInstagramHost(pageUrl) ->
                                addImage(igBest(node))
                        }
                    }
                    // Caption / author / cover / duration, only from
                    // item-shaped objects (has imagePost or video).
                    if ((node.has("imagePost") || node.has("video") ||
                        node.has("carousel_media")) && !itemSeen) {
                        itemSeen = true
                        val desc = node.optString("desc")
                            .ifBlank { node.optString("caption")
                                .takeIf { it.length in 1..500 } ?: "" }
                        if (desc.isNotBlank() &&
                            (title.isBlank() || title.length < desc.length &&
                                isTikTokHost(pageUrl)))
                            title = desc
                        node.optJSONObject("author")?.let { a ->
                            val id = a.optString("uniqueId")
                                .ifBlank { a.optString("username") }
                            if (id.isNotBlank() && uploader.isBlank())
                                uploader = "@" + id.removePrefix("@")
                        }
                        node.optJSONObject("video")?.let { v ->
                            // Real TikTok pages: cover is a plain
                            // string URL, not a urlList object.
                            if (thumb.isBlank()) thumb =
                                v.optString("cover")
                                    .takeIf { it.startsWith("http") }
                                    ?: v.optString("originCover")
                                        .takeIf { it.startsWith("http") }
                                    ?: urlListFirst(
                                        v.optJSONObject("cover"))
                                        .ifBlank { urlListFirst(
                                            v.optJSONObject("originCover")) }
                                    ?: ""
                            if (videoUrl.isBlank()) videoUrl =
                                v.optString("playAddr")
                                    .takeIf { it.startsWith("http") }
                                    ?: v.optString("downloadAddr")
                                        .takeIf { it.startsWith("http") }
                                    ?: urlListFirst(
                                        v.optJSONObject("playAddr"))
                            val d = v.optLong("duration")
                            if (duration <= 0 && d in 1..86_400)
                                duration = d
                        }
                    }
                    // Item data first: TikTok pages bury itemStruct
                    // after a huge i18n dictionary that would exhaust
                    // the node budget before reaching the post.
                    val keyList = mutableListOf<String>()
                    val keys = node.keys()
                    while (keys.hasNext()) keyList += keys.next()
                    fun priority(k: String) = when {
                        k.contains("video-detail") || k == "itemInfo" ||
                            k == "itemStruct" || k == "imagePost" -> 0
                        k.contains("i18n") || k.contains("translation") -> 2
                        else -> 1
                    }
                    for (k in keyList.sortedBy { priority(it) }) {
                        // Never collect avatars/profile pictures as
                        // carousel images.
                        if (k.contains("avatar", true) ||
                            k.contains("profile_pic", true) ||
                            k.contains("i18n") ||
                            k.contains("translation") ||
                            k == "music" || k == "stats" ||
                            k == "statsV2") continue
                        walk(node.opt(k), depth + 1)
                    }
                }
            }
        }
        for (id in listOf("__UNIVERSAL_DATA_FOR_REHYDRATION__",
                "SIGI_STATE", "__NEXT_DATA__")) {
            scriptJson(html, id)?.let { walk(it, 0) }
            if (images.isNotEmpty()) break
        }
        // Regex fallback: TikTok photomode CDN URLs embedded anywhere
        // in the page (escaped slashes normalised first).
        // Only for photo posts: on video pages photomode URLs belong
        // to related posts, not this one.
        if (images.isEmpty() && pageUrl.contains("/photo/")) {
            val flat = html.replace("\\u002F", "/").replace("\\/", "/")
            Regex("""https://[^\s"'<>\\]+""").findAll(flat).forEach { m ->
                val u = m.value.trimEnd(',', ')', ']', '}')
                if (u.contains("photomode") && isTikTokCdnHost(u))
                    addImage(u)
            }
        }
        // Generic site titles are not the post title.
        if (title in listOf("TikTok - Make Your Day", "TikTok",
                "Instagram", "YouTube")) title = ""
        if (thumb.isBlank() && images.isNotEmpty()) thumb = images.first()
        // Single-image post: og:image IS the photo.
        if (images.isEmpty() && thumb.startsWith("http") &&
            (pageUrl.contains("/photo/") ||
                pageUrl.contains("instagram.com/p/")))
            addImage(thumb)
        PageMeta(title.trim(), thumb.trim(), duration, uploader,
            images.toList(), videoUrl)
    }.getOrDefault(PageMeta())
}

private const val PAGE_UA_DESKTOP =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/120.0 Safari/537.36"
private const val PAGE_UA_MOBILE =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
        "Chrome/120 Mobile Safari/537.36"

private fun fetchHtml(url: String, ua: String): Pair<String, String> {
    val c = java.net.URL(url).openConnection()
        as java.net.HttpURLConnection
    try {
        c.connectTimeout = 8000; c.readTimeout = 12000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", ua)
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        c.setRequestProperty("Accept",
            "text/html,application/xhtml+xml,*/*;q=0.8")
        if (c.responseCode !in 200..299) return "" to url
        val finalUrl = c.url?.toString() ?: url
        val body = c.inputStream.use { input ->
            val buf = ByteArray(3_000_000)
            var n = 0
            while (n < buf.size) {
                val r = input.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            String(buf, 0, n, Charsets.UTF_8)
        }
        return body to finalUrl
    } finally { c.disconnect() }
}

private fun tiktokOembed(url: String): PageMeta {
    return runCatching {
        val u = "https://www.tiktok.com/oembed?url=" +
            java.net.URLEncoder.encode(url, "UTF-8")
        val c = java.net.URL(u).openConnection()
            as java.net.HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 10000
            c.setRequestProperty("User-Agent", PAGE_UA_MOBILE)
            if (c.responseCode !in 200..299) return@runCatching PageMeta()
            val j = org.json.JSONObject(
                c.inputStream.bufferedReader().use { it.readText() })
            PageMeta(title = j.optString("title"),
                thumbnail = j.optString("thumbnail_url"),
                uploader = j.optString("author_name")
                    .takeIf { it.isNotBlank() }
                    ?.let { "@" + it.removePrefix("@") } ?: "")
        } finally { c.disconnect() }
    }.getOrDefault(PageMeta())
}

/** Fetch + parse public page metadata; TikTok gets desktop-UA HTML
 *  (carries the rehydration JSON), then mobile UA, then oEmbed with
 *  the resolved canonical URL. Never throws. */
fun fetchPageMeta(pageUrl: String): PageMeta {
    if (!pageUrl.startsWith("http")) return PageMeta()
    var best = PageMeta()
    var finalUrl = pageUrl
    for (ua in listOf(PAGE_UA_DESKTOP, PAGE_UA_MOBILE)) {
        val (html, fin) = runCatching { fetchHtml(pageUrl, ua) }
            .getOrDefault("" to pageUrl)
        if (fin.isNotBlank()) finalUrl = fin
        if (html.isBlank()) continue
        val parsed = parsePageMeta(html, fin.ifBlank { pageUrl })
        best = mergePageMeta(best, parsed)
        val isPhoto = finalUrl.contains("/photo/") ||
            pageUrl.contains("/photo/")
        // A video post is only fully read once the direct video
        // URL is known too; otherwise try the other UA before
        // giving up on the fallback.
        if (best.title.isNotBlank() && best.thumbnail.isNotBlank() &&
            (if (isPhoto) best.images.isNotEmpty()
             else best.videoUrl.isNotBlank() ||
                 (!isTikTokHost(pageUrl) &&
                     !isInstagramHost(pageUrl)))) break
        if (!isTikTokHost(pageUrl) &&
            !isInstagramHost(pageUrl)) break
    }
    if (isTikTokHost(pageUrl) &&
        (best.title.isBlank() || best.thumbnail.isBlank())) {
        for (candidate in listOf(finalUrl, pageUrl).distinct()) {
            val oe = tiktokOembed(candidate)
            best = mergePageMeta(best, oe)
            if (best.title.isNotBlank() &&
                best.thumbnail.isNotBlank()) break
        }
    }
    if (best.thumbnail.isBlank() && best.images.isNotEmpty())
        best = best.copy(thumbnail = best.images.first())
    return best
}
