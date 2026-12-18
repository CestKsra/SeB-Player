package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Download-audit regressions: PageMeta merge carrying videoUrl,
 * explicit impersonate/no-impersonate ladders, exact host
 * matching, watermark ranking, completion capture choice,
 * shared-URL normalization/dedupe.
 */
class LinkDownloadAuditTest {

    @Test fun pageMetaMergeCarriesVideoUrl() {
        val desktop = PageMeta(title = "t", thumbnail = "th",
            videoUrl = "https://v16.tiktokcdn.com/play.mp4?sig=1")
        val mobile = PageMeta(title = "", thumbnail = "",
            uploader = "@u", images = listOf("https://x/1.jpg"))
        val merged = mergePageMeta(desktop, mobile)
        assertEquals(desktop.videoUrl, merged.videoUrl)
        assertEquals("@u", merged.uploader)
        assertEquals(1, merged.images.size)
        // Reverse order: videoUrl still survives.
        assertEquals(desktop.videoUrl,
            mergePageMeta(mobile, desktop).videoUrl)
        // Longer carousel wins, videoUrl kept.
        val many = PageMeta(images = listOf("a", "b", "c"))
        val m2 = mergePageMeta(desktop, many)
        assertEquals(3, m2.images.size)
        assertEquals(desktop.videoUrl, m2.videoUrl)
    }

    @Test fun parsePageMetaFixtureVideoAndOneImagePerSlide() {
        val html = """
            <html><head><meta property="og:title" content="post">
            </head><body>
            <script id="__UNIVERSAL_DATA_FOR_REHYDRATION__">
            {"__DEFAULT_SCOPE__":{"webapp.video-detail":{
              "itemInfo":{"itemStruct":{
                "desc":"hello","author":{"uniqueId":"someone"},
                "video":{"cover":"https://p.tiktokcdn.com/c.jpg",
                  "playAddr":"https://v16.tiktokcdn.com/v.mp4?sig=9",
                  "duration":21},
                "imagePost":{"images":[
                  {"imageURL":{"urlList":[
                    "https://p.tiktokcdn.com/a~tplv-photomode-image.jpeg?x=1"]},
                   "displayImage":{"urlList":[
                    "https://p.tiktokcdn.com/a2~tplv-photomode-image.jpeg?x=2"]}},
                  {"imageURL":{"urlList":[
                    "https://p.tiktokcdn.com/b~tplv-photomode-image.jpeg?x=3"]}}
                ]}}}}}}
            </script></body></html>""".trimIndent()
        val meta = parsePageMeta(html,
            "https://www.tiktok.com/@someone/photo/123")
        assertEquals("https://v16.tiktokcdn.com/v.mp4?sig=9",
            meta.videoUrl)
        assertEquals("@someone", meta.uploader)
        // One URL per slide, not imageURL+displayImage variants.
        assertEquals(2, meta.images.size)
    }

    @Test fun laddersHaveExplicitImpersonateAndPlainRungs() {
        val tt = "https://www.tiktok.com/@u/video/1"
        val read = readLadder(tt, capable = true)
        assertTrue(read.any { it.impersonate && !it.generic })
        assertTrue(read.any { !it.impersonate && !it.generic })
        assertTrue(read.any { it.generic })
        val dl = downloadLadder(tt, subsOnly = false,
            audioIntent = false, capable = true)
        assertTrue(dl.any {
            it.selectorKind == "primary" && it.impersonate })
        assertTrue(dl.any {
            it.selectorKind == "primary" && !it.impersonate })
        assertEquals(1, dl.count { it.withSubs })
        // Capability gate: no impersonate rungs when the engine
        // cannot impersonate (armeabi), plain rungs remain.
        assertTrue(readLadder(tt, capable = false)
            .none { it.impersonate })
        assertTrue(downloadLadder(tt, false, false, false)
            .none { it.impersonate })
        assertTrue(downloadLadder(tt, false, false, false)
            .isNotEmpty())
        // Social (IG): both kinds too. Other hosts: plain only.
        val ig = downloadLadder("https://www.instagram.com/reel/1",
            false, false, true)
        assertTrue(ig.any { it.impersonate })
        assertTrue(ig.any { !it.impersonate })
        assertTrue(downloadLadder("https://example.com/v",
            false, false, true).none { it.impersonate })
        // Audio intent tail is audio, subs-only is one rung.
        assertTrue(downloadLadder(tt, false, true, true)
            .any { it.selectorKind == "bestaudio" })
        assertEquals(1, downloadLadder(tt, true, false, true).size)
        assertTrue(impersonateCapable(listOf("arm64-v8a")))
        assertFalse(impersonateCapable(listOf("armeabi-v7a")))
    }

    @Test fun hostMatchingIsExact() {
        assertTrue(isTikTokHost("https://www.tiktok.com/@u/video/1"))
        assertTrue(isTikTokHost("https://vm.tiktok.com/ABC/"))
        assertTrue(isTikTokHost("https://vt.tiktok.com/ABC/"))
        assertTrue(isTikTokHost("https://tiktok.com/@u"))
        assertFalse(isTikTokHost("https://evil-tiktok.com/@u"))
        assertFalse(isTikTokHost(
            "https://tiktok.com.evil.example/@u"))
        assertFalse(isTikTokHost(
            "https://example.com/?next=tiktok.com"))
        assertNull(socialReferer("https://evil-tiktok.com/@u"))
        assertEquals("https://www.tiktok.com/",
            socialReferer("https://vm.tiktok.com/ABC/"))
        assertEquals("https://www.tiktok.com/",
            cdnReferer("https://v16-webapp-prime.tiktokcdn.com/v.mp4"))
        assertEquals("https://www.tiktok.com/",
            cdnReferer("https://v16.tiktokcdn-us.com/v.mp4"))
        assertNull(cdnReferer("https://tiktokcdn.evil.example/v.mp4"))
    }

    @Test fun watermarkedNeverOutranksCleanAndIsLabelled() {
        assertTrue(isWatermarkedFormat("download_addr-0", ""))
        assertTrue(isWatermarkedFormat("h264_720p", "watermarked"))
        assertFalse(isWatermarkedFormat("play_addr-0", "720p"))
        // Same height: watermarked has the better codec, clean
        // must still be the chosen row.
        val json = org.json.JSONObject("""
            {"title":"t","duration":30,"formats":[
              {"format_id":"download_addr-0","ext":"mp4",
               "width":720,"height":1280,"vcodec":"avc1.640028",
               "acodec":"mp4a.40.2","format_note":"watermarked",
               "filesize":5000000,"url":"https://cdn/w.mp4"},
              {"format_id":"play_addr-0","ext":"mp4",
               "width":720,"height":1280,"vcodec":"bytevc1.1.6",
               "acodec":"mp4a.40.2","format_note":"720p",
               "filesize":4000000,"url":"https://cdn/c.mp4"}
            ]}""")
        val info = parseDlInfo(json)
        val row = info.video.first { it.id == "v720" }
        assertTrue(row.selector!!.contains("play_addr-0"))
        assertFalse(row.detail.contains("watermarked"))
        // Watermarked only: chosen, but labelled.
        val only = org.json.JSONObject("""
            {"title":"t","duration":30,"formats":[
              {"format_id":"download_addr-0","ext":"mp4",
               "width":720,"height":1280,"vcodec":"avc1.640028",
               "acodec":"mp4a.40.2","format_note":"watermarked",
               "filesize":5000000,"url":"https://cdn/w.mp4"}
            ]}""")
        val row2 = parseDlInfo(only).video.first { it.id == "v720" }
        assertTrue(row2.detail.contains("watermarked"))
    }

    @Test fun captureChoiceIgnoresThumbSubsAndOtherJobs() {
        val tag = "abcd1234"
        val files = listOf(
            CapturedFile("Clip [$tag].jpg", 900_000),
            CapturedFile("Clip [$tag].en.vtt", 50_000),
            CapturedFile("Other [ffff0000].mp4", 90_000_000),
            CapturedFile("Clip [$tag].f137.mp4", 8_000_000),
            CapturedFile("Clip [$tag].mp4", 12_000_000),
            CapturedFile("Clip [$tag].m4a", 2_000_000))
        // Video intent: merged tagged mp4, not thumb/sub/other.
        assertEquals("Clip [$tag].mp4",
            chooseCapturedMedia(files, tag, false, false)?.name)
        // Audio intent: the audio file, not the bigger video.
        assertEquals("Clip [$tag].m4a",
            chooseCapturedMedia(files, tag, false, true)?.name)
        // Subs-only: the subtitle.
        assertEquals("Clip [$tag].en.vtt",
            chooseCapturedMedia(files, tag, true, false)?.name)
        // Nothing but a thumbnail: no main file.
        assertNull(chooseCapturedMedia(
            listOf(CapturedFile("Clip [$tag].jpg", 1000)),
            tag, false, false))
        // Partial scoping: own stream partial blocks, another
        // job's / stale different-title partial does not.
        assertTrue(partialBlocksCompletion(
            "Clip [$tag].f137.mp4.part", "Clip [$tag].mp4", tag))
        assertTrue(partialBlocksCompletion(
            "Clip [$tag].mp4.ytdl", "Clip [$tag].mp4", tag))
        assertFalse(partialBlocksCompletion(
            "Other [ffff0000].mp4.part", "Clip [$tag].mp4", tag))
        assertFalse(partialBlocksCompletion(
            "Clip [$tag].en.vtt", "Clip [$tag].mp4", tag))
    }

    @Test fun normalizeAndDedupeSharedUrls() {
        // Prefixed share text + bare vm. host.
        assertEquals("https://vm.tiktok.com/ABC123",
            normalizeSharedUrl(
                "Check this out vm.tiktok.com/ABC123/ wow"))
        assertEquals("https://www.tiktok.com/@u/video/1",
            normalizeSharedUrl(
                "look https://www.tiktok.com/@u/video/1" +
                    "?_t=xyz&share_app_id=1&is_from_webapp=1"))
        assertEquals("https://www.tiktok.com/@u/video/1",
            normalizeSharedUrl(
                "https://m.tiktok.com/@u/video/1?_r=1"))
        // Same post, different tracking: one dedupe key.
        assertEquals(
            linkDedupeKey(
                "https://www.tiktok.com/@u/video/1?_t=a", "Best"),
            linkDedupeKey(
                "shared: https://www.tiktok.com/@u/video/1?_t=b",
                "best"))
        // Signed CDN query is NOT stripped.
        assertEquals("https://cdn.example/v.mp4?sig=abc&_t=1",
            normalizeSharedUrl(
                "https://cdn.example/v.mp4?sig=abc&_t=1"))
        assertNull(normalizeSharedUrl("no link here"))
        // Carousel variant dedupe key.
        assertEquals(
            imageDedupeKey(
                "https://p.tiktokcdn.com/a~tplv-photomode-image:1080:1080.jpeg?x=1"),
            imageDedupeKey(
                "https://p.tiktokcdn.com/a~tplv-photomode-image:720:720.jpeg?x=2"))
    }

    @Test fun classifyReadErrorIsCapabilityAware() {
        val e = Exception("impersonate: curl_cffi not available")
        val url = "https://www.tiktok.com/@u/video/1"
        assertTrue(LinkDownloads.classifyReadError(url, e,
            capable = false).contains("arm64-only"))
        assertFalse(LinkDownloads.classifyReadError(url, e,
            capable = true).contains("arm64-only"))
    }
}
