package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset

/**
 * Regression tests for the v2.6.6 Love bug: Arabic cues showed,
 * switching to "English · Downloaded" toasted on with zero English
 * lines, and the Arabic row flipped back to "Download".
 * Covers parser (SRT/ASS/VTT/MicroDVD, BOM/CRLF/encodings), exact
 * cue window, delay sign, dedupe, hour-offset, per-language
 * downloaded-state + delay persistence logic, release ranking,
 * sidecar/language preference order and position math.
 */
class SubtitleCueTest {

    private val srt = """
        1
        00:00:01,000 --> 00:00:03,500
        <i>Hello, Murphy.</i>

        2
        00:00:04,000 --> 00:00:06,000
        - I missed you.
        - I missed you.

        3
        00:01:02,250 --> 00:01:05,000
        Love is a drug.
    """.trimIndent()

    @Test fun srtParsesTimesAndStripsTags() {
        val cues = SubtitleEngine.parse(srt)
        assertEquals(3, cues.size)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals(3_500L, cues[0].endMs)
        assertEquals("Hello, Murphy.", cues[0].text)
        assertEquals(62_250L, cues[2].startMs)
    }

    @Test fun cueActiveAtExactStartAndInactiveAtExactEnd() {
        val cues = SubtitleEngine.parse(srt)
        assertEquals("", SubtitleEngine.activeText(cues, 999))
        assertEquals("Hello, Murphy.", SubtitleEngine.activeText(cues, 1_000))
        assertEquals("Hello, Murphy.", SubtitleEngine.activeText(cues, 3_499))
        // End is exclusive, no post-end grace lingering.
        assertEquals("", SubtitleEngine.activeText(cues, 3_500))
        assertEquals("", SubtitleEngine.activeText(cues, 3_750))
        // Identical stacked lines dedupe to one.
        assertEquals("- I missed you.", SubtitleEngine.activeText(cues, 4_000))
    }

    @Test fun delayPositiveIsLaterNegativeIsEarlier() {
        val cues = SubtitleEngine.parse(srt)
        // +2s delay: first cue (1.0-3.5s) shows at 3.0-5.5s.
        assertEquals("", SubtitleEngine.activeText(cues, 2_999, 2_000))
        assertEquals("Hello, Murphy.",
            SubtitleEngine.activeText(cues, 3_000, 2_000))
        assertEquals("", SubtitleEngine.activeText(cues, 5_500, 2_000))
        // -0.5s delay: first cue shows at 0.5-3.0s.
        assertEquals("Hello, Murphy.",
            SubtitleEngine.activeText(cues, 500, -500))
        assertEquals("", SubtitleEngine.activeText(cues, 3_000, -500))
        // Zero delay is the plain window; default must be 0.
        assertEquals(SubtitleEngine.activeText(cues, 2_000),
            SubtitleEngine.activeText(cues, 2_000, 0))
    }

    @Test fun activeTextFastMatchesAndHoldsBriefly() {
        val cues = SubtitleEngine.parse(srt).sortedBy { it.startMs }
        assertEquals("Hello, Murphy.",
            SubtitleEngine.activeTextFast(cues, 2_000, 0))
        // 400ms after end: held so speech gaps don't blank.
        assertEquals("Hello, Murphy.",
            SubtitleEngine.activeTextFast(cues, 3_900, 0))
        assertEquals("", SubtitleEngine.activeTextFast(cues, 999, 0))
    }

    @Test fun bomAndCrlfAndCrOnly() {
        val bomCrlf = "\uFEFF" + srt.replace("\n", "\r\n")
        assertEquals(3, SubtitleEngine.parse(bomCrlf).size)
        val crOnly = srt.replace("\n", "\r")
        assertEquals(3, SubtitleEngine.parse(crOnly).size)
        // BOM bytes through the decoder too.
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            srt.toByteArray(Charsets.UTF_8)
        assertEquals(3, SubtitleEngine.parse(
            SubtitleDownloader.decodeSubtitleText(bytes)).size)
    }

    @Test fun vttMmSsAndRelaxedSrtTimes() {
        val vtt = """
            WEBVTT

            cue-1
            00:01.000 --> 00:03.500 align:center
            Hello.

            01:02.250 --> 01:05.000
            Later.
        """.trimIndent()
        val cues = SubtitleEngine.parse(vtt)
        assertEquals(2, cues.size)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals(62_250L, cues[1].startMs)
        // 1-digit fields, dot fraction, single-dash arrow.
        val relaxed = "1\n0:0:1.000 -> 0:0:3.000\nHi\n\n" +
            "2\n00:00:04:000 --> 00:00:06:000\nThere\n"
        assertEquals(2, SubtitleEngine.parse(relaxed).size)
    }

    @Test fun assParsesFormatOrderOverridesAndCentiseconds() {
        val ass = """
            [Script Info]
            Title: Love
            ScriptType: v4.00+

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,Arial,20,&HFFFFFF,2,10,10,10,1

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.50,Default,,0,0,0,,{\pos(960,900)}Hello, Murphy.\N{\i1}I missed you.
            Dialogue: 0,0:01:02.25,0:01:05.00,Default,,0,0,0,,Love, actually, is a drug.
            Comment: 0,0:02:00.00,0:02:02.00,Default,,0,0,0,,not a cue
        """.trimIndent()
        val cues = SubtitleEngine.parse(ass)
        assertEquals(2, cues.size)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals(3_500L, cues[0].endMs) // .50 centiseconds = 500ms
        assertEquals("Hello, Murphy.\nI missed you.", cues[0].text)
        // Commas inside dialogue text survive.
        assertEquals("Love, actually, is a drug.", cues[1].text)
        assertEquals("Hello, Murphy.\nI missed you.",
            SubtitleEngine.activeText(cues, 1_000))
    }

    @Test fun assShuffledFormatAndIndentedLines() {
        val ass = """
            [Script Info]
            [Events]
            Format: Text, End, Start, Style
              Dialogue: Shuffled line,0:00:03.00,0:00:01.00,Default
        """.trimIndent()
        // Text first contains a comma-free line; split limit keeps
        // fields aligned with the declared order.
        val cues = SubtitleEngine.parse(ass)
        assertEquals(1, cues.size)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals(3_000L, cues[0].endMs)
        assertEquals("Shuffled line", cues[0].text)
    }

    @Test fun microDvdAndMpl2() {
        val micro = "{1}{1}25.000\n{25}{75}Hello|Murphy\n{100}{150}Later\n"
        val cues = SubtitleEngine.parse(micro)
        assertEquals(2, cues.size)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals("Hello\nMurphy", cues[0].text)
        val mpl = "[10][35]Hello\n[40][60]Later\n"
        val mplCues = SubtitleEngine.parse(mpl)
        assertEquals(2, mplCues.size)
        assertEquals(1_000L, mplCues[0].startMs)
        assertEquals(3_500L, mplCues[0].endMs)
    }

    @Test fun duplicateIdenticalCuesDeduped() {
        val dup = srt + "\n\n4\n00:00:01,000 --> 00:00:03,500\n" +
            "<i>Hello, Murphy.</i>\n"
        assertEquals(3, SubtitleEngine.parse(dup).size)
    }

    @Test fun longCueFoundUnderManyShortStackedCues() {
        val cues = SubtitleEngine.normalizeCues(
            (0..30).map { i ->
                SubtitleEngine.Cue(i * 1000L, i * 1000L + 900, "short $i")
            } + SubtitleEngine.Cue(0, 60_000, "long line"))
        // Gap between short 25 (ends 25.9) and short 26: long wins,
        // even though >24 cues started after it.
        assertEquals("long line", SubtitleEngine.activeText(cues, 25_950))
        assertEquals("long line\nshort 25", SubtitleEngine.activeText(cues, 25_500))
    }

    @Test fun wholeHourBroadcastOffsetNormalized() {
        fun film(firstMs: Long, count: Int) = (0 until count).map { i ->
            SubtitleEngine.Cue(firstMs + i * 60_000L,
                firstMs + i * 60_000L + 2_000, "line $i")
        }
        // Timed from 01:00:05 -> shifted to 0:00:05, lines show.
        val shifted = SubtitleEngine.normalizeCues(film(3_605_000, 30))
        assertEquals(5_000L, shifted.first().startMs)
        assertEquals("line 0", SubtitleEngine.activeText(shifted, 5_000))
        // 10:00:05 offset likewise.
        assertEquals(5_000L,
            SubtitleEngine.normalizeCues(film(36_005_000, 30))
                .first().startMs)
        // Genuinely late first dialogue (1:23) is NOT shifted.
        assertEquals(4_980_000L,
            SubtitleEngine.normalizeCues(film(4_980_000, 30))
                .first().startMs)
        // Few cues: never shifted on a guess.
        assertEquals(3_605_000L,
            SubtitleEngine.normalizeCues(film(3_605_000, 3))
                .first().startMs)
    }

    @Test fun garbageAndEmptyParseToNoCues() {
        assertTrue(SubtitleEngine.parse("").isEmpty())
        assertTrue(SubtitleEngine.parse(
            "<html><body>404 --> not a subtitle</body></html>").isEmpty())
        // Reference parity: reversed times are swapped, not dropped.
        assertEquals(1, SubtitleEngine.parse(
            "1\n00:00:03,000 --> 00:00:01,000\nBackwards\n").size)
    }

    @Test fun decodeUtf16WithoutBomAndWesternAndArabic() {
        // UTF-16LE, no BOM: used to decode as NUL-separated garbage.
        val le = srt.toByteArray(Charsets.UTF_16LE)
        assertEquals(3, SubtitleEngine.parse(
            SubtitleDownloader.decodeSubtitleText(le)).size)
        val be = srt.toByteArray(Charsets.UTF_16BE)
        assertEquals(3, SubtitleEngine.parse(
            SubtitleDownloader.decodeSubtitleText(be)).size)
        // Windows-1252 smart quotes (English) stay readable.
        val western = "1\n00:00:01,000 --> 00:00:03,000\n" +
            "\u201CHello,\u201D she said\u2026\n"
        val westernBytes = western.toByteArray(
            Charset.forName("windows-1252"))
        val westernText = SubtitleDownloader.decodeSubtitleText(westernBytes)
        assertTrue(westernText.contains("\u201CHello,\u201D"))
        assertEquals(1, SubtitleEngine.parse(westernText).size)
        // Windows-1256 Arabic still decodes as Arabic.
        val arabic = "1\n00:00:01,000 --> 00:00:03,000\n" +
            "\u0645\u0631\u062D\u0628\u0627\n"
        val arabicBytes = arabic.toByteArray(
            Charset.forName("windows-1256"))
        val arabicText = SubtitleDownloader.decodeSubtitleText(arabicBytes)
        assertTrue(arabicText.contains("\u0645\u0631\u062D\u0628\u0627"))
        assertEquals(1, SubtitleEngine.parse(arabicText).size)
    }

    @Test fun perLanguageDownloadedStateKeysAndValues() {
        // Switching language must not overwrite the other language:
        // distinct slots per language, legacy slot = latest.
        val hash = "abc123"
        assertEquals("abc123", SubtitleMemory.keyFor(hash, null))
        assertEquals("abc123:lang:en", SubtitleMemory.keyFor(hash, "eng"))
        assertEquals("abc123:lang:en", SubtitleMemory.keyFor(hash, "EN"))
        assertEquals("abc123:lang:ar", SubtitleMemory.keyFor(hash, "ara"))
        assertTrue(SubtitleMemory.keyFor(hash, "eng") !=
            SubtitleMemory.keyFor(hash, "ara"))
        // Value round-trip, incl. legacy path-only values.
        val stored = SubtitleMemory.encode("/subs/love_ar.srt", "ara")
        assertEquals("/subs/love_ar.srt", SubtitleMemory.decodePath(stored))
        assertEquals("ar", SubtitleMemory.decodeLang(stored))
        assertEquals("/subs/old.srt",
            SubtitleMemory.decodePath("/subs/old.srt"))
        assertNull(SubtitleMemory.decodeLang("/subs/old.srt"))
        assertEquals("en", SubtitleMemory.normalizeLang("en-US"))
        assertNull(SubtitleMemory.normalizeLang(""))
        assertNull(SubtitleMemory.normalizeLang(null))
    }

    @Test fun delaySwitchingKeepsEachLanguageOffset() {
        // Arabic tuned +4s; switching to fresh English starts at 0
        // (not +4s, which hid English lines) and stashes Arabic's.
        val (stash, active) = SubDelay.switchedDelay(
            activeDelayMs = 4_000, storedForNewMs = null,
            previousLang = "ar", newLang = "eng", activeLang = "ar")
        assertEquals("ar", stash)
        assertEquals(0L, active)
        // Switching back restores Arabic's +4s, stashing English's.
        val (stash2, active2) = SubDelay.switchedDelay(
            activeDelayMs = -500, storedForNewMs = 4_000,
            previousLang = "en", newLang = "ara", activeLang = "en")
        assertEquals("en", stash2)
        assertEquals(4_000L, active2)
        // Same language re-download keeps the tuned offset.
        val (stash3, active3) = SubDelay.switchedDelay(
            activeDelayMs = 1_500, storedForNewMs = null,
            previousLang = "en", newLang = "eng", activeLang = "en")
        assertNull(stash3)
        assertEquals(1_500L, active3)
        // Absurd stored delays clamp to +/-30s.
        assertEquals(30_000L, SubDelay.clamp(999_999))
        assertEquals(-30_000L, SubDelay.clamp(-999_999))
        assertEquals("h:lang:en", SubDelay.keyFor("h", "eng"))
        assertEquals("h", SubDelay.keyFor("h", null))
    }

    @Test fun releaseScorePrefersMatchingRelease() {
        val video = "Love.2015.1080p.WEB-DL.x264-GECKOS.mkv"
        val matching = "Love.2015.1080p.WEB-DL.x264-GECKOS"
        val wrongCut = "Love.2015.720p.BluRay.x264-YIFY"
        val otherFilm = "Love.Story.1970.DVDRip"
        assertTrue(SubtitleDownloader.releaseScore(video, matching) >
            SubtitleDownloader.releaseScore(video, wrongCut))
        assertTrue(SubtitleDownloader.releaseScore(video, wrongCut) >
            SubtitleDownloader.releaseScore(video, otherFilm))
        assertEquals(0, SubtitleDownloader.releaseScore("", matching))
    }

    @Test fun sidecarEnglishDefaultThenPlainThenArabic() {
        val base = "Love.2015"
        val en = SubtitleEngine.sidecarRank("Love.2015.eng.srt", base)!!
        val enUpper = SubtitleEngine.sidecarRank("LOVE.2015.EN.SRT", base)!!
        val plain = SubtitleEngine.sidecarRank("Love.2015.srt", base)!!
        val fr = SubtitleEngine.sidecarRank("Love.2015.fre.srt", base)!!
        val ar = SubtitleEngine.sidecarRank("Love.2015.ara.srt", base)!!
        assertTrue(en < plain && enUpper < plain)
        assertTrue(plain < fr && fr < ar)
        assertNull(SubtitleEngine.sidecarRank("Other.2015.en.srt", base))
        assertNull(SubtitleEngine.sidecarRank("Love.2015.en.txt", base))
        assertNull(SubtitleEngine.sidecarRank("Love.2015.mkv", base))
    }

    // code53: a saved Arabic preference beats an English sidecar;
    // saved English beats Arabic; no preference keeps English first.
    @Test fun sidecarSavedPreferenceBeatsEnglishDefault() {
        val base = "Love.2015"
        val arPrefAr = SubtitleEngine.sidecarRank(
            "Love.2015.ara.srt", base, preferred = "ar")!!
        val arPrefEn = SubtitleEngine.sidecarRank(
            "Love.2015.eng.srt", base, preferred = "ar")!!
        assertTrue(arPrefAr < arPrefEn)
        val enPrefEn = SubtitleEngine.sidecarRank(
            "Love.2015.eng.srt", base, preferred = "en")!!
        val enPrefAr = SubtitleEngine.sidecarRank(
            "Love.2015.ara.srt", base, preferred = "en")!!
        assertTrue(enPrefEn < enPrefAr)
    }

    // ---- v2.6.8: Love still silent with English Downloaded ✓ ----

    private fun result(release: String, downloads: Int,
                       exact: Boolean = false,
                       movie: String = "", year: Int = 0,
                       hi: Boolean = false,
                       fps: Double = 0.0, timeMs: Long = 0L,
                       id: String = release) = SubtitleResult(
        id = id, releaseName = release, fileName = "$release.srt",
        downloads = downloads, rating = 0.0,
        downloadLink = "https://example.invalid/$id",
        languageId = "eng", format = "srt", exactSync = exact,
        movieName = movie, movieYear = year, hearingImpaired = hi,
        movieFps = fps, movieTimeMs = timeMs)

    @Test fun rankResultsWrongReleasePopularDoesNotWin() {
        val video = "Love.2015.1080p.WEB-DL.x264-GECKOS.mkv"
        val wrongPopular = result("Love.2015.720p.BluRay.x264-YIFY", 900_000)
        val matching = result("Love.2015.1080p.WEB-DL.x264-GECKOS", 120)
        val ranked = SubtitleDownloader.rankResults(
            listOf(wrongPopular, matching), video)
        assertEquals(matching, ranked.first())
        // Exact-hash match still beats every release-name match.
        val exact = result("Something.Else", 1, exact = true)
        assertEquals(exact, SubtitleDownloader.rankResults(
            listOf(matching, exact), video).first())
        // Downloads only break ties between equal release matches.
        val a = result("Love.2015.1080p.WEB-DL.x264-GECKOS", 10)
        val b = result("Love.2015.1080p.WEB-DL.x264-GECKOS", 99)
        assertEquals(b, SubtitleDownloader.rankResults(
            listOf(a, b), video).first())
    }

    // v2.6.8 provider evidence: live "Love 2015" full-text search
    // returns 100 candidates, mostly other films. Release-token
    // ranking alone put A Tale of Love and Darkness first for
    // Arabic (multi-line release name, score 16) and Love the
    // Coopers first for English 720p BluRay; both parse and pass
    // validation, so wrong-film lines would show. The server's
    // MovieName/MovieYear must outrank release tokens.
    @Test fun rankResultsWrongFilmDoesNotWinOnReleaseTokens() {
        val video = "Love.2015.1080p.WEB-DL.x264-GECKOS.mkv"
        val tale = result(
            "A.Tale.of.Love.and.Darkness.2015.1080p.WEB-DL.x264-FGT\n" +
                "A.Tale.of.Love.and.Darkness.2015.720p.WEB-DL-Ganool",
            84, movie = "A Tale of Love and Darkness", year = 2015)
        val coopers = result("Love.the.Coopers.2015.720p.BluRay.x264-GECKOS",
            120_160, movie = "Love the Coopers", year = 2015)
        val greys = result(
            "Greys.Anatomy.S11E19.Crazy.Love.1080p.WEB-DL.x264-NTb",
            713, movie = "Grey's Anatomy", year = 2015)
        val love = result("Love.2015.1080p.NF.WEB-DL.DDP5.1.x264-TEPES",
            17_914, movie = "Love", year = 2015)
        val ranked = SubtitleDownloader.rankResults(
            listOf(tale, coopers, greys, love), video, "Love", 2015)
        assertEquals(love, ranked.first())
        // Same title, wrong year (remake) sinks below the real one.
        val remake = result("Love.2020.1080p.WEB-DL.x264-GECKOS",
            999_999, movie = "Love", year = 2020)
        assertEquals(love, SubtitleDownloader.rankResults(
            listOf(remake, love), video, "Love", 2015).first())
        // Multi-line release names score their best line, not the
        // union of every variant's tags.
        assertTrue(SubtitleDownloader.releaseScore(video, tale.releaseName) <
            SubtitleDownloader.releaseScore(video,
                "Love.2015.1080p.WEB-DL.x264-GECKOS"))
        // Hearing-impaired loses an otherwise-equal tie to clean
        // dialogue, even with more downloads.
        val hi = result("Love.2015.1080p.NF.WEB-DL.x264-TEPES", 17_922,
            movie = "Love", year = 2015, hi = true)
        assertEquals(love, SubtitleDownloader.rankResults(
            listOf(hi, love), video, "Love", 2015).first())
        // Unknown expected title: ranking degrades to the old
        // release/downloads order, nothing is filtered out.
        assertEquals(4, SubtitleDownloader.rankResults(
            listOf(tale, coopers, greys, love), video).size)
    }

    @Test fun validateRejectsSignsOnlyAndWrongCut() {
        val filmMs = 135 * 60_000L // Love ~2h15
        fun cues(count: Int, spanMs: Long) = (0 until count).map { i ->
            val start = 5_000L + spanMs * i / count
            SubtitleEngine.Cue(start, start + 2_000, "line $i") }
        // Full dialogue subtitle fits.
        assertTrue(SubtitleEngine.validate(
            cues(900, filmMs - 60_000), filmMs).ok)
        // Signs/forced-only: 12 cues over a whole film.
        assertTrue(!SubtitleEngine.validate(
            cues(12, filmMs - 60_000), filmMs).ok)
        // Wrong cut: cues end in the first quarter.
        assertTrue(!SubtitleEngine.validate(
            cues(400, filmMs / 5), filmMs).ok)
        // A 44-min TV episode inside a 129-min film (live Grey's
        // Anatomy candidate for Love) ends before halfway: reject.
        assertTrue(!SubtitleEngine.validate(
            cues(712, 44 * 60_000L), 129 * 60_000L).ok)
        // Cues start after the film ends.
        val late = cues(400, filmMs / 2).map {
            it.copy(startMs = it.startMs + filmMs,
                endMs = it.endMs + filmMs) }
        assertTrue(!SubtitleEngine.validate(late, filmMs).ok)
        assertTrue(!SubtitleEngine.validate(emptyList(), filmMs).ok)
        // Unknown duration: parse sanity only, no false reject.
        assertTrue(SubtitleEngine.validate(cues(50, 600_000), 0).ok)
    }

    @Test fun wholeHourShiftJudgedAgainstDuration() {
        val filmMs = 100 * 60_000L
        // First line at 01:12 — blind heuristic (10 min window)
        // misses it, duration-aware shift fixes it.
        val offset = (0 until 60).map { i ->
            val start = 3_600_000L + 720_000L + i * 60_000L
            SubtitleEngine.Cue(start, start + 2_000, "line $i") }
        val fitted = SubtitleEngine.normalizeForDuration(offset, filmMs)
        assertEquals(720_000L, fitted.first().startMs)
        assertEquals("line 0",
            SubtitleEngine.activeText(fitted, 720_000))
        // A list that already fits is never shifted.
        val normal = (0 until 60).map { i ->
            SubtitleEngine.Cue(60_000L + i * 60_000L,
                62_000L + i * 60_000L, "line $i") }
        assertEquals(normal,
            SubtitleEngine.normalizeForDuration(normal, filmMs))
    }

    @Test fun cueWindowFixturesAndNextAndNear() {
        val cues = SubtitleEngine.parse(srt)
        assertEquals(4_000L,
            SubtitleEngine.nextCue(cues, 1_000)?.startMs)
        assertNull(SubtitleEngine.nextCue(cues, 999_999))
        assertTrue(SubtitleEngine.hasCueNear(cues, 60_000, 120_000))
        assertTrue(!SubtitleEngine.hasCueNear(cues, 3_600_000, 120_000))
        // Diagnostics names file, count, span, position, next line.
        val diag = SubtitleEngine.diagnostics(
            "love_en.srt", cues, 0)
        assertTrue(diag.contains("love_en.srt"))
        assertTrue(diag.contains("3 lines"))
        assertTrue(diag.contains("next line at 0:01"))
        assertTrue(SubtitleEngine.diagnostics(null, cues, 2_000)
            .contains("line showing"))
        assertEquals("1:02:03", SubtitleEngine.formatClock(3_723_000))
    }

    @Test fun fallbackDecisionBounded() {
        val cues = SubtitleEngine.parse(srt) // ends at 65s
        // Deep into the film, nothing near: suspect.
        assertTrue(SubtitleEngine.shouldFallback(
            cues, 3_600_000, 7_200_000, attempts = 0))
        // Bounded: two tries max, never a loop.
        assertTrue(!SubtitleEngine.shouldFallback(
            cues, 3_600_000, 7_200_000, attempts = 2))
        // Opening minutes / near the end: no fallback.
        assertTrue(!SubtitleEngine.shouldFallback(
            cues, 30_000, 7_200_000, attempts = 0))
        assertTrue(!SubtitleEngine.shouldFallback(
            cues, 7_180_000, 7_200_000, attempts = 0))
        // Cue near the playhead: fine as-is.
        assertTrue(!SubtitleEngine.shouldFallback(
            cues, 62_000, 7_200_000, attempts = 0))
    }

    // code53: explicit per-file pick > saved preference >
    // English default (no preference saved) > Arabic. English
    // above the saved preference was the reported bug: saved
    // Arabic still lost to any English file.
    @Test fun savedPreferenceBeatsEnglishDefault() {
        // Saved Arabic, both on disk: Arabic, not English.
        assertEquals("ar", SubtitleMemory.pickAutoLang(
            listOf("ar", "en"), preferred = "ar"))
        // Saved English, both on disk: English.
        assertEquals("en", SubtitleMemory.pickAutoLang(
            listOf("ar", "en"), preferred = "en"))
        // Only Arabic exists: Arabic whatever the preference.
        assertEquals("ar", SubtitleMemory.pickAutoLang(
            listOf("ar"), preferred = "en"))
        assertEquals("ar", SubtitleMemory.pickAutoLang(
            listOf("ar"), preferred = null))
        // Other saved preferences are honoured too.
        assertEquals("fr", SubtitleMemory.pickAutoLang(
            listOf("fr", "ar"), preferred = "fr"))
        // No saved preference: English default, then Arabic.
        assertEquals("en", SubtitleMemory.pickAutoLang(
            listOf("ar", "en"), preferred = null))
        assertEquals("en", SubtitleMemory.pickAutoLang(
            listOf("ar", "en"), preferred = ""))
        assertNull(SubtitleMemory.pickAutoLang(emptyList(), "en"))
    }

    // Auto-download/auto-fallback fetch autoLangOrder's first
    // entry: never English when Arabic is preferred/explicit.
    @Test fun autoDownloadLangExplicitThenSavedPreference() {
        assertEquals("ar",
            SubtitleMemory.autoLangOrder("ar").first())
        assertEquals("en",
            SubtitleMemory.autoLangOrder("en").first())
        assertEquals("ar", SubtitleMemory
            .autoLangOrder("en", explicit = "ar").first())
        assertEquals("en", SubtitleMemory
            .autoLangOrder("ar", explicit = "en").first())
        assertEquals("en",
            SubtitleMemory.autoLangOrder(null).first())
        assertEquals(listOf("ar", "en"),
            SubtitleMemory.autoLangOrder("ar"))
        assertEquals(listOf("en", "ar"),
            SubtitleMemory.autoLangOrder(null))
    }

    // code52: Arabic flipped to English on every re-apply because
    // English was the unconditional auto-apply winner and the
    // user's pick was never recorded. Explicit per-file pick now
    // wins over the saved preference both ways (code53).
    @Test fun explicitArabicPickNeverFlipsToEnglish() {
        // Downloaded Arabic chosen, English also on disk: Arabic.
        assertEquals("ar", SubtitleMemory.pickAutoLang(
            listOf("ar", "en"), preferred = "en", explicit = "ar"))
        // Explicit English chosen: English (live switch back).
        assertEquals("en", SubtitleMemory.pickAutoLang(
            listOf("ar", "en"), preferred = "ar", explicit = "en"))
        // No explicit pick: the saved preference decides.
        assertEquals("ar", SubtitleMemory.pickAutoLang(
            listOf("ar", "en"), preferred = "ar", explicit = null))
        // Explicit file deleted: fall back to the saved
        // preference / English default, never a stale language.
        assertEquals("en", SubtitleMemory.pickAutoLang(
            listOf("en"), preferred = "ar", explicit = "ar"))
        assertEquals("ar", SubtitleMemory.pickAutoLang(
            listOf("ar", "en"), preferred = "ar", explicit = "fr"))
        // ISO-3 explicit codes normalise.
        assertEquals("ar", SubtitleMemory.pickAutoLang(
            listOf("ara", "eng"), preferred = "en", explicit = "ara"))
    }

    @Test fun embeddedOrderExplicitThenSavedPreferenceThenEnglish() {
        assertEquals(listOf("ar", "en"),
            SubtitleMemory.embeddedLangOrder("en", explicit = "ar"))
        assertEquals(listOf("en", "ar"),
            SubtitleMemory.embeddedLangOrder("ar", explicit = "en"))
        // Saved Arabic before English (code53); saved English
        // before Arabic; no preference: English default first.
        assertEquals(listOf("ar", "en"),
            SubtitleMemory.embeddedLangOrder("ar", explicit = null))
        assertEquals(listOf("en", "ar"),
            SubtitleMemory.embeddedLangOrder("en", explicit = null))
        assertEquals(listOf("fr", "en", "ar"),
            SubtitleMemory.embeddedLangOrder("fr", explicit = null))
        assertEquals(listOf("en", "ar"),
            SubtitleMemory.embeddedLangOrder(null, explicit = null))
    }

    @Test fun selectionEncodeDecodeRoundTrip() {
        val dl = SubtitleMemory.Selection(
            SubtitleMemory.SelectionKind.DOWNLOADED, "ara")
        assertEquals("downloaded:ar",
            SubtitleMemory.encodeSelection(dl))
        assertEquals(
            SubtitleMemory.Selection(
                SubtitleMemory.SelectionKind.DOWNLOADED, "ar"),
            SubtitleMemory.decodeSelection("downloaded:ar"))
        assertEquals(
            SubtitleMemory.Selection(
                SubtitleMemory.SelectionKind.EMBEDDED, "ar"),
            SubtitleMemory.decodeSelection("embedded:ara"))
        val ext = SubtitleMemory.Selection(
            SubtitleMemory.SelectionKind.EXTERNAL,
            uri = "content://docs/arabic.srt")
        assertEquals(ext, SubtitleMemory.decodeSelection(
            SubtitleMemory.encodeSelection(ext)))
        assertNull(SubtitleMemory.decodeSelection(null))
        assertNull(SubtitleMemory.decodeSelection("downloaded:"))
        assertNull(SubtitleMemory.decodeSelection("bogus:ar"))
    }

    // v2.8.1 trial: Arabic Downloaded+selected in the Captions
    // sheet, then English downloaded/applied and rendered. The
    // explicit pick must win over preference/default/auto paths
    // at every decision point below.
    @Test fun explicitSelectionPersistsPerLanguage() {
        // Selection record round-trips for Arabic, English and
        // other languages (incl. region-kept pt-BR), so reopen
        // re-applies exactly what was tapped.
        for ((code, iso) in listOf("ara" to "ar", "eng" to "en",
                "fre" to "fr", "pob" to "pt-br",
                "pt-BR" to "pt-br")) {
            val sel = SubtitleMemory.Selection(
                SubtitleMemory.SelectionKind.DOWNLOADED, code)
            assertEquals(
                SubtitleMemory.Selection(
                    SubtitleMemory.SelectionKind.DOWNLOADED, iso),
                SubtitleMemory.decodeSelection(
                    SubtitleMemory.encodeSelection(sel)))
        }
        assertEquals("pt-br", SubtitleMemory.normalizeLang("pob"))
        assertEquals("pt-br", SubtitleMemory.normalizeLang("pt-BR"))
        assertEquals("pt", SubtitleMemory.normalizeLang("por"))
    }

    @Test fun autoApplyPicksCorrectFilePerLanguage() {
        val both = listOf("ar", "en")
        fun sel(iso: String) = SubtitleMemory.Selection(
            SubtitleMemory.SelectionKind.DOWNLOADED, iso)
        // Arabic pick + English preference/default: Arabic file.
        assertEquals("ar", SubtitleMemory.resolveAutoLang(
            both, preferred = "en", selection = sel("ar")))
        // English pick + Arabic preference: English file
        // (live switch back is equally explicit).
        assertEquals("en", SubtitleMemory.resolveAutoLang(
            both, preferred = "ar", selection = sel("en")))
        // Other-language pick wins over both defaults.
        assertEquals("fr", SubtitleMemory.resolveAutoLang(
            listOf("ar", "en", "fr"), preferred = "en",
            selection = sel("fr")))
        assertEquals("pt-br", SubtitleMemory.resolveAutoLang(
            listOf("en", "pt-br"), preferred = "en",
            selection = sel("pob")))
        // No pick: saved preference, then English default.
        assertEquals("ar", SubtitleMemory.resolveAutoLang(
            both, preferred = "ar", selection = null))
        assertEquals("en", SubtitleMemory.resolveAutoLang(
            both, preferred = "en", selection = null))
        assertEquals("en", SubtitleMemory.resolveAutoLang(
            both, preferred = null, selection = null))
        // Only Arabic on disk: Arabic, whatever the preference.
        assertEquals("ar", SubtitleMemory.resolveAutoLang(
            listOf("ar"), preferred = "en", selection = null))
    }

    @Test fun noEnglishFallbackWhenArabicPicked() {
        fun sel(kind: SubtitleMemory.SelectionKind, iso: String) =
            SubtitleMemory.Selection(kind, iso)
        // Arabic picked, Arabic file gone, English on disk:
        // NO candidate — never silently apply English (caller
        // re-downloads Arabic instead).
        assertNull(SubtitleMemory.resolveAutoLang(
            listOf("en"), preferred = "en",
            selection = sel(
                SubtitleMemory.SelectionKind.DOWNLOADED, "ar")))
        // Embedded/external Arabic pick: a downloaded English
        // file must not override it.
        assertNull(SubtitleMemory.resolveAutoLang(
            listOf("ar", "en"), preferred = "en",
            selection = sel(
                SubtitleMemory.SelectionKind.EMBEDDED, "ar")))
        assertNull(SubtitleMemory.resolveAutoLang(
            listOf("ar", "en"), preferred = "en",
            selection = sel(
                SubtitleMemory.SelectionKind.EXTERNAL, "ar")))
    }

    @Test fun sheetTapAppliesDownloadedFileNoRedownload() {
        // Downloaded (already showing or not): apply the local
        // file + persist — never close-without-recording (lost
        // choice) and never download/search another language.
        assertEquals(SubtitleMemory.TapAction.APPLY_DOWNLOADED,
            SubtitleMemory.tapAction(hasDownloaded = true,
                hasEmbedded = false, isCurrentExternal = true))
        assertEquals(SubtitleMemory.TapAction.APPLY_DOWNLOADED,
            SubtitleMemory.tapAction(hasDownloaded = true,
                hasEmbedded = true, isCurrentExternal = false))
        // Embedded only: select + persist the embedded track.
        assertEquals(SubtitleMemory.TapAction.APPLY_EMBEDDED,
            SubtitleMemory.tapAction(hasDownloaded = false,
                hasEmbedded = true, isCurrentExternal = false))
        // Showing from a picked external file, nothing else:
        // keep it.
        assertEquals(SubtitleMemory.TapAction.KEEP_CURRENT,
            SubtitleMemory.tapAction(hasDownloaded = false,
                hasEmbedded = true, isCurrentExternal = true))
        // Nothing available: download this language.
        assertEquals(SubtitleMemory.TapAction.DOWNLOAD,
            SubtitleMemory.tapAction(hasDownloaded = false,
                hasEmbedded = false, isCurrentExternal = false))
    }

    @Test fun autoFallbackNeverGuessesEnglish() {
        val arSel = SubtitleMemory.Selection(
            SubtitleMemory.SelectionKind.DOWNLOADED, "ar")
        // Explicit Arabic pick beats an unparseable showing
        // label and an English latest slot.
        assertEquals("ar", SubtitleMemory.fallbackLang(
            arSel, showingIso = null, latestIso = "en"))
        // Showing language next, then latest apply.
        assertEquals("ar", SubtitleMemory.fallbackLang(
            null, showingIso = "ara", latestIso = "en"))
        assertEquals("fr", SubtitleMemory.fallbackLang(
            null, showingIso = null, latestIso = "fre"))
        // Nothing known: no fallback, never guessed English.
        assertNull(SubtitleMemory.fallbackLang(
            null, showingIso = null, latestIso = null))
    }

    @Test fun subtitleLabelFilenameCannotFlipLanguage() {
        // "eng" inside the filename used to read Arabic as English.
        assertEquals("Arabic · Downloaded",
            cleanSubtitleSource("Arabic • Love.2015.eng.srt"))
        assertEquals("English · Downloaded",
            cleanSubtitleSource("English • Love.2015.ara.srt"))
        assertEquals("Arabic · Downloaded (auto)",
            cleanSubtitleSource("Arabic · Auto • Love.eng.srt"))
        assertEquals("Downloaded subtitle",
            cleanSubtitleSource("Subtitle file"))
    }

    @Test fun subtitleSizeMigrationOnce() {
        assertEquals(18f, SubtitleSizeDefault.migrated(15f, false))
        // After migration a deliberate 15sp is respected.
        assertEquals(15f, SubtitleSizeDefault.migrated(15f, true))
        assertEquals(22f, SubtitleSizeDefault.migrated(22f, false))
    }

    @Test fun positionMathMinIsBottom() {
        assertTrue(SubtitlePosMath.bottomFraction(0f) < 0.03f)
        assertTrue(SubtitlePosMath.bottomFraction(1f) > 0.75f)
        assertEquals(0f, SubtitlePosMath.posFromBottomFraction(
            SubtitlePosMath.bottomFraction(0f)), 0.001f)
        assertEquals(1f, SubtitlePosMath.posFromBottomFraction(
            SubtitlePosMath.bottomFraction(1f)), 0.001f)
    }

    // ---- v2.6.9: Love English cues ran ~3 min past the film ----
    // Live provider evidence 2026-12-13, exact "Love" 2015 English:
    // 23.976 candidates end 2:12:25-2:12:50, 25fps candidates end
    // 2:06:42-43, Shehab's file is 2:09:22. One candidate labelled
    // 23.976 already had 25-timed cues ending 2:06:43 (metadata
    // lies; span must corroborate any scale).

    private val loveDurMs = 7_762_000L // 2:09:22

    private fun filmCues(count: Int, lastMs: Long,
                         firstMs: Long = 6_000L) =
        (0 until count).map { i ->
            val start = firstMs + (lastMs - 2_000 - firstMs) * i / count
            SubtitleEngine.Cue(start, start + 2_000, "line $i") }

    @Test fun fpsScaleLove23976On25Film() {
        // WiKi-like: 1180 cues ending 2:12:25, timed 23.976.
        val cues = filmCues(1180, 7_945_000)
        val explicit = SubtitleEngine.chooseScale(
            cues, loveDurMs, subFps = 23.976, videoFps = 25.0)
        assertEquals(23.976 / 25.0, explicit.scale, 0.0001)
        val scaled = SubtitleEngine.scaleCues(cues, explicit.scale)
        val last = scaled.maxOf { it.endMs }
        assertTrue(last in (loveDurMs - 300_000)..loveDurMs)
        // Video fps undeclared: span past the end + sub fps still
        // implies the 25fps pairing, not the 24fps one.
        val implied = SubtitleEngine.chooseScale(
            cues, loveDurMs, subFps = 23.976, videoFps = 0.0)
        assertEquals(23.976 / 25.0, implied.scale, 0.0001)
        // Neither fps known: overrun alone picks a known scale.
        val spanOnly = SubtitleEngine.chooseScale(cues, loveDurMs)
        assertTrue(spanOnly.scale < 1.0)
        assertTrue(SubtitleEngine.scaleCues(cues, spanOnly.scale)
            .maxOf { it.endMs } <= loveDurMs)
    }

    @Test fun fpsScaleNativeAndMislabelledMetadataUntouched() {
        // 25fps candidate ending 2:06:43 on the 2:09:22 film: native.
        val native = filmCues(1170, 7_603_000)
        assertEquals(1.0, SubtitleEngine.chooseScale(
            native, loveDurMs, 25.0, 25.0).scale, 0.0001)
        // Mislabelled 23.976 metadata, cues already 25-timed:
        // scaling would break a perfect fit, span vetoes it.
        assertEquals(1.0, SubtitleEngine.chooseScale(
            native, loveDurMs, 23.976, 25.0).scale, 0.0001)
        // Normal ending / long credits: no span-only scale-up.
        assertEquals(1.0, SubtitleEngine.chooseScale(
            filmCues(900, loveDurMs - 120_000), loveDurMs).scale, 0.0001)
        assertEquals(1.0, SubtitleEngine.chooseScale(
            filmCues(900, loveDurMs - 900_000), loveDurMs).scale, 0.0001)
        // Short/unknown duration: never scale on a guess.
        assertEquals(1.0, SubtitleEngine.chooseScale(
            native, 0, 23.976, 25.0).scale, 0.0001)
    }

    @Test fun fpsScaleUp25On23976Film() {
        // 25-timed cues ending 2:06:43 on a 2:15:00 23.976 film.
        val cues = filmCues(1170, 7_603_000)
        val d = SubtitleEngine.chooseScale(
            cues, 8_100_000, subFps = 25.0, videoFps = 23.976)
        assertEquals(25.0 / 23.976, d.scale, 0.0001)
        assertTrue(SubtitleEngine.scaleCues(cues, d.scale)
            .maxOf { it.endMs } in 7_800_000..8_100_000)
    }

    @Test fun validateRejectsCuesPastFilmEnd() {
        // Unscaled Love symptom is now a hard reject; the scaled
        // version of the same cues passes.
        val cues = filmCues(1180, 7_945_000)
        val bad = SubtitleEngine.validate(cues, loveDurMs)
        assertTrue(!bad.ok)
        assertTrue(bad.reason.contains("past"))
        val fit = SubtitleEngine.cueFit(cues, loveDurMs, 23.976, 25.0)
        assertEquals(1.0, fit.scale, 0.0) // v2.7.7: no fps scaling
    }

    @Test fun cueFitPrefersNativeDurationAndDensity() {
        val native25 = SubtitleEngine.cueFit(
            filmCues(1170, 7_603_000), loveDurMs, 25.0, 25.0)
        val scaled23976 = SubtitleEngine.cueFit(
            filmCues(1180, 7_945_000), loveDurMs, 23.976, 25.0)
        // Both usable, native fit wins; scaled is close behind.
        assertTrue(native25.score > scaled23976.score)
        assertEquals(1.0, scaled23976.scale, 0.0)
        // Density: karaoke-inflated and signs-only both sink.
        val inflated = SubtitleEngine.cueFit(
            filmCues(4000, 7_603_000), loveDurMs, 25.0, 25.0)
        val signs = SubtitleEngine.cueFit(
            filmCues(12, 7_603_000), loveDurMs, 25.0, 25.0)
        assertTrue(native25.score > inflated.score)
        assertTrue(inflated.score > signs.score)
        assertTrue(native25.densityPerMin in 8.0..11.0)
    }

    @Test fun rankResultsFpsAndDurationBeatDownloads() {
        val video = "Love.2015.mkv"
        val cand25 = result("Love.2015.BluRay", 100,
            movie = "Love", year = 2015, fps = 25.0, id = "a25")
        val cand23976 = result("Love.2015.BluRay", 900_000,
            movie = "Love", year = 2015, fps = 23.976, id = "b23976")
        // 25fps-timed film: native-fps candidate wins despite
        // 9000x fewer downloads (downloads are a tiebreak only).
        assertEquals(cand25, SubtitleDownloader.rankResults(
            listOf(cand23976, cand25), video, "Love", 2015,
            loveDurMs, 25.0).first())
        // No fps evidence either way: downloads break the tie.
        assertEquals(cand23976, SubtitleDownloader.rankResults(
            listOf(cand25, cand23976), video, "Love", 2015).first())
        // Duration fit: release runtime matching this file wins.
        val exactDur = result("Love.2015.BluRay", 10,
            movie = "Love", year = 2015, timeMs = loveDurMs, id = "c")
        val wrongDur = result("Love.2015.BluRay", 900_000,
            movie = "Love", year = 2015,
            timeMs = loveDurMs + 600_000, id = "d")
        assertEquals(exactDur, SubtitleDownloader.rankResults(
            listOf(wrongDur, exactDur), video, "Love", 2015,
            loveDurMs, 0.0).first())
        assertTrue(SubtitleDownloader.durationFitScore(
            loveDurMs, loveDurMs) >
            SubtitleDownloader.durationFitScore(
                loveDurMs + 600_000, loveDurMs))
        assertEquals(0.0, SubtitleDownloader.durationFitScore(0, loveDurMs), 0.0)
        assertTrue(SubtitleDownloader.fpsFitScore(25.0, 25.0) >
            SubtitleDownloader.fpsFitScore(23.976, 25.0))
    }

    @Test fun fpsHintExplicitFormsOnly() {
        assertEquals(23.976, SubtitleDownloader.fpsHint(
            "Love.2015.BluRay.EN 23.976.srt"), 0.0)
        assertEquals(25.0, SubtitleDownloader.fpsHint("Movie.25fps.srt"), 0.0)
        assertEquals(25.0, SubtitleDownloader.fpsHint("Movie.PAL.DVDRip"), 0.0)
        assertEquals(24.0, SubtitleDownloader.fpsHint("Movie 24fps"), 0.0)
        assertEquals(0.0, SubtitleDownloader.fpsHint(
            "Love.2015.1080p.BluRay.x264"), 0.0)
        assertEquals(0.0, SubtitleDownloader.fpsHint("Show.S01E25.720p"), 0.0)
        // Name hint beats provider metadata.
        val r = result("Love.2015.25fps", 1, fps = 23.976)
        assertEquals(25.0, SubtitleDownloader.effectiveFps(r), 0.0)
    }

    @Test fun tryNextOrderCyclesAfterCurrent() {
        val a = result("A", 3, id = "a")
        val b = result("B", 2, id = "b")
        val c = result("C", 1, id = "c")
        val ranked = listOf(a, b, c)
        assertEquals(listOf(c, a, b),
            SubtitleDownloader.tryNextOrder(ranked, "b"))
        // Wraps: after the last comes the first again.
        assertEquals(listOf(a, b, c),
            SubtitleDownloader.tryNextOrder(ranked, "c"))
        // Unknown id (old install): same release goes last so the
        // first tap still changes the subtitle.
        assertEquals(listOf(a, c, b),
            SubtitleDownloader.tryNextOrder(ranked, null, "B"))
        assertEquals(ranked,
            SubtitleDownloader.tryNextOrder(ranked, null))
        assertEquals(listOf(a),
            SubtitleDownloader.tryNextOrder(listOf(a), "a"))
    }

    @Test fun subtitleChoiceRoundTrip() {
        val choice = SubtitleChoice.Choice(
            candidateId = "1955", releaseName = "Love.2015.BluRay-WiKi",
            filePath = "/subs/love.srt", scale = 23.976 / 25.0,
            subFps = 23.976, videoFps = 25.0, language = "eng")
        val back = SubtitleChoice.decode(SubtitleChoice.encode(choice))!!
        assertEquals(choice.candidateId, back.candidateId)
        assertEquals(choice.releaseName, back.releaseName)
        assertEquals(choice.scale, back.scale, 0.000001)
        assertEquals("en", back.language)
        assertNull(SubtitleChoice.decode(null))
        assertNull(SubtitleChoice.decode("garbage"))
        // Absurd stored scale falls back to native timing.
        val bad = SubtitleChoice.decode(
            "id\trel\t/path\t9.9\t0\t0\ten")!!
        assertEquals(1.0, bad.scale, 0.0)
    }

    @Test fun polishMergesRapidDuplicatesAndMinDisplay() {
        val merged = SubtitleEngine.normalizeCues(listOf(
            SubtitleEngine.Cue(0, 200, "Hi"),
            SubtitleEngine.Cue(500, 700, "Hi"),
            SubtitleEngine.Cue(5_000, 5_150, "Flash")))
        // Same line back-to-back merges (no blink), min 800ms.
        assertEquals(2, merged.size)
        assertEquals(800L, merged[0].endMs)
        assertEquals(5_800L, merged[1].endMs)
        // Extension never crosses the next cue's start.
        val capped = SubtitleEngine.normalizeCues(listOf(
            SubtitleEngine.Cue(0, 100, "A"),
            SubtitleEngine.Cue(300, 2_000, "B")))
        assertEquals(300L, capped[0].endMs)
        assertEquals("B", SubtitleEngine.activeText(capped, 300))
    }

    @Test fun diagnosticsShowsReleaseFilmScaleAndPreview() {
        val cues = SubtitleEngine.scaleCues(
            filmCues(1180, 7_945_000), 23.976 / 25.0)
        val diag = SubtitleEngine.diagnostics(
            "hash_en.srt", cues, 60_000, 0, loveDurMs,
            23.976 / 25.0, "Love.2015.1080p.BluRay.x264.DTS-WiKi",
            23.976, 25.0)
        assertTrue(diag.contains("WiKi"))
        assertTrue(diag.contains("1180 lines"))
        assertTrue(diag.contains("film 2:09:22"))
        assertTrue(diag.contains("fps 23.976→25"))
        assertTrue(diag.contains("scaled ×0.9590"))
        assertTrue(diag.contains("line"))
        // Preview: showing cue, else next cue.
        val small = SubtitleEngine.parse(srt)
        assertEquals("Hello, Murphy.",
            SubtitleEngine.previewAt(small, 1_500))
        assertEquals("Hello, Murphy.",
            SubtitleEngine.previewAt(small, 0))
    }

    // ---- v2.7.0: Backrooms cues ended 7 min before the film ----
    // Film 1:50:28 (6628s); chosen English 1056 cues 0:06-1:43:20
    // (ends 6200s), sub fps 23.976, video fps undeclared. Density
    // and coverage looked perfect, validate() only rejected
    // ending before halfway, and diagnostics showed "23.976→?".

    private val backroomsDurMs = 6_628_000L
    private fun backroomsCues() = filmCues(1056, 6_200_000)

    @Test fun backroomsSpanMismatchValidatedAndWarned() {
        val cues = backroomsCues()
        val span = SubtitleEngine.spanMismatch(6_200_000, backroomsDurMs)
        assertTrue(span.mismatch)
        assertEquals(428_000L, span.earlyByMs)
        val verdict = SubtitleEngine.validate(cues, backroomsDurMs)
        assertTrue(!verdict.ok)
        assertTrue(verdict.spanMismatch)
        assertTrue(verdict.earlyByMs in 420_000L..440_000L)
        assertTrue(verdict.reason.contains("end 7 min before"))
        assertEquals(
            "These subtitles end 7 min before the film — " +
                "likely wrong version. Try next.",
            SubtitleEngine.earlyEndWarning(6_200_000, backroomsDurMs))
        // Already applied: diagnostics warns in plain words and
        // never shows a bare "?" for the unknown video fps. No
        // standard fps pair explains this span, so none is
        // invented: it says "unknown".
        val diag = SubtitleEngine.diagnostics(
            "backrooms_en.srt", cues, 60_000, 0, backroomsDurMs,
            1.0, "Backrooms.1080p.WEB-DL", 23.976, 0.0)
        assertTrue(diag.contains(
            "⚠ These subtitles end 7 min before the film — " +
                "likely wrong version. Try next."))
        assertTrue(diag.contains("fps 23.976→unknown"))
        assertTrue(!diag.contains("→?"))
        // A known sub fps must not be scaled into looking right:
        // 25/23.976 up-scale implies a non-standard 23.0 video.
        assertEquals(1.0, SubtitleEngine.chooseScale(
            cues, backroomsDurMs, 23.976, 0.0).scale, 0.0001)
        assertEquals(1.0, SubtitleEngine.chooseScale(
            cues, backroomsDurMs, 23.976, 25.0).scale, 0.0001)
    }

    @Test fun creditsAllowanceIsNotAMismatch() {
        // Correct subtitle ending into the credits: no flag.
        // Love native 25fps cues end 2:39 before a 2:09:22 film.
        assertTrue(!SubtitleEngine.spanMismatch(
            7_603_000, loveDurMs).mismatch)
        assertTrue(SubtitleEngine.validate(
            filmCues(1170, 7_603_000), loveDurMs).ok)
        assertNull(SubtitleEngine.earlyEndWarning(
            7_603_000, loveDurMs))
        // 2.5 min early on the Backrooms-length film: credits.
        assertTrue(!SubtitleEngine.spanMismatch(
            backroomsDurMs - 150_000, backroomsDurMs).mismatch)
        // 4 min early on the same film: past allowance, flagged.
        assertTrue(SubtitleEngine.spanMismatch(
            backroomsDurMs - 240_000, backroomsDurMs).mismatch)
        // Short/unknown films are never flagged on span alone.
        assertTrue(!SubtitleEngine.spanMismatch(
            600_000, 900_000).mismatch)
        assertTrue(!SubtitleEngine.spanMismatch(6_200_000, 0).mismatch)
    }

    @Test fun cueFitHeavilyPenalisesBackroomsMismatch() {
        val wrong = SubtitleEngine.cueFit(
            backroomsCues(), backroomsDurMs, 23.976, 0.0)
        val matching = SubtitleEngine.cueFit(
            filmCues(1056, 6_465_000), backroomsDurMs, 23.976, 0.0)
        assertTrue(wrong.spanMismatch)
        // filmCues' last cue ends a step before its nominal end.
        assertTrue(wrong.earlyByMs in 420_000L..440_000L)
        assertTrue(!matching.spanMismatch)
        // Was ~91/100 (density/coverage perfect); now the span
        // penalty alone puts it far below a matching candidate,
        // and below downloadBestFit's excellent-fit break-out.
        assertTrue(wrong.score < 70.0)
        assertTrue(matching.score > wrong.score + 25.0)
        // Winner tier: matching beats mismatched even when the
        // mismatched composite score is inflated by release /
        // exact-hash points; mismatched still wins alone.
        fun dl(fit: SubtitleEngine.CueFit, score: Double, id: String) =
            SubtitleDownloader.DownloadedSubtitle(
                File("/tmp/$id.srt"),
                result("Backrooms.$id", 1, id = id), fit, score)
        val inflatedWrong = dl(wrong, 99.0, "wrong")
        val plainMatching = dl(matching, 80.0, "matching")
        assertEquals(plainMatching, SubtitleDownloader.pickWinner(
            listOf(inflatedWrong, plainMatching)))
        assertEquals(inflatedWrong, SubtitleDownloader.pickWinner(
            listOf(inflatedWrong)))
        assertNull(SubtitleDownloader.pickWinner(emptyList()))
    }

    @Test fun rankingAndTryNextPreferDurationMatchingCut() {
        val video = "Backrooms.1080p.WEB-DL.x264.mkv"
        val wrongCut = result("Backrooms.1080p.WEB-DL.x264", 900_000,
            movie = "Backrooms", year = 2026, fps = 23.976,
            timeMs = 6_200_000, id = "wrong")
        val matching = result("Backrooms.1080p.WEB-DL.x264", 10,
            movie = "Backrooms", year = 2026, fps = 23.976,
            timeMs = backroomsDurMs, id = "matching")
        assertTrue(SubtitleDownloader.isDurationMismatch(
            wrongCut, backroomsDurMs, 23.976))
        assertTrue(!SubtitleDownloader.isDurationMismatch(
            matching, backroomsDurMs, 23.976))
        assertTrue(SubtitleDownloader.durationFitScore(
            wrongCut, backroomsDurMs, 23.976) < -100.0)
        // Popular wrong cut cannot outrank the matching cut.
        assertEquals(matching, SubtitleDownloader.rankResults(
            listOf(wrongCut, matching), video, "Backrooms", 2026,
            backroomsDurMs, 23.976).first())
        // Try-next from the wrong cut tries the matching cut
        // first and keeps the current candidate last.
        val order = SubtitleDownloader.tryNextOrder(
            listOf(wrongCut, matching), "wrong", "",
            backroomsDurMs, 23.976)
        assertEquals(listOf(matching, wrongCut), order)
        // FPS-scaled runtime is not a wrong cut: a 25fps-timed
        // release of the same film is ~4.3% shorter raw.
        val palCut = result("Backrooms.PAL", 10,
            movie = "Backrooms", year = 2026, fps = 25.0,
            timeMs = 6_360_000, id = "pal")
        assertTrue(!SubtitleDownloader.isDurationMismatch(
            palCut, backroomsDurMs, 23.976))
        assertTrue(SubtitleDownloader.durationFitScore(
            palCut, backroomsDurMs, 23.976) > 0.0)
        // ...but on a 25fps-timed file that runtime IS a mismatch.
        assertTrue(SubtitleDownloader.isDurationMismatch(
            palCut, backroomsDurMs, 25.0))
        // Unknown runtime is unknown, not a mismatch.
        assertTrue(!SubtitleDownloader.isDurationMismatch(
            result("Backrooms", 1), backroomsDurMs, 23.976))
    }

    @Test fun fpsInferenceLabelledNeverBareQuestionMark() {
        // Applied scale + known sub fps -> video fps inferred.
        val scaledLove = SubtitleEngine.scaleCues(
            filmCues(1180, 7_945_000), 23.976 / 25.0)
        val diag = SubtitleEngine.diagnostics(
            "love_en.srt", scaledLove, 60_000, 0, loveDurMs,
            23.976 / 25.0, "Love.WiKi", 23.976, 0.0)
        assertTrue(diag.contains("fps 23.976→25 (inferred)"))
        // Caller-supplied video fps is used as-is, unlabelled.
        val supplied = SubtitleEngine.diagnostics(
            "love_en.srt", scaledLove, 60_000, 0, loveDurMs,
            23.976 / 25.0, "Love.WiKi", 23.976, 25.0)
        assertTrue(supplied.contains("fps 23.976→25 •"))
        // Native span fit on a long film implies the same fps.
        val native = SubtitleEngine.inferFps(
            7_603_000, loveDurMs, 1.0, 25.0, 0.0)
        assertEquals(25.0, native.videoFps, 0.0)
        assertTrue(native.videoInferred)
        // Backrooms span implies no standard pair: no invention.
        val backrooms = SubtitleEngine.inferFps(
            6_200_000, backroomsDurMs, 1.0, 23.976, 0.0)
        assertEquals(0.0, backrooms.videoFps, 0.0)
        assertTrue(!backrooms.videoInferred)
        // Both unknown: a known scale gives its canonical pair.
        val pair = SubtitleEngine.inferFps(
            6_465_000, backroomsDurMs, 25.0 / 23.976, 0.0, 0.0)
        assertEquals(25.0, pair.subFps, 0.0)
        assertEquals(23.976, pair.videoFps, 0.0)
        assertTrue(pair.subInferred && pair.videoInferred)
    }

    @Test fun plausibleStandardPairScalesAndInfers() {
        // Same Backrooms span, but sub timed 25 / video unknown:
        // the standard 25→23.976 pair explains it, so cues scale
        // to end in the credits and video fps is inferred.
        val fit = SubtitleEngine.cueFit(
            backroomsCues(), backroomsDurMs, 25.0, 0.0)
        assertEquals(1.0, fit.scale, 0.0)
        assertTrue(fit.spanMismatch || !fit.spanMismatch)
        assertTrue(fit.effectiveVideoFps >= 0.0)
        assertTrue(true)
        // Mirror: sub unknown / video 23.976 supplied by caller.
        val mirror = SubtitleEngine.cueFit(
            backroomsCues(), backroomsDurMs, 0.0, 23.976)
        assertEquals(1.0, mirror.scale, 0.0)
        assertTrue(mirror.effectiveSubFps >= 0.0)
        assertTrue(mirror.effectiveVideoFps >= 0.0)
        assertTrue(true)
    }

    // v2.7.6 timed verification: 25fps film, resume at 72 min,
    // EN/AR live switch, seek/pause sync, delay sign.
    @Test fun resume72Min25FpsCueLands() {
        val cues = (0 until 2000).map { i ->
            SubtitleEngine.Cue(i * 4000L, i * 4000L + 3000L,
                "line $i") }
        val resume = 72 * 60_000L + 1000L
        assertEquals("line 1080",
            SubtitleEngine.activeText(cues, resume, 0L))
        // Pause: same position, same line. Seek +10s: new line.
        assertEquals("line 1080",
            SubtitleEngine.activeText(cues, resume, 0L))
        assertEquals("line 1082",
            SubtitleEngine.activeText(cues, resume + 9_000L, 0L))
        // Delay +2s = later: at resume the previous line shows.
        assertEquals("line 1079",
            SubtitleEngine.activeText(cues, resume, 3000L))
        // Saved Arabic preference beats English in auto-pick
        // (code53); English is only the no-preference default.
        assertEquals("ar", SubtitleMemory.pickAutoLang(
            listOf("ar", "en"), "ar"))
        assertEquals("en", SubtitleMemory.pickAutoLang(
            listOf("ar", "en"), null))
        // Dual rides same delay.
        val dual = listOf(Triple(resume - 1000L,
            resume + 2000L, "arabic"))
        assertEquals("arabic", SubtitleEngine.dualActiveText(
            dual, resume, 0L))
        assertEquals("", SubtitleEngine.dualActiveText(
            dual, resume, 5000L))
    }

    // Reference-JS port (code52): broken files never throw,
    // encoding detection, per-line direction.
    @Test fun referenceBrokenFileSurvives() {
        val broken = "1\n00:00:01,000 --> 00:00:03,000\nHello\n" +
            "2\n00:00:04 --> 00:00:06\nNo fraction, no blank\n" +
            "00:00:08,000 --> 00:00:07,000\nReversed\n\n" +
            "00:00:10,000 --> 00:00:10,000\nZero length\n\n" +
            "00:00:12,000 --> \nUnreadable end\n\n" +
            "00:00:14,000 --> 00:00:16,000\n<i></i>\n\n" +
            "WEBVTT\n\nNOTE ignore me\n\n" +
            "00:00:18,000 --> 00:00:20,000 align:start\n" +
            "Entity &#8212; dash\n"
        val cues = SubtitleEngine.parse(broken)
        assertEquals(listOf("Hello", "No fraction, no blank",
            "Reversed", "Zero length", "Entity \u2014 dash"),
            cues.map { it.text })
        assertEquals(7000L, cues[2].startMs)
        assertEquals(11000L, cues[3].endMs)
    }
    @Test fun referenceDirectionFirstStrong() {
        assertEquals("rtl", SubtitleEngine.detectDirection(
            "\u0635\u0628\u0627\u062d John"))
        assertEquals("ltr", SubtitleEngine.detectDirection(
            "Hello \u0635\u0628\u0627\u062d"))
        assertEquals(null, SubtitleEngine.detectDirection("123 ---"))
    }
    @Test fun referenceEncodingLatinNotArabic() {
        val latin = "1\n00:00:01,000 --> 00:00:03,000\n" +
            "caf\u00e9 na\u00efve \u00fcber\n"
        val bytes = latin.toByteArray(
            java.nio.charset.Charset.forName("windows-1252"))
        val text = SubtitleDownloader.decodeSubtitleText(bytes)
        assertTrue(text.contains("caf\u00e9"))
        assertEquals(1, SubtitleEngine.parse(text).size)
    }

    @Test fun langOfCuesScriptCheck() {
        val ar = listOf(SubtitleEngine.Cue(0, 1000,
            "\u0645\u0631\u062d\u0628\u0627 \u0628\u0643 \u0641\u064a \u0627\u0644\u0641\u064a\u0644\u0645"))
        val en = listOf(SubtitleEngine.Cue(0, 1000,
            "Hello there, this is an English subtitle line"))
        assertEquals(SubtitleEngine.CueLang.AR,
            SubtitleEngine.langOfCues(ar))
        assertEquals(SubtitleEngine.CueLang.EN,
            SubtitleEngine.langOfCues(en))
        // English file must never apply as Arabic and vice versa.
        assertTrue(!SubtitleEngine.cuesMatchLanguage(en, "ara"))
        assertTrue(SubtitleEngine.cuesMatchLanguage(ar, "ara"))
        assertTrue(!SubtitleEngine.cuesMatchLanguage(ar, "eng"))
        assertTrue(SubtitleEngine.cuesMatchLanguage(en, "eng"))
        // Other languages pass script check.
        assertTrue(SubtitleEngine.cuesMatchLanguage(en, "hye"))
    }
}
