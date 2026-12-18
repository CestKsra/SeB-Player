package com.ksra.sebplayer

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** One downloadable subtitle from OpenSubtitles (legacy REST search). */
data class SubtitleResult(
    val id: String,
    val releaseName: String,
    val fileName: String,
    val downloads: Int,
    val rating: Double,
    val downloadLink: String,
    val languageId: String,
    val format: String,
    /** True when matched by exact file hash — best possible sync. */
    val exactSync: Boolean = false,
    /** Server's own movie title/year for this subtitle (MovieName /
     *  MovieYear). A full-text "Love 2015" search returns mostly
     *  OTHER films (Accidental Love, Love the Coopers, TV episodes);
     *  ranking must see this or release-token overlap alone picks a
     *  wrong film whose cues pass validation (v2.6.8 evidence). */
    val movieName: String = "",
    val movieYear: Int = 0,
    /** Hearing-impaired track (sound descriptions mixed in). */
    val hearingImpaired: Boolean = false,
    /** Provider MovieFPS: frame rate of the release this subtitle
     *  was timed for (0 = unknown). Discarding it was the Love
     *  v2.6.8 root cause: 23.976-timed English cues were applied
     *  unscaled to a 25fps-timed 2:09:22 file and ran ~3 min past
     *  the end, drifting further from the dialogue every minute. */
    val movieFps: Double = 0.0,
    /** Provider MovieTimeMS: runtime of that release (0 = unknown;
     *  often 0 in practice, so cue-span fit after download is the
     *  real duration signal — see SubtitleEngine.cueFit). */
    val movieTimeMs: Long = 0L
)

/** User-facing subtitle error; message is safe to show as-is. */
class SubtitleException(message: String) : Exception(message)

/** Title/year/episode parsed out of a release filename or a clean title. */
data class ParsedVideoTitle(
    val title: String,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null
) {
    fun describe(): String = buildString {
        append(title.ifBlank { "this video" })
        if (year != null) append(" ($year)")
        if (season != null && episode != null)
            append(" S%02dE%02d".format(season, episode))
    }
}

/**
 * Remembers downloaded subtitle files per video AND per language,
 * so each can be auto-applied / re-selected without re-downloading.
 * Keys are SHA-256 of the media id (same approach as SubDelay),
 * values are absolute paths under filesDir/subtitles.
 */
object SubtitleMemory {
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("sebplayer_downloaded_subs", Context.MODE_PRIVATE)

    // Pure key/value logic (unit-tested without Android).
    // Legacy/latest slot: "<sha>" -> "path" or "path\nlanguageId".
    // Per-language slot:   "<sha>:lang:en" -> same value shape.
    // Before v2.6.7 there was ONLY the legacy slot, so downloading
    // English overwrote the Arabic entry and its row flipped back
    // to "Download" (Love bug). Per-language slots keep every
    // downloaded language; the legacy slot stays as "latest" for
    // auto-apply and old installs.
    private val iso3to2 = mapOf(
        "eng" to "en", "ara" to "ar", "fre" to "fr", "fra" to "fr",
        "ger" to "de", "deu" to "de", "spa" to "es", "ita" to "it",
        "por" to "pt", "rus" to "ru", "hin" to "hi", "urd" to "ur",
        "tur" to "tr", "per" to "fa", "fas" to "fa", "chi" to "zh",
        "zho" to "zh", "jpn" to "ja", "kor" to "ko", "dut" to "nl",
        "nld" to "nl", "pol" to "pl", "swe" to "sv", "dan" to "da",
        "nor" to "no", "fin" to "fi", "cze" to "cs", "ces" to "cs",
        "gre" to "el", "ell" to "el", "heb" to "he", "ind" to "id",
        "vie" to "vi", "tha" to "th", "ukr" to "uk", "ron" to "ro",
        "rum" to "ro", "hun" to "hu", "bul" to "bg", "hrv" to "hr",
        "srp" to "sr", "ben" to "bn", "tam" to "ta", "tel" to "te")

    /** "eng"/"EN"/"en-US" -> "en"; blank/unknown -> null.
     *  Brazilian Portuguese keeps its region ("pob"/"pt-BR" ->
     *  "pt-br"): collapsing it to "pt" made the saved selection
     *  ("pt") never match the downloaded slot ("pob"), so that
     *  explicit pick fell back to another language on reopen. */
    fun normalizeLang(code: String?): String? {
        val raw = code?.trim()?.lowercase()
            ?.takeIf { it.isNotBlank() } ?: return null
        if (raw == "pob" || raw.startsWith("pt-br") ||
            raw.startsWith("pt_br")) return "pt-br"
        val c = raw.substringBefore('-').substringBefore('_')
            .takeIf { it.isNotBlank() } ?: return null
        return iso3to2[c] ?: c.takeIf { it.length in 2..3 }
    }

    fun keyFor(mediaHash: String, languageId: String?): String {
        val lang = normalizeLang(languageId)
        return if (lang == null) mediaHash else "$mediaHash:lang:$lang"
    }

    fun encode(path: String, languageId: String?): String {
        val lang = normalizeLang(languageId)
        return if (lang == null) path else path + "\n" + lang
    }

    fun decodePath(stored: String?): String? =
        stored?.substringBefore('\n')?.trim()?.takeIf { it.isNotBlank() }

    fun decodeLang(stored: String?): String? =
        normalizeLang(stored?.substringAfter('\n', ""))

    private fun fileOf(stored: String?): File? =
        decodePath(stored)?.let { File(it) }
            ?.takeIf { it.isFile && it.length() > 0 }

    /** Latest downloaded subtitle for this video (any language). */
    fun get(ctx: Context, mediaId: String): File? =
        fileOf(prefs(ctx).getString(SecureStore.sha256Hex(mediaId), null))

    /**
     * Downloaded subtitle for one language, or null. Reads the
     * ONE authoritative map ([downloaded]) so the Captions sheet
     * and auto-apply can never disagree about whether Arabic is
     * on disk (they used to: the sheet kept its own by-language
     * index + disk scan, auto-apply only saw these slots, and a
     * file the sheet showed as "Arabic · Downloaded" was
     * invisible on reopen, so English/default took over).
     */
    fun getForLanguage(ctx: Context, mediaId: String,
                       languageId: String?): File? {
        val lang = normalizeLang(languageId) ?: return null
        return downloaded(ctx, mediaId)[lang]
    }

    fun hasLanguage(ctx: Context, mediaId: String,
                    languageId: String?): Boolean =
        getForLanguage(ctx, mediaId, languageId) != null

    /**
     * One-time migration of the old parallel downloaded-state
     * systems into the per-language slots: the Captions sheet's
     * by-language index prefs, the legacy "latest" slot, and
     * subtitle files on disk ("<hash16>_<lang>_…") from before
     * per-language slots existed. Runs once per video (flag in
     * prefs); afterwards [downloaded] is slots-only and a
     * forgotten language cannot resurrect from disk/index.
     * Priority on conflict: index < legacy < newest disk file <
     * existing per-language slot (never overwritten here).
     */
    private fun migrateLegacy(ctx: Context, hash: String) {
        val prefs = prefs(ctx)
        if (prefs.getBoolean("$hash:migrated", false)) return
        val recovered = LinkedHashMap<String, File>()
        runCatching {
            val idx = ctx.getSharedPreferences(
                "sebplayer_downloaded_subs_by_lang",
                Context.MODE_PRIVATE)
            val idxEdit = idx.edit()
            idx.all.forEach { (k, v) ->
                if (k.startsWith("$hash:") && v is String) {
                    normalizeLang(k.removePrefix("$hash:"))
                        ?.let { lang ->
                            fileOf(v)?.let { recovered[lang] = it } }
                    idxEdit.remove(k)
                }
            }
            idxEdit.apply()
        }
        val legacy = prefs.getString(hash, null)
        decodeLang(legacy)?.let { lang ->
            fileOf(legacy)?.let { recovered[lang] = it } }
        runCatching {
            val prefix = hash.take(16) + "_"
            val disk = LinkedHashMap<String, File>()
            File(ctx.filesDir, "subtitles").listFiles()
                ?.filter { it.isFile && it.length() > 0 &&
                    it.name.startsWith(prefix) }
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { f ->
                    val lang = normalizeLang(
                        f.name.removePrefix(prefix)
                            .substringBefore('_'))
                    if (lang != null && lang !in disk) disk[lang] = f
                }
            recovered.putAll(disk)
        }
        val edit = prefs.edit()
        recovered.forEach { (lang, file) ->
            if (prefs.getString(keyFor(hash, lang), null) == null)
                edit.putString(keyFor(hash, lang),
                    encode(file.absolutePath, lang))
        }
        edit.putBoolean("$hash:migrated", true).apply()
    }

    /** Every downloaded language for this video: iso -> file.
     *  THE single source for sheet rows, dedupe and auto-apply. */
    fun downloaded(ctx: Context, mediaId: String): Map<String, File> {
        val hash = SecureStore.sha256Hex(mediaId)
        migrateLegacy(ctx, hash)
        val out = LinkedHashMap<String, File>()
        // Legacy first so a per-language slot wins on conflict.
        val legacy = prefs(ctx).getString(hash, null)
        decodeLang(legacy)?.let { lang ->
            fileOf(legacy)?.let { out[lang] = it } }
        val prefix = "$hash:lang:"
        prefs(ctx).all.forEach { (k, v) ->
            if (k.startsWith(prefix) && v is String) {
                fileOf(v)?.let { out[k.removePrefix(prefix)] = it }
            }
        }
        return out
    }

    /**
     * Record a downloaded file in its per-language slot ONLY.
     * This is what every download (auto or explicit) may write:
     * it must not touch the explicit selection, the legacy
     * "latest" slot or the subtitles-off flag. Auto-download /
     * auto-fallback / Offline Pack used to overwrite "latest"
     * and clear "off" via [remember], so an English auto
     * download erased the evidence of an Arabic pick and the
     * next reopen fell back to English. Only an explicit apply
     * (sheet tap, library pick) calls [remember] +
     * [rememberSelected].
     */
    fun rememberForLanguage(ctx: Context, mediaId: String,
                            file: File, languageId: String?) {
        val lang = normalizeLang(languageId) ?: return
        val hash = SecureStore.sha256Hex(mediaId)
        prefs(ctx).edit().putString(keyFor(hash, lang),
            encode(file.absolutePath, lang)).apply()
    }

    /** ISO language of the latest EXPLICIT apply, when known.
     *  Downloads alone no longer move this (see
     *  [rememberForLanguage]); it is only a pre-selection-record
     *  migration hint, never a decision input on its own. */
    fun language(ctx: Context, mediaId: String): String? =
        decodeLang(prefs(ctx).getString(SecureStore.sha256Hex(mediaId), null))

    fun remember(ctx: Context, mediaId: String, file: File) =
        remember(ctx, mediaId, file, null)

    /** Explicit apply only: per-language slot + "latest" slot.
     *  Callers must also [rememberSelected] — that record, not
     *  "latest", is what reopen honours. */
    fun remember(ctx: Context, mediaId: String, file: File,
                 languageId: String?) {
        val hash = SecureStore.sha256Hex(mediaId)
        val prefs = prefs(ctx)
        val edit = prefs.edit()
        // Migrate a legacy-only entry into its per-language slot
        // BEFORE overwriting "latest", or switching language loses
        // the previous language's downloaded state (the Love bug).
        val legacy = prefs.getString(hash, null)
        val legacyLang = decodeLang(legacy)
        if (legacy != null && legacyLang != null &&
            prefs.getString(keyFor(hash, legacyLang), null) == null) {
            edit.putString(keyFor(hash, legacyLang), legacy)
        }
        edit.putString(hash, encode(file.absolutePath, languageId))
        normalizeLang(languageId)?.let { lang ->
            edit.putString(keyFor(hash, lang),
                encode(file.absolutePath, lang))
        }
        edit.apply()
    }

    fun forget(ctx: Context, mediaId: String) {
        // Migrate first so the one-time disk/index recovery has
        // already run and cannot resurrect what is forgotten.
        downloaded(ctx, mediaId)
        val hash = SecureStore.sha256Hex(mediaId)
        val edit = prefs(ctx).edit().remove(hash)
            .remove("$hash:selected").remove("$hash:dual")
        prefs(ctx).all.keys.filter { it.startsWith("$hash:lang:") }
            .forEach { edit.remove(it) }
        edit.apply()
        runCatching {
            val idx = ctx.getSharedPreferences(
                "sebplayer_downloaded_subs_by_lang",
                Context.MODE_PRIVATE)
            val idxEdit = idx.edit()
            idx.all.keys.filter { it.startsWith("$hash:") }
                .forEach { idxEdit.remove(it) }
            idxEdit.apply()
        }
        SubtitleChoice.forget(ctx, mediaId)
    }

    /**
     * Clear ONE language's slot (Repair): the per-language entry,
     * the legacy "latest" entry when it holds that language, and
     * the Captions sheet's by-language index — otherwise the bad
     * file is re-applied from the index on the next open and
     * Repair appears to do nothing. Other languages stay.
     */
    fun forgetLanguage(ctx: Context, mediaId: String,
                       languageId: String?) {
        val lang = normalizeLang(languageId) ?: return
        downloaded(ctx, mediaId) // migration first, see forget()
        val hash = SecureStore.sha256Hex(mediaId)
        val edit = prefs(ctx).edit().remove(keyFor(hash, lang))
        if (decodeLang(prefs(ctx).getString(hash, null)) == lang)
            edit.remove(hash)
        // A forgotten language must not stay the explicit pick:
        // auto-apply would hunt for a file that is gone and
        // another language would silently take over mid-film.
        if (selected(ctx, mediaId)?.language == lang)
            edit.remove("$hash:selected")
        edit.apply()
        runCatching {
            val idx = ctx.getSharedPreferences(
                "sebplayer_downloaded_subs_by_lang", Context.MODE_PRIVATE)
            val idxEdit = idx.edit()
            idx.all.keys.filter { it.startsWith("$hash:") }
                .filter { normalizeLang(it.substringAfter(':')) == lang }
                .forEach { idxEdit.remove(it) }
            idxEdit.apply()
        }
        SubtitleChoice.forgetLanguage(ctx, mediaId, lang)
    }

    // ---- explicit per-file selection (code52) -------------------
    // ROOT CAUSE of "Arabic flips to English": v2.6.8 made English
    // the unconditional auto-apply winner (pickAutoLang returned
    // "en" whenever an English file existed) and a per-file pick
    // no longer wrote the global preference. The user's Arabic
    // choice was recorded only as the legacy "latest" slot, which
    // pickAutoLang deliberately ignored — so EVERY re-apply
    // (reopen, queue reattach from PiP/notification, media-item
    // transition incl. repeat/seek-to-item, repair recreate)
    // flipped Arabic back to English, downloaded and embedded
    // alike (embedded had no persisted choice at all, and the
    // English-first track override re-won). Famous players
    // (VLC/MX/PotPlayer) remember the track YOU picked for the
    // file and only fall back to the default language when you
    // never picked. That is the rule below (code53): explicit
    // per-file selection > saved preference > English default
    // (only when no preference is saved) > Arabic. English
    // sitting ABOVE the saved preference was itself the bug
    // Shehab reported next: a saved Arabic preference still
    // lost to any English file/track. A saved Arabic
    // preference beats English; a saved English preference
    // beats Arabic.
    // Auto-download/auto-fallback never write the selection, so
    // they can never manufacture a "choice" that locks a language
    // in; only a tap in the Captions sheet / file picker does.
    enum class SelectionKind { DOWNLOADED, EMBEDDED, EXTERNAL }

    data class Selection(val kind: SelectionKind,
                         val language: String? = null,
                         val uri: String? = null,
                         /** Ordinal among same-language embedded
                          *  tracks (full/forced/SDH are distinct). */
                         val trackOrdinal: Int = 0)

    /** Pure encode: "downloaded:ar" / "embedded:ar" /
     *  "external:<uri>". Unit-tested. */
    fun encodeSelection(sel: Selection): String = when (sel.kind) {
        SelectionKind.DOWNLOADED ->
            "downloaded:" + (normalizeLang(sel.language) ?: "")
        SelectionKind.EMBEDDED ->
            "embedded:" + (normalizeLang(sel.language) ?: "") +
                "#" + sel.trackOrdinal.coerceAtLeast(0)
        SelectionKind.EXTERNAL -> "external:" + (sel.uri ?: "")
    }

    fun decodeSelection(stored: String?): Selection? {
        val kind = stored?.substringBefore(':') ?: return null
        val rest = stored.substringAfter(':', "")
        return when (kind) {
            "downloaded" -> normalizeLang(rest)?.let {
                Selection(SelectionKind.DOWNLOADED, it) }
            "embedded" -> normalizeLang(rest.substringBefore('#'))?.let {
                Selection(SelectionKind.EMBEDDED, it,
                    trackOrdinal = rest.substringAfter('#', "0")
                        .toIntOrNull()?.coerceAtLeast(0) ?: 0) }
            "external" -> rest.takeIf { it.isNotBlank() }?.let {
                Selection(SelectionKind.EXTERNAL, uri = it) }
            else -> null
        }
    }

    fun selected(ctx: Context, mediaId: String): Selection? =
        decodeSelection(prefs(ctx).getString(
            SecureStore.sha256Hex(mediaId) + ":selected", null))

    fun rememberSelected(ctx: Context, mediaId: String,
                         sel: Selection) {
        prefs(ctx).edit().putString(
            SecureStore.sha256Hex(mediaId) + ":selected",
            encodeSelection(sel)).apply()
        setOff(ctx, mediaId, false)
    }

    fun clearSelected(ctx: Context, mediaId: String) {
        prefs(ctx).edit().remove(
            SecureStore.sha256Hex(mediaId) + ":selected").apply()
    }

    /** Dual (second-language) file picked for this media, so a
     *  transition/reopen restores it instead of silently dropping
     *  the second track. Null = dual off / never picked. */
    fun dualUri(ctx: Context, mediaId: String): String? =
        prefs(ctx).getString(
            SecureStore.sha256Hex(mediaId) + ":dual", null)
            ?.takeIf { it.isNotBlank() }

    fun rememberDual(ctx: Context, mediaId: String, uri: String?) {
        val edit = prefs(ctx).edit()
        if (uri.isNullOrBlank()) edit.remove(
            SecureStore.sha256Hex(mediaId) + ":dual")
        else edit.putString(
            SecureStore.sha256Hex(mediaId) + ":dual", uri)
        edit.apply()
    }

    /**
     * THE automatic language order, shared by downloaded
     * auto-apply, embedded track selection, sidecar choice and
     * auto-download/auto-fallback language choice (fetch the
     * FIRST entry — never English when Arabic is the saved
     * preference): explicit per-file pick > saved preference >
     * English default (app default, only reached when no
     * preference is saved) > Arabic. Pure / unit-tested.
     */
    fun autoLangOrder(preferred: String?,
                      explicit: String? = null): List<String> =
        listOfNotNull(normalizeLang(explicit),
            normalizeLang(preferred), "en", "ar").distinct()

    /**
     * Which downloaded language auto-applies. [explicit] is the
     * language the user picked for THIS file (downloaded kind);
     * it always wins while that file exists — Arabic stays Arabic
     * across reopen/seek/resume/repair. With no explicit pick,
     * the saved preference wins (saved Arabic beats an English
     * file, saved English beats an Arabic one); English is only
     * the no-preference default, then Arabic. An explicit pick
     * whose file was deleted falls back to that same order,
     * never to a stale slot. Pure / unit-tested.
     */
    fun pickAutoLang(available: Collection<String>,
                     preferred: String?,
                     explicit: String? = null): String? {
        val langs = available.mapNotNull { normalizeLang(it) }
        if (langs.isEmpty()) return null
        return autoLangOrder(preferred, explicit)
            .firstOrNull { it in langs } ?: langs.first()
    }

    /**
     * Embedded language order for track selection: explicit
     * embedded pick first, then the saved preference, then the
     * English no-preference default, then Arabic (see
     * [autoLangOrder]). Pure / unit-tested.
     */
    fun embeddedLangOrder(preferred: String?,
                          explicit: String? = null): List<String> =
        autoLangOrder(preferred, explicit)

    /** Single source for a download/search code3: explicit pick,
     *  then saved preference, then English no-preference default
     *  (Instinct addendum: no scattered English-default paths that can
     *  override an Arabic choice). */
    fun code3For(preferred: String?,
                 explicit: String? = null): String {
        val iso = autoLangOrder(preferred, explicit).first()
        if (iso == "pt-br") return "pob"
        return iso3to2.entries.firstOrNull { it.value == iso }
            ?.key ?: iso
    }

    /**
     * THE auto-apply decision, pure / unit-tested. An explicit
     * per-file selection always wins over the saved preference
     * and the English default:
     *  - embedded/external pick -> null (a downloaded file in
     *    another language must never override it);
     *  - downloaded pick -> that language while its file exists,
     *    otherwise null — NEVER a fallback to English/another
     *    language on disk (the caller re-downloads the picked
     *    language instead);
     *  - no pick -> saved preference, then English default,
     *    then Arabic ([pickAutoLang]).
     */
    fun resolveAutoLang(available: Collection<String>,
                        preferred: String?,
                        selection: Selection?): String? =
        when (selection?.kind) {
            SelectionKind.EMBEDDED, SelectionKind.EXTERNAL -> null
            SelectionKind.DOWNLOADED ->
                normalizeLang(selection.language)?.takeIf { lang ->
                    available.any { normalizeLang(it) == lang } }
            null -> pickAutoLang(available, preferred, null)
        }

    /** What tapping a Captions-sheet language row must do. */
    enum class TapAction {
        /** Apply the already-downloaded file for this language
         *  and persist it as the explicit pick. No search, no
         *  re-download, no other language — even when this
         *  language is already showing (the old code just closed
         *  the sheet and recorded nothing, so the "choice" was
         *  lost and English/default won on reopen). */
        APPLY_DOWNLOADED,
        /** Select the embedded track and persist the pick. */
        APPLY_EMBEDDED,
        /** This language is already showing from a picked
         *  external file; keep it (selection already recorded). */
        KEEP_CURRENT,
        /** Nothing on disk/embedded for this language: download. */
        DOWNLOAD
    }

    /** Pure row-tap decision, unit-tested. A downloaded file
     *  always wins the tap (apply it, persist it); a currently
     *  showing external file is kept over switching source. */
    fun tapAction(hasDownloaded: Boolean, hasEmbedded: Boolean,
                  isCurrentExternal: Boolean): TapAction = when {
        hasDownloaded -> TapAction.APPLY_DOWNLOADED
        isCurrentExternal -> TapAction.KEEP_CURRENT
        hasEmbedded -> TapAction.APPLY_EMBEDDED
        else -> TapAction.DOWNLOAD
    }

    /**
     * Language auto-fallback (wrong-release swap) may fetch:
     * the explicit pick first, then the language actually
     * showing, then the latest explicit apply. Null when none
     * is known — the old code guessed "eng" from an unparseable
     * label and downloaded/applied English over Arabic.
     * Pure / unit-tested.
     */
    fun fallbackLang(selection: Selection?, showingIso: String?,
                     latestIso: String?): String? =
        normalizeLang(selection?.language)
            ?: normalizeLang(showingIso)
            ?: normalizeLang(latestIso)

    /**
     * Auto-apply candidate: (file, iso language). Null when the
     * explicit pick is an embedded track or a picked external
     * file — those own the screen and a downloaded file in
     * another language must not override them. [preferred] is
     * the saved preference and beats the English default.
     */
    fun autoApply(ctx: Context, mediaId: String,
                  preferred: String?): Pair<File, String?>? {
        val sel = selected(ctx, mediaId)
        val all = downloaded(ctx, mediaId)
        // Pre-code52 migration: no selection record exists, but a
        // non-English "latest" slot came from the user picking
        // that language — honour it as the explicit pick so an
        // existing Arabic choice stops flipping on the first
        // reopen after the update, no re-pick needed. Downloads
        // no longer move "latest", so this inference is stable.
        val effectiveSel = sel ?: language(ctx, mediaId)
            ?.takeIf { it != "en" }
            ?.let { Selection(SelectionKind.DOWNLOADED, it) }
        val lang = resolveAutoLang(all.keys, preferred, effectiveSel)
        if (lang != null) all[lang]?.let { return it to lang }
        if (effectiveSel != null) return null
        // No language-tagged slot (very old install): latest file.
        return get(ctx, mediaId)?.let { it to language(ctx, mediaId) }
    }

    /** User explicitly turned subtitles off for this file. */
    fun isOff(ctx: Context, mediaId: String): Boolean =
        prefs(ctx).getBoolean(SecureStore.sha256Hex(mediaId) + ":off", false)

    fun setOff(ctx: Context, mediaId: String, off: Boolean) {
        val edit = prefs(ctx).edit()
            .putBoolean(SecureStore.sha256Hex(mediaId) + ":off", off)
        // Turning subtitles off retires the explicit pick too:
        // turning them back on starts from the saved preference
        // (English when none is saved), like VLC/MX, instead of
        // resurrecting a stale language.
        if (off) edit.remove(
            SecureStore.sha256Hex(mediaId) + ":selected")
        edit.apply()
    }
}


/**
 * Remembered subtitle CHOICE per file + language: which provider
 * candidate was picked (id + release name), the fps time-scale
 * applied to its cues, and the file it lives in. Without this the
 * player only knew a hash-named file: diagnostics could not name
 * the release, "try next" could not cycle past the current
 * candidate, and a scale correction was lost on reopen (cues
 * drifted again). Pure encode/decode is unit-tested.
 */
object SubtitleChoice {
    data class Choice(
        val candidateId: String,
        val releaseName: String,
        val filePath: String,
        val scale: Double = 1.0,
        val subFps: Double = 0.0,
        val videoFps: Double = 0.0,
        val language: String? = null
    )

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("sebplayer_sub_choice", Context.MODE_PRIVATE)

    private fun clean(v: String): String =
        v.replace('\t', ' ').replace('\n', ' ').trim()

    fun encode(c: Choice): String = listOf(
        clean(c.candidateId), clean(c.releaseName), clean(c.filePath),
        c.scale.toString(), c.subFps.toString(), c.videoFps.toString(),
        SubtitleMemory.normalizeLang(c.language) ?: ""
    ).joinToString("\t")

    fun decode(stored: String?): Choice? {
        val parts = stored?.split('\t') ?: return null
        if (parts.size < 3 || parts[0].isBlank()) return null
        return Choice(
            candidateId = parts[0], releaseName = parts[1],
            filePath = parts[2],
            scale = parts.getOrNull(3)?.toDoubleOrNull()
                ?.takeIf { it in 0.85..1.18 } ?: 1.0,
            subFps = parts.getOrNull(4)?.toDoubleOrNull() ?: 0.0,
            videoFps = parts.getOrNull(5)?.toDoubleOrNull() ?: 0.0,
            language = SubtitleMemory.normalizeLang(parts.getOrNull(6)))
    }

    fun remember(ctx: Context, mediaId: String, choice: Choice) {
        val hash = SecureStore.sha256Hex(mediaId)
        val edit = prefs(ctx).edit().putString(hash, encode(choice))
        SubtitleMemory.normalizeLang(choice.language)?.let { lang ->
            edit.putString("$hash:lang:$lang", encode(choice)) }
        edit.apply()
    }

    /** Choice for one language, falling back to the latest choice
     *  when it is for that language (or language is unknown). */
    fun get(ctx: Context, mediaId: String,
            languageId: String?): Choice? {
        val hash = SecureStore.sha256Hex(mediaId)
        val lang = SubtitleMemory.normalizeLang(languageId)
        if (lang != null)
            decode(prefs(ctx).getString("$hash:lang:$lang", null))
                ?.let { return it }
        val latest = decode(prefs(ctx).getString(hash, null))
        return if (lang == null || latest?.language == lang) latest
            else null
    }

    fun latest(ctx: Context, mediaId: String): Choice? =
        decode(prefs(ctx).getString(SecureStore.sha256Hex(mediaId), null))

    /** Choice recorded for one exact subtitle file, whichever
     *  language slot holds it (auto-apply may load English while
     *  the latest choice is Arabic). */
    fun forFile(ctx: Context, mediaId: String,
                filePath: String?): Choice? {
        if (filePath.isNullOrBlank()) return null
        val hash = SecureStore.sha256Hex(mediaId)
        val all = prefs(ctx).all
        for ((k, v) in all) {
            if ((k == hash || k.startsWith("$hash:lang:")) &&
                v is String) {
                decode(v)?.takeIf { it.filePath == filePath }
                    ?.let { return it }
            }
        }
        return null
    }

    fun forgetLanguage(ctx: Context, mediaId: String,
                       languageId: String?) {
        val lang = SubtitleMemory.normalizeLang(languageId) ?: return
        val hash = SecureStore.sha256Hex(mediaId)
        val edit = prefs(ctx).edit().remove("$hash:lang:$lang")
        if (latest(ctx, mediaId)?.language == lang) edit.remove(hash)
        edit.apply()
    }

    fun forget(ctx: Context, mediaId: String) {
        val hash = SecureStore.sha256Hex(mediaId)
        val edit = prefs(ctx).edit().remove(hash)
        prefs(ctx).all.keys.filter { it.startsWith("$hash:lang:") }
            .forEach { edit.remove(it) }
        edit.apply()
    }
}

/**
 * Subtitle search/download against the legacy OpenSubtitles REST
 * endpoint (rest.opensubtitles.org), which works without an API key
 * when sent the well-known "TemporaryUserAgent" user agent. The newer
 * api.opensubtitles.com requires a key, so it is not used.
 *
 * Search order: exact moviehash match first when the local file is
 * readable (best sync), then a title/year/episode query parsed from
 * the filename. Results are real server data only — empty and error
 * states are surfaced, never filled in.
 */
object SubtitleDownloader {
    // One subtitle download at a time app-wide: sheet tap,
    // auto-download and auto-fallback used to overlap and
    // fight over the same slot (trial: downloads on each other).
    private val downloadMutex = Mutex()

    private const val BASE = "https://rest.opensubtitles.org/search"
    private const val USER_AGENT = "TemporaryUserAgent"
    private const val CHUNK = 64 * 1024
    private const val MAX_RESULTS = 25
    private const val MAX_BYTES = 10 * 1024 * 1024 // search JSON / subtitle cap

    /** Read at most [max] bytes; larger payloads are an error, not OOM. */
    private fun readCapped(input: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw SubtitleException(
                "That subtitle download was unexpectedly large. Try another one.")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    // ---- filename parsing -------------------------------------------------

    private val episodeRx = Regex("""(?i)\bS(\d{1,2})[ ._-]?E(\d{1,3})\b""")
    private val episodeAltRx = Regex("""(?i)\b(\d{1,2})x(\d{2})\b""")
    private val yearRx = Regex("""\b(19|20)\d{2}\b""")
    private val junkRx = Regex(
        """(?i)\b(2160p|1080p|720p|576p|480p|4k|uhd|hdr10\+?|hdr|dolby|vision|""" +
            """web[ ._-]?dl|webrip|bluray|blu[ ._-]?ray|bdrip|brrip|hdrip|dvdrip|hdtv|""" +
            """x264|x265|h[ ._-]?264|h[ ._-]?265|hevc|avc|10bit|aac|ac3|dts|atmos|""" +
            """proper|repack|extended|remastered|uncut|internal|limited|multi|""" +
            """amzn|nf|dsnp|hmax|atvp|hulu)\b""")

    /** Parse [rawName] (filename or media id), falling back to [hint]. */
    fun parse(rawName: String?, hint: String?): ParsedVideoTitle {
        val fromName = parseOne(rawName)
        val fromHint = parseOne(hint)
        // Prefer the filename title (it carries release info); the hint
        // is the clean library title and is better when the filename is
        // meaningless (e.g. "videoplayback.mp4" or a content id).
        val nameLooksReal = fromName.title.length >= 2 &&
            fromName.title.any { it.isLetter() } &&
            !fromName.title.equals("video", true) &&
            !fromName.title.all { it.isDigit() }
        val title = when {
            nameLooksReal -> fromName.title
            fromHint.title.isNotBlank() -> fromHint.title
            else -> fromName.title
        }
        return ParsedVideoTitle(
            title = title,
            year = fromName.year ?: fromHint.year,
            season = fromName.season ?: fromHint.season,
            episode = fromName.episode ?: fromHint.episode
        )
    }

    private fun parseOne(raw: String?): ParsedVideoTitle {
        if (raw.isNullOrBlank()) return ParsedVideoTitle("")
        var s = raw.substringBefore("  •").substringBefore(" •").trim()
        // Media ids / URIs: keep only the last path segment, decoded.
        if (s.contains("://") || s.startsWith("content:") || s.startsWith("/")) {
            s = runCatching { Uri.parse(s).lastPathSegment }.getOrNull()
                ?: s.substringAfterLast('/')
        }
        s = runCatching { Uri.decode(s) }.getOrDefault(s)
        s = s.substringBefore('?')
        // Strip a video extension.
        s = s.replace(
            Regex("""(?i)\.(mkv|mp4|avi|mov|webm|m4v|ts|wmv|flv|mpg|mpeg)$"""), "")
        val ep = episodeRx.find(s) ?: episodeAltRx.find(s)
        val season = ep?.groupValues?.getOrNull(1)?.toIntOrNull()
        val episode = ep?.groupValues?.getOrNull(2)?.toIntOrNull()
        val yearMatch = yearRx.findAll(s).lastOrNull {
            // Ignore a "year" that is really part of SxxEyy noise or the
            // very first token of a title like "1917" (that one is the
            // title itself, handled by the cut check below).
            it.range.first > 0
        }
        val year = yearMatch?.value?.toIntOrNull()
        var cut = s.length
        listOfNotNull(ep?.range?.first, yearMatch?.range?.first,
            junkRx.find(s)?.range?.first).forEach { if (it in 1 until cut) cut = it }
        var title = cleanTitle(s.substring(0, cut) + ".mkv").let { it }
        title = title
            .replace(Regex("""[\[\](){}]"""), " ")
            .replace('.', ' ').replace('_', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', '–', ':', ',')
        if (title.isBlank()) {
            // e.g. a file literally named "1917.2019.1080p.mkv" cuts to
            // "1917" above; a file named only by year keeps that year.
            title = yearMatch?.value ?: s.replace('.', ' ').trim()
        }
        return ParsedVideoTitle(title, year, season, episode)
    }

    // ---- OpenSubtitles movie hash -----------------------------------------
    // hash = fileSize + sum of 64-bit little-endian words of the first
    // 64 KiB + same for the last 64 KiB, as 16 hex digits.

    private data class HashAndSize(val hash: String, val size: Long)

    private fun hashChannel(channel: FileChannel, size: Long): String? {
        if (size < CHUNK * 2L) return null
        var hash = size
        val buf = ByteBuffer.allocate(CHUNK).order(ByteOrder.LITTLE_ENDIAN)
        for (start in longArrayOf(0L, size - CHUNK)) {
            buf.clear()
            var pos = start
            while (buf.hasRemaining()) {
                val n = channel.read(buf, pos)
                if (n < 0) return null
                pos += n
            }
            buf.flip()
            while (buf.remaining() >= 8) hash += buf.long
        }
        return "%016x".format(hash)
    }

    private fun movieHash(ctx: Context, mediaId: String): HashAndSize? {
        return try {
            val uri = Uri.parse(mediaId)
            when (uri.scheme?.lowercase()) {
                "file" -> {
                    val f = File(uri.path ?: return null)
                    if (!f.isFile) return null
                    FileInputStream(f).use { input ->
                        val size = f.length()
                        hashChannel(input.channel, size)?.let { HashAndSize(it, size) }
                    }
                }
                "content" -> {
                    ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        FileInputStream(pfd.fileDescriptor).use { input ->
                            val size = if (pfd.statSize > 0) pfd.statSize
                                else input.channel.size()
                            hashChannel(input.channel, size)
                                ?.let { HashAndSize(it, size) }
                        }
                    }
                }
                "http", "https" -> null // streaming/torrent: no local bytes
                else -> {
                    // Plain path with no scheme.
                    val f = File(mediaId)
                    if (!f.isFile) null else FileInputStream(f).use { input ->
                        val size = f.length()
                        hashChannel(input.channel, size)?.let { HashAndSize(it, size) }
                    }
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---- search -------------------------------------------------------------

    /**
     * Search subtitles for [mediaId] in [languageId] ("ara" / "eng").
     * Throws [SubtitleException] with a showable message on failure;
     * returns an empty list when the server simply has no match.
     */
    suspend fun search(
        ctx: Context, mediaId: String, titleHint: String?, languageId: String,
        durationMs: Long = 0L, videoFps: Double = 0.0
    ): List<SubtitleResult> = withContext(Dispatchers.IO) {
        val parsed = parse(mediaId, titleHint)
        // Release hint for ranking: the actual filename carries the
        // release group / source / resolution a subtitle must match
        // to be in sync. Ranking by downloads alone picked a popular
        // wrong-cut English file for Love: it parsed, toasted "on",
        // and no cue landed on the dialogue.
        val releaseHint = releaseHint(mediaId)
        // 1) Exact-file hash search: subtitles synced to this release.
        val hash = movieHash(ctx, mediaId)
        var hashError: SubtitleException? = null
        if (hash != null) {
            try {
                val byHash = fetchResults(
                    buildUrl(mapOf(
                        "moviebytesize" to hash.size.toString(),
                        "moviehash" to hash.hash,
                        "sublanguageid" to languageId
                    )), languageId, exactSync = true,
                    releaseHint = releaseHint,
                    expectedTitle = parsed.title,
                    expectedYear = parsed.year ?: 0,
                    durationMs = durationMs, videoFps = videoFps)
                if (byHash.isNotEmpty()) {
                    DiagnosticsLog.subtitle(ctx,
                        "search lang=$languageId exact-hash " +
                            "results=${byHash.size}")
                    return@withContext byHash
                }
            } catch (e: SubtitleException) {
                hashError = e // fall through to the title search
            }
        }
        // 2) Title (+ season/episode) search.
        if (parsed.title.isBlank()) {
            throw hashError ?: SubtitleException(
                "Could not work out this video's title to search for subtitles.")
        }
        // Try cleaned variants, with and without year: junk tags
        // (BOKUTOX), mangled years and wrong years must not yield
        // "no subtitles". First non-empty answer wins.
        val variants = Poster.titleVariants(parsed.title)
        var lastError: SubtitleException? = hashError
        var titleAnswered = false
        for (variant in variants) {
            for (withYear in listOf(true, false)) {
                // Blocking HTTP cannot be interrupted, but a
                // cancelled search must not keep firing the
                // remaining variant requests.
                currentCoroutineContext().ensureActive()
                val query = buildString {
                    append(variant)
                    if (withYear && parsed.season == null && parsed.year != null) {
                        append(' '); append(parsed.year)
                    }
                }
                val params = mutableMapOf("query" to query, "sublanguageid" to languageId)
                if (parsed.season != null && parsed.episode != null) {
                    params["season"] = parsed.season.toString()
                    params["episode"] = parsed.episode.toString()
                }
                try {
                    val found = fetchResults(buildUrl(params), languageId,
                        releaseHint = releaseHint,
                        expectedTitle = parsed.title,
                        expectedYear = parsed.year ?: 0,
                        durationMs = durationMs, videoFps = videoFps)
                    titleAnswered = true
                    if (found.isNotEmpty()) {
                        DiagnosticsLog.subtitle(ctx,
                            "search lang=$languageId " +
                                "results=${found.size}")
                        return@withContext found
                    }
                } catch (e: SubtitleException) { lastError = e }
            }
        }
        // Every title attempt failed (even if a hash search ran
        // first): that is an error, not "no subtitles found". Only a
        // title search that actually answered empty means no results.
        if (lastError != null && !titleAnswered) {
            DiagnosticsLog.subtitle(ctx,
                "search lang=$languageId failed: " +
                    (lastError.message ?: "error"))
            throw lastError
        }
        DiagnosticsLog.subtitle(ctx,
            "search lang=$languageId results=0")
        emptyList()
    }

    /** Legacy endpoint wants /key-value/key-value segments. */
    private fun buildUrl(params: Map<String, String>): String =
        params.entries.sortedBy { it.key }.joinToString("/", prefix = "$BASE/") {
            "${it.key}-${Uri.encode(it.value)}"
        }

    /**
     * How well a subtitle release matches the video filename.
     * Shared tokens score 1; tokens with digits or known release
     * tags (1080p, web-dl, bluray, group names with digits...) score
     * 3, because those are what decide sync. Pure / unit-tested.
     */
    fun releaseScore(videoName: String, releaseName: String): Int {
        fun tokens(v: String): Set<String> = v.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && it !in RELEASE_STOP }
            .toSet()
        val video = tokens(videoName)
        if (video.isEmpty()) return 0
        // Some MovieReleaseName values list several release variants
        // on separate lines; pooling their tokens matches every tag
        // at once and out-scores the real release (an Arabic
        // "A Tale of Love and Darkness" entry scored 16 vs Love).
        // Score the best single line, never the union.
        return releaseName.lines().maxOfOrNull { line ->
            var score = 0
            for (tok in tokens(line).intersect(video))
                score += if (tok.any { it.isDigit() } || tok in RELEASE_TAGS) 3 else 1
            score
        } ?: 0
    }

    private val TITLE_STOP = setOf("the", "a", "an", "and", "of")

    /**
     * Does the server say this subtitle belongs to the expected
     * film? Full-text search returns other films sharing a title
     * word; extra/missing title words and a wrong year are
     * penalised, an exact title+year wins. Nothing is filtered
     * out (a foreign-language MovieName still ranks by release),
     * wrong films just sink below every real match. Pure/tested.
     */
    fun titleMatchScore(expectedTitle: String, expectedYear: Int,
                        result: SubtitleResult): Int {
        fun tokens(v: String): Set<String> = v.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() && it !in TITLE_STOP }
            .toSet()
        val expected = tokens(expectedTitle)
        val actual = tokens(result.movieName)
        if (expected.isEmpty() || actual.isEmpty()) return 0
        val matched = expected.intersect(actual).size
        var score = matched * 2 - (actual - expected).size * 2 -
            (expected - actual).size * 2
        if (expectedYear > 0 && result.movieYear > 0)
            score += if (result.movieYear == expectedYear) 2 else -4
        return score
    }

    /** Release hint for ranking: the video's own filename. */
    fun releaseHint(mediaId: String): String = runCatching {
        Uri.parse(mediaId).lastPathSegment
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: mediaId

    /** Normalise an fps value: 23.98/23.976 -> 23.976, junk -> 0. */
    fun normalizeFps(fps: Double): Double = when {
        fps <= 0.0 || !fps.isFinite() -> 0.0
        fps in 23.90..24.02 && fps < 23.99 -> 23.976
        else -> fps
    }

    /**
     * FPS hint written in a release/file name ("EN 23.976.srt",
     * "25fps", "PAL", "24fps"); 0 when none. A bare "25"/"24" is
     * NOT a hint (episode/resolution noise) — only explicit forms.
     * Pure / unit-tested.
     */
    fun fpsHint(name: String): Double {
        val n = name.lowercase()
        return when {
            Regex("""23[._\- ]?976|23976|23[._\- ]98\b""")
                .containsMatchIn(n) -> 23.976
            Regex("""\b25\s*fps\b|\bfps\s*25\b|\bpal\b""")
                .containsMatchIn(n) -> 25.0
            Regex("""\b24\s*fps\b|\bfps\s*24\b""")
                .containsMatchIn(n) -> 24.0
            Regex("""29[._\- ]?97|29970""").containsMatchIn(n) -> 29.97
            else -> 0.0
        }
    }

    /** Candidate fps: explicit name hint beats provider MovieFPS. */
    fun effectiveFps(result: SubtitleResult): Double {
        val hint = fpsHint(result.releaseName + " " + result.fileName)
        return if (hint > 0) hint else normalizeFps(result.movieFps)
    }

    /**
     * Duration fit of the release a candidate was timed for vs
     * this file. Unknown on either side scores 0 (MovieTimeMS is
     * usually 0 live, so this is a bonus signal; the downloaded
     * cue span is judged by SubtitleEngine.cueFit). Pure/tested.
     */
    fun durationFitScore(movieTimeMs: Long, durationMs: Long): Double {
        if (movieTimeMs <= 0 || durationMs <= 0) return 0.0
        val diffMs = kotlin.math.abs(movieTimeMs - durationMs)
        val diff = diffMs.toDouble() / durationMs
        return when {
            diff <= 0.01 -> 40.0
            diff <= 0.025 -> 25.0
            diff <= 0.04 && diffMs <= 180_000L -> 5.0
            // A release runtime >3 min AND >4% away from this file
            // is a different cut (Backrooms v2.6.9: cues timed for a
            // ~1:43:20 version on a 1:50:28 film). The old -25 at
            // 6.5% was outweighed by release-token points, so the
            // wrong cut still ranked first; -120 cannot be.
            diffMs > 180_000L && diff > 0.04 -> -120.0
            else -> -50.0
        }
    }

    /**
     * [result]'s release runtime expressed in THIS file's timing:
     * a 25fps-timed release is legitimately ~4.3% shorter than
     * the same cut at 23.976, so the raw MovieTimeMS diff must be
     * fps-scaled before it is judged a wrong cut. When one fps
     * is unknown, the standard fps that best explains the runtime
     * is assumed (cueFit then applies exactly that scale); when
     * both are known, no assumption can excuse the mismatch.
     * 0 when the provider gave no runtime. Pure / unit-tested.
     */
    fun adjustedMovieTimeMs(result: SubtitleResult,
                            durationMs: Long,
                            videoFps: Double = 0.0): Long {
        if (result.movieTimeMs <= 0 || durationMs <= 0) return 0L
        val sub = effectiveFps(result)
        val vid = normalizeFps(videoFps)
        val standard = listOf(23.976, 24.0, 25.0)
        val scales = when {
            sub > 0 && vid > 0 -> listOf(sub / vid)
            sub > 0 -> standard.map { sub / it }
            vid > 0 -> standard.map { it / vid }
            else -> listOf(1.0)
        }
        return scales.map { Math.round(result.movieTimeMs * it) }
            .minByOrNull { kotlin.math.abs(it - durationMs) }
            ?: result.movieTimeMs
    }

    /** True when the candidate's (fps-adjusted) release runtime
     *  is >3 min and >4% away from this film: a different cut.
     *  Unknown runtime is NOT a mismatch. Pure / unit-tested. */
    fun isDurationMismatch(result: SubtitleResult,
                           durationMs: Long,
                           videoFps: Double = 0.0): Boolean {
        val adjusted = adjustedMovieTimeMs(result, durationMs, videoFps)
        if (adjusted <= 0 || durationMs <= 0) return false
        val diffMs = kotlin.math.abs(adjusted - durationMs)
        return diffMs > 180_000L &&
            diffMs.toDouble() / durationMs > 0.04
    }

    /** FPS-aware duration fit used by ranking (see above). */
    fun durationFitScore(result: SubtitleResult, durationMs: Long,
                         videoFps: Double = 0.0): Double =
        durationFitScore(
            adjustedMovieTimeMs(result, durationMs, videoFps),
            durationMs)

    /**
     * FPS fit vs the video. A known mismatch (25 vs 23.976/24) is
     * only mildly negative: it is correctable by time-scaling the
     * cues (SubtitleEngine.chooseScale), so it must lose to a
     * native-fps candidate but never sink below a wrong release.
     * Pure / unit-tested.
     */
    fun fpsFitScore(subFps: Double, videoFps: Double): Double {
        val sub = normalizeFps(subFps); val vid = normalizeFps(videoFps)
        if (sub <= 0 || vid <= 0) return 0.0
        val diff = kotlin.math.abs(sub - vid)
        return when {
            diff <= 0.01 -> 30.0
            diff <= 0.03 -> 18.0 // 23.976 vs 24: 0.1% drift, trivial
            setOf(sub, vid).let {
                (25.0 in it && (23.976 in it || 24.0 in it)) } -> -12.0
            else -> -25.0
        }
    }

    /** Composite sync score within one film: release match +
     *  duration fit + fps fit. Downloads never enter here. */
    fun syncScore(result: SubtitleResult, videoName: String,
                  durationMs: Long = 0L,
                  videoFps: Double = 0.0): Double {
        val vidFps = if (videoFps > 0) videoFps else fpsHint(videoName)
        return releaseScore(videoName,
                result.releaseName + " " + result.fileName) * 6.0 +
            durationFitScore(result, durationMs, vidFps) +
            fpsFitScore(effectiveFps(result), vidFps)
    }

    /**
     * THE ranking, used by search and by every caller that picks a
     * candidate: exact hash first, then the server's own movie
     * title/year (right film at all), then sync score for THIS
     * file (release-name match + duration fit + fps fit), then
     * clean dialogue over hearing-impaired, then popularity as a
     * tiebreak ONLY. Re-sorting by exactSync/downloads alone
     * discards sync and the popular wrong-cut file wins (Love).
     * Without the title term a "Love 2015" search ranked other
     * films first; without fps/duration terms it ranked a
     * 23.976-timed file first for a 25fps-timed Love whose cues
     * then ran ~3 min past the end (v2.6.8 trial). Pure/tested.
     */
    fun rankResults(results: List<SubtitleResult>,
                    videoName: String,
                    expectedTitle: String = "",
                    expectedYear: Int = 0,
                    durationMs: Long = 0L,
                    videoFps: Double = 0.0): List<SubtitleResult> =
        results.sortedWith(compareByDescending<SubtitleResult> { it.exactSync }
            .thenByDescending {
                titleMatchScore(expectedTitle, expectedYear, it) }
            .thenByDescending {
                syncScore(it, videoName, durationMs, videoFps) }
            .thenBy { it.hearingImpaired }
            .thenByDescending { it.downloads }.thenByDescending { it.rating })

    /**
     * "Wrong subtitles? Try next" order: ranked candidates rotated
     * to start AFTER the currently-showing one, wrapping around so
     * repeated taps cycle the whole list. When the current id is
     * unknown (pre-choice install) a same-release candidate is
     * moved to the end so the first tap still changes something.
     * With [durationMs] supplied, duration-matching candidates
     * are tried before known wrong-cut ones (current stays last).
     * Pure / unit-tested.
     */
    fun tryNextOrder(ranked: List<SubtitleResult>,
                     currentId: String?,
                     currentRelease: String = "",
                     durationMs: Long = 0L,
                     videoFps: Double = 0.0): List<SubtitleResult> {
        if (ranked.size <= 1) return ranked
        val idx = ranked.indexOfFirst {
            (!currentId.isNullOrBlank() && it.id == currentId) }
        var order = when {
            idx >= 0 -> ranked.drop(idx + 1) + ranked.take(idx + 1)
            currentRelease.isNotBlank() -> {
                val (same, other) = ranked.partition {
                    it.releaseName.equals(currentRelease, true) }
                if (same.isNotEmpty() && other.isNotEmpty())
                    other + same else ranked
            }
            else -> ranked
        }
        if (durationMs > 0) {
            // Duration-matching candidates first (stable within
            // each group, so the cycle order is kept): a candidate
            // timed for a cut minutes away from this film must not
            // be the "next" one tried while a matching cut exists.
            // The currently-showing candidate stays last overall —
            // try-next must never re-apply what is already on.
            val (matching, mismatched) = order.partition {
                !isDurationMismatch(it, durationMs, videoFps) }
            order = matching + mismatched
            if (idx >= 0) {
                val current = ranked[idx]
                order = order.filter { it !== current } + current
            }
        }
        return order
    }

    private val RELEASE_STOP = setOf(
        "the", "and", "mkv", "mp4", "avi", "mov", "webm", "srt",
        "ass", "vtt", "sub", "subs", "subtitle", "subtitles")
    private val RELEASE_TAGS = setOf(
        "bluray", "webrip", "web", "dl", "hdtv", "dvdrip", "bdrip",
        "brrip", "hdrip", "remux", "proper", "repack", "extended",
        "uncut", "internal", "limited", "amzn", "nf", "dsnp", "hmax",
        "atvp", "hulu", "hevc", "x264", "x265", "h264", "h265")

    private suspend fun fetchResults(url: String, languageId: String,
                             exactSync: Boolean = false,
                             releaseHint: String = "",
                             expectedTitle: String = "",
                             expectedYear: Int = 0,
                             durationMs: Long = 0L,
                             videoFps: Double = 0.0): List<SubtitleResult> {
        val body = httpGet(url).toString(Charsets.UTF_8).trim()
        if (!body.startsWith("[")) {
            throw SubtitleException(
                "OpenSubtitles sent an unexpected reply. Try again in a moment.")
        }
        val arr = try {
            JSONArray(body)
        } catch (e: Exception) {
            throw SubtitleException(
                "OpenSubtitles sent an unexpected reply. Try again in a moment.")
        }
        val seen = HashSet<String>()
        val out = ArrayList<SubtitleResult>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val link = o.optString("SubDownloadLink").trim()
            if (link.isBlank() || !seen.add(link)) continue
            val format = o.optString("SubFormat").trim().lowercase()
                .ifBlank {
                    o.optString("SubFileName").substringAfterLast('.', "")
                        .lowercase()
                }
            // Only formats the player can actually render.
            if (format !in setOf("srt", "vtt", "ass", "ssa", "ttml", "xml", "")) continue
            val release = o.optString("MovieReleaseName").trim()
                .ifBlank { o.optString("SubFileName").trim() }
                .ifBlank { "Subtitle" }
            out += SubtitleResult(
                id = o.optString("IDSubtitleFile").trim().ifBlank { link },
                releaseName = release,
                fileName = o.optString("SubFileName").trim(),
                downloads = o.optString("SubDownloadsCnt").trim()
                    .replace(",", "").toIntOrNull()
                    ?: o.optInt("SubDownloadsCnt", 0),
                rating = o.optString("SubRating").trim().toDoubleOrNull()
                    ?: o.optDouble("SubRating", 0.0),
                downloadLink = link,
                languageId = o.optString("SubLanguageID").trim()
                    .ifBlank { languageId },
                format = format.ifBlank { "srt" },
                exactSync = exactSync,
                movieName = o.optString("MovieName").trim(),
                movieYear = o.optString("MovieYear").trim()
                    .toIntOrNull() ?: o.optInt("MovieYear", 0),
                hearingImpaired = o.optString("SubHearingImpaired")
                    .trim() == "1",
                movieFps = normalizeFps(
                    o.optString("MovieFPS").trim().toDoubleOrNull()
                        ?: o.optDouble("MovieFPS", 0.0)),
                movieTimeMs = o.optString("MovieTimeMS").trim()
                    .toLongOrNull() ?: o.optLong("MovieTimeMS", 0L)
            )
        }
        // Ranked once, here; callers use rankResults (same order)
        // and must never re-sort by downloads alone.
        return rankResults(out, releaseHint, expectedTitle, expectedYear,
            durationMs, videoFps).take(MAX_RESULTS)
    }

    // ---- download -----------------------------------------------------------

    /** A downloaded candidate with its measured fit to the film. */
    data class DownloadedSubtitle(
        val file: File, val result: SubtitleResult,
        val fit: SubtitleEngine.CueFit, val score: Double)

    /**
     * Download [result], decompress (.gz), normalise encoding to
     * UTF-8, save under filesDir/subtitles, remember it (file +
     * candidate choice + fps scale) for [mediaId], return the file.
     * Validation runs on the fps-SCALED cues: a correctable
     * 23.976-on-25 candidate passes, an uncorrectable wrong cut
     * (cues minutes past the end, or ending minutes before it —
     * Backrooms) is rejected so callers move on to the next
     * candidate. This single-candidate path is what try-next
     * loops over, so a span mismatch must throw here or the
     * first mismatched candidate is applied while a matching
     * one sits later in the order. [downloadBestFit] is the
     * soft path: it compares several and keeps the best even
     * when every candidate mismatches (diagnostics then warns).
     */
    suspend fun download(
        ctx: Context, result: SubtitleResult, mediaId: String,
        durationMs: Long = 0L, videoFps: Double = 0.0,
        rejectSpanMismatch: Boolean = true
    ): File = downloadMutex.withLock {
        downloadCandidate(ctx, result, mediaId, durationMs,
            videoFps, remember = true,
            rejectSpanMismatch = rejectSpanMismatch).file }

    /**
     * Winner among downloaded candidates: a duration-matching
     * candidate ALWAYS beats a span-mismatched one (cues ending
     * minutes before the film = wrong cut), whatever the other
     * score terms say; within a tier the composite score decides.
     * A mismatched candidate can still win when nothing matching
     * was downloaded — some subtitle with a plain warning beats
     * none. Pure / unit-tested.
     */
    fun pickWinner(tried: List<DownloadedSubtitle>):
            DownloadedSubtitle? =
        tried.filter { !it.fit.spanMismatch }
            .maxByOrNull { it.score }
            ?: tried.maxByOrNull { it.score }

    /**
     * Download several ranked candidates and keep the one whose
     * actual cues fit this film best (duration span, density,
     * coverage — see SubtitleEngine.cueFit), instead of the first
     * one that merely parses. First-that-parses is how Love got a
     * 23.976 file ending 3 min past a 25fps-timed film. Only the
     * winner is remembered; loser files are removed and the
     * previous subtitle slot is never clobbered by a rejected
     * candidate. [excludeIds] skips the currently-showing
     * candidate (auto-fallback). [positionMs] rewards a candidate
     * with a line near the playhead. Throws the last error when
     * every candidate fails; the current subtitle stays untouched.
     */
    suspend fun downloadBestFit(
        ctx: Context, candidates: List<SubtitleResult>,
        mediaId: String, durationMs: Long = 0L,
        videoFps: Double = 0.0, maxTry: Int = 6,
        excludeIds: Set<String> = emptySet(),
        positionMs: Long = -1L,
        /** True when this attempt is no longer what the user
         *  wants (a language pick, a new film). Checked between
         *  candidates so a superseded search stops instead of
         *  downloading the whole list while the pick waits on
         *  [downloadMutex] (v2.8.6). */
        shouldStop: () -> Boolean = { false }
    ): DownloadedSubtitle = downloadMutex.withLock {
        downloadBestFitLocked(ctx, candidates, mediaId,
            durationMs, videoFps, maxTry, excludeIds, positionMs,
            shouldStop)
    }

    private suspend fun downloadBestFitLocked(
        ctx: Context, candidates: List<SubtitleResult>,
        mediaId: String, durationMs: Long = 0L,
        videoFps: Double = 0.0, maxTry: Int = 6,
        excludeIds: Set<String> = emptySet(),
        positionMs: Long = -1L,
        shouldStop: () -> Boolean = { false }
    ): DownloadedSubtitle = withContext(Dispatchers.IO) {
        val preExisting = (SubtitleMemory.downloaded(ctx, mediaId)
            .values.map { it.absolutePath } +
            listOfNotNull(SubtitleMemory.get(ctx, mediaId)
                ?.absolutePath)).toSet()
        val tried = ArrayList<DownloadedSubtitle>()
        var lastError: Exception? = null
        for (cand in candidates.distinctBy { it.id }
                .filter { it.id !in excludeIds }.take(maxTry)) {
            if (shouldStop()) break
            val dl = try {
                downloadCandidate(ctx, cand, mediaId, durationMs,
                    videoFps, remember = false,
                    rejectSpanMismatch = false)
            } catch (e: CancellationException) {
                // Never swallow cancellation and keep downloading
                // candidates for a screen/search that is gone.
                throw e
            } catch (e: Exception) {
                lastError = e
                DiagnosticsLog.subtitle(ctx,
                    "candidate lang=${cand.languageId} " +
                        "rejected: " + (e.message ?: "error"))
                continue
            }
            var score = dl.score
            if (positionMs >= 90_000L) {
                score += if (SubtitleEngine.hasCueNear(
                        dl.fit.scaledCues, positionMs, 180_000L))
                    10.0 else -20.0
            }
            tried += dl.copy(score = score)
            // Excellent fit; save network. A span-mismatched
            // candidate must never stop the search: Backrooms'
            // wrong-cut cues scored ~91 on density/coverage alone
            // and, with release points, broke out before a
            // duration-matching candidate was even downloaded.
            if (dl.score >= 104.0 && !dl.fit.spanMismatch) break
        }
        // Auto-fallback contract: when a playhead position is
        // given, only a candidate with a line near it may win —
        // otherwise nothing is remembered and the current
        // subtitle stays exactly as it was.
        val eligible = if (positionMs >= 90_000L) tried.filter {
            SubtitleEngine.hasCueNear(it.fit.scaledCues,
                positionMs, 180_000L) } else tried
        if (eligible.isEmpty() && tried.isNotEmpty()) {
            tried.filter { it.file.absolutePath !in preExisting }
                .forEach { runCatching { it.file.delete() } }
            throw SubtitleException(
                "No other subtitle has lines near this point. " +
                    "Your current subtitle was kept.")
        }
        // Superseded while the mutex was held: remember NOTHING
        // (the old path wrote the per-language slot and the
        // SubtitleChoice record for a language the user had
        // already moved off), and drop what this attempt fetched.
        if (shouldStop()) {
            tried.filter { it.file.absolutePath !in preExisting }
                .forEach { runCatching { it.file.delete() } }
            throw SubtitleException(
                "Subtitle download stopped — a newer choice won.")
        }
        val winner = pickWinner(eligible) ?: run {
            val err = lastError as? SubtitleException
                ?: SubtitleException(
                    "No subtitle candidate fit this film. " +
                        "Your current subtitle was kept.")
            throw err
        }
        // Remove loser downloads (never a pre-existing file, which
        // may be the subtitle still showing).
        tried.filter { it.file.absolutePath !=
                winner.file.absolutePath &&
                it.file.absolutePath !in preExisting }
            .forEach { runCatching { it.file.delete() } }
        rememberWinner(ctx, mediaId, winner, videoFps)
        DiagnosticsLog.subtitle(ctx,
            "applied lang=${winner.result.languageId} " +
                "cues=${winner.fit.scaledCues.size} " +
                "fit=${"%.0f".format(winner.score)} " +
                "scale=${"%.3f".format(winner.fit.scale)}" +
                if (winner.fit.spanMismatch)
                    " span-mismatch" else "")
        winner
    }

    /**
     * Remember a validated winner: per-language downloaded slot
     * and candidate choice + fps scale ONLY. A download is not a
     * user choice: it must not write the explicit selection, the
     * "latest" slot, the subtitles-off flag or the active delay
     * language. Those belong to the apply path (sheet tap /
     * library pick / auto-apply), which knows whether the user
     * actually chose this language. The old version wrote all
     * of them here, so any English auto-download/auto-fallback
     * silently became the remembered language and Arabic flipped
     * to English on reopen.
     */
    private fun rememberWinner(ctx: Context, mediaId: String,
                               dl: DownloadedSubtitle,
                               videoFps: Double) {
        val iso = SubtitleMemory.normalizeLang(dl.result.languageId)
            ?: dl.result.languageId
        SubtitleMemory.rememberForLanguage(ctx, mediaId, dl.file, iso)
        SubtitleChoice.remember(ctx, mediaId, SubtitleChoice.Choice(
            candidateId = dl.result.id,
            releaseName = dl.result.releaseName,
            filePath = dl.file.absolutePath,
            scale = dl.fit.scale,
            // Caller-supplied fps wins; when the caller could not
            // supply one (undeclared stream fps), persist the
            // span/scale-inferred value so reopening and
            // diagnostics do not fall back to a bare unknown.
            subFps = effectiveFps(dl.result).takeIf { it > 0 }
                ?: dl.fit.effectiveSubFps,
            videoFps = normalizeFps(videoFps).takeIf { it > 0 }
                ?: dl.fit.effectiveVideoFps, language = iso))
    }

    private suspend fun downloadCandidate(
        ctx: Context, result: SubtitleResult, mediaId: String,
        durationMs: Long, videoFps: Double, remember: Boolean,
        rejectSpanMismatch: Boolean = false
    ): DownloadedSubtitle = withContext(Dispatchers.IO) {
        var bytes = httpGet(result.downloadLink)
        val isGzip = bytes.size >= 2 &&
            bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        if (isGzip || result.downloadLink.contains(".gz", ignoreCase = true)) {
            bytes = try {
                GZIPInputStream(bytes.inputStream()).use { readCapped(it, MAX_BYTES) }
            } catch (e: IOException) {
                throw SubtitleException(
                    "The downloaded subtitle could not be unpacked. Try another one.")
            }
        }
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() &&
            bytes[1] == 'K'.code.toByte()) {
            // Unzip: take the first subtitle entry inside.
            var extracted: ByteArray? = null
            runCatching {
                ZipInputStream(bytes.inputStream()).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val n = entry.name.lowercase()
                        if (!entry.isDirectory && listOf(".srt", ".vtt", ".ass", ".ssa", ".ttml")
                                .any { n.endsWith(it) }) { extracted = readCapped(zip, MAX_BYTES); break }
                        entry = zip.nextEntry
                    }
                }
            }
            bytes = extracted ?: throw SubtitleException(
                "That subtitle .zip had no subtitle file inside. Try another one.")
        }
        if (bytes.isEmpty()) {
            throw SubtitleException("That subtitle download was empty. Try another one.")
        }
        val text = decodeSubtitleText(bytes)
        // Validate by actually parsing, not by sniffing for "-->":
        // a file can contain an arrow yet yield zero usable cues
        // (wrong encoding, sign-only ASS, HTML error page), which
        // toasted "subtitles on" with no lines ever shown. Throwing
        // here makes the caller try the next candidate.
        val cues = SubtitleEngine.parse(text)
        if (cues.size < 3 || cues.map { it.text }.distinct().size < 2 ||
            cues.last().endMs <= cues.first().startMs) {
            throw SubtitleException(
                "That download was not a readable subtitle. Try another one.")
        }
        // Fit against the film when its duration is known, on the
        // fps-scaled cues: signs-only, wrong-episode and
        // minutes-past-the-end files pass the parse check above
        // yet show wrong/no lines during dialogue. Rejecting here
        // makes the caller try the next ranked candidate, and the
        // measured fit scores this candidate against the others.
        SubtitleEngine.qualityRejection(cues, result.languageId,
            durationMs)?.let { throw SubtitleException(
            "That subtitle was rejected: $it. Trying another one.") }
        val cueFit = SubtitleEngine.cueFit(
            cues, durationMs, effectiveFps(result), videoFps)
        if (durationMs > 0) {
            val verdict = SubtitleEngine.validate(
                cueFit.scaledCues, durationMs)
            // A lone span mismatch (ends minutes early, everything
            // else fine) is only a hard reject on the
            // single-candidate/try-next path; best-fit keeps it as
            // a heavily penalised fallback (see pickWinner).
            if (!verdict.ok && (rejectSpanMismatch ||
                    !verdict.spanMismatch))
                throw SubtitleException(
                    "That subtitle doesn't fit this film " +
                        "(${verdict.reason}). Trying another one.")
        }
        // Extension from content, not the server's claim (an .srt
        // that is really ASS must be saved as what it is).
        val ext = when {
            text.contains("[Script Info]") || text.contains("[Events]") -> "ass"
            text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                .startsWith("WEBVTT") -> "vtt"
            text.contains("<tt") -> "ttml"
            else -> result.format.lowercase()
                .takeIf { it in setOf("srt", "vtt", "ass", "ssa", "ttml") }
                ?: "srt"
        }
        val dir = File(ctx.filesDir, "subtitles").apply { mkdirs() }
        val safeRelease = result.releaseName
            .replace(Regex("""[^A-Za-z0-9._-]+"""), "_").take(48).trim('_')
            .ifBlank { "subtitle" }
        val safeLang = SafePaths.fileName(result.languageId, "und", 12)
        // Candidate id in the name: two candidates with the same
        // release name must not overwrite each other (best-fit
        // comparison, try-next cycling). The hash16_lang_ prefix
        // shape the Captions sheet scans for is unchanged.
        val idTag = SecureStore.sha256Hex(result.id).take(8)
        val file = SafePaths.child(dir,
            "${SecureStore.sha256Hex(mediaId).take(16)}_" +
                "${safeLang}_${idTag}_$safeRelease.$ext",
            "subtitle.$ext")
        // Atomic replace: this path may be the subtitle already
        // remembered/showing, and a crash or full disk mid-write
        // must not leave it truncated.
        val tmpFile = File(dir, file.name + ".tmp-" +
            System.nanoTime())
        try {
            tmpFile.writeText(text, Charsets.UTF_8)
            if (!tmpFile.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmpFile.delete()
            }
        } catch (e: Exception) {
            tmpFile.delete()
            throw e
        }
        // Composite candidate score: measured cue fit dominates;
        // exact-hash and release match help; hearing-impaired
        // loses; downloads are a capped tiebreak only.
        val score = cueFit.score +
            (if (result.exactSync) 12.0 else 0.0) +
            minOf(15.0, releaseScore(releaseHint(mediaId),
                result.releaseName + " " + result.fileName) * 1.5) +
            (if (result.hearingImpaired) -8.0 else 0.0) +
            minOf(3.0, kotlin.math.log10(
                result.downloads.coerceAtLeast(1).toDouble()) * 0.5)
        val dl = DownloadedSubtitle(file, result, cueFit, score)
        if (remember) {
            rememberWinner(ctx, mediaId, dl, videoFps)
            DiagnosticsLog.subtitle(ctx,
                "applied lang=${result.languageId} " +
                    "cues=${cueFit.scaledCues.size} " +
                    "fit=${"%.0f".format(score)} " +
                    "scale=${"%.3f".format(cueFit.scale)}")
        }
        dl
    }

    /**
     * Decode subtitle bytes: honour BOMs, accept strict UTF-8, and
     * fall back to Windows-1256 (the usual encoding of Arabic .srt
     * files on OpenSubtitles) before giving up with replacement chars.
     */
    fun decodeSubtitleText(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xFE.toByte()) {
            return String(bytes, Charsets.UTF_16LE).trimStart('\uFEFF')
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() &&
            bytes[1] == 0xFF.toByte()) {
            return String(bytes, Charsets.UTF_16BE).trimStart('\uFEFF')
        }
        // UTF-16 without a BOM (some English .srt/.ass exports):
        // NULs are valid UTF-8, so strict decoding "succeeds" and
        // every timestamp is NUL-separated garbage -> zero cues.
        if (bytes.size >= 4) {
            val pairs = minOf(bytes.size / 2, 512)
            var nulOdd = 0; var nulEven = 0
            for (i in 0 until pairs) {
                if (bytes[2 * i] == 0.toByte()) nulEven++
                if (bytes[2 * i + 1] == 0.toByte()) nulOdd++
            }
            if (nulOdd > pairs / 4 && nulEven == 0)
                return String(bytes, Charsets.UTF_16LE).trimStart('\uFEFF')
            if (nulEven > pairs / 4 && nulOdd == 0)
                return String(bytes, Charsets.UTF_16BE).trimStart('\uFEFF')
        }
        val strictUtf8 = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        try {
            return strictUtf8.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: Exception) { /* fall through to legacy */ }
        // Almost-UTF-8: a couple of stray bytes in a big file keep
        // the readable UTF-8 text instead of garbling everything
        // through a legacy code page (reference JS step 4).
        val lenient = String(bytes, Charsets.UTF_8)
        val broken = lenient.count { it == '\uFFFD' }
        if (broken in 1..2 && bytes.size > 1000) return lenient
        // Legacy single-byte: decode both ways, pick Arabic only
        // when the 1256 reading actually yields Arabic letters
        // (reference JS rtlShare >= 2%); a Latin 1252 file with
        // accents must not become Arabic-looking garbage.
        return try {
            val arabic = String(bytes, Charset.forName("windows-1256"))
            val rtl = arabic.count { it.code in 0x0590..0x08FF ||
                it.code in 0xFB1D..0xFDFF || it.code in 0xFE70..0xFEFF }
            if (arabic.isNotEmpty() &&
                rtl.toDouble() / arabic.length >= 0.02) arabic
            else String(bytes, Charset.forName("windows-1252"))
        } catch (e2: Exception) { lenient }
    }

    // ---- HTTP ---------------------------------------------------------------

    /** Blocking HTTP, ALWAYS off the caller's thread: the
     *  withContext(IO) here is the guarantee, not each caller's
     *  dispatcher — a future main-thread caller cannot freeze
     *  the UI for the 15s+20s timeouts. (search/download
     *  already ran on IO; this makes it structural.) */
    private suspend fun httpGet(url: String): ByteArray =
        withContext(Dispatchers.IO) { httpGetBlocking(url) }

    private fun httpGetBlocking(url: String): ByteArray {
        val conn = try {
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 12_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json, */*")
                // The .gz subtitle payload is gzip as a file, not as
                // transport encoding; keep the two separate.
                setRequestProperty("Accept-Encoding", "identity")
            }
        } catch (e: Exception) {
            throw SubtitleException("Could not reach OpenSubtitles. Check your connection.")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                runCatching { conn.errorStream?.close() }
                throw SubtitleException(when (code) {
                    401, 403 -> "OpenSubtitles refused the request " +
                        "(HTTP $code). It may be rate-limiting; try again later."
                    404 -> "OpenSubtitles found nothing for this search (HTTP 404)."
                    429 -> "OpenSubtitles is rate-limiting requests. " +
                        "Wait a minute and try again."
                    in 500..599 -> "OpenSubtitles is having server trouble " +
                        "(HTTP $code). Try again later."
                    else -> "OpenSubtitles request failed (HTTP $code)."
                })
            }
            return conn.inputStream.use { readCapped(it, MAX_BYTES) }
        } catch (e: SubtitleException) {
            throw e
        } catch (e: UnknownHostException) {
            throw SubtitleException(
                "No internet connection, or OpenSubtitles can't be reached.")
        } catch (e: SocketTimeoutException) {
            throw SubtitleException(
                "OpenSubtitles took too long to reply. Check your connection and try again.")
        } catch (e: IOException) {
            throw SubtitleException(
                "Could not reach OpenSubtitles. Check your connection and try again.")
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * VLC-style subtitle engine: external/downloaded subtitles are parsed
 * by SeB itself and rendered by SeB's own overlay, attached to the
 * currently playing media like a VLC slave input. This deliberately
 * bypasses Media3 text-track selection + SubtitleView, which proved
 * unreliable here (downloaded subs "applied" but never showed:
 * selection forcing raced track reporting on weak devices, and
 * replaceMediaItem re-prepared the whole item). Parsing/rendering
 * ourselves makes download -> visible immediate, delay instant
 * (offset, no re-attach), and style/position fully ours.
 */
object SubtitleEngine {
    enum class CueLang { AR, EN, OTHER }

    /** Script of the cue text (Instinct switch-fix): Arabic block
     *  vs Latin letters, sampled. A downloaded file whose script
     *  is not the asked language must never be applied as it. */
    /** Majority script: Arabic / Latin / other (Armenian,
     *  Cyrillic, Hebrew, Greek, CJK...). Low floor kept: a
     *  short Arabic file (even one cue, ~15 letters) must
     *  still read as Arabic, or an English ask would wrongly
     *  accept it and an Arabic ask would wrongly reject it. */
    fun scriptOf(text: String): CueLang {
        var ar = 0; var latin = 0; var other = 0
        for (ch in text) {
            val c = ch.code
            when {
                c in 0x0600..0x06FF || c in 0x0750..0x077F ||
                c in 0xFB50..0xFDFF || c in 0xFE70..0xFEFF -> ar++
                ch in 'a'..'z' || ch in 'A'..'Z' ||
                c in 0x00C0..0x024F -> latin++
                c in 0x0400..0x04FF || c in 0x0530..0x058F ||
                c in 0x0590..0x05FF || c in 0x0370..0x03FF ||
                c in 0x4E00..0x9FFF -> other++
            }
            if (ar + latin + other > 4000) break
        }
        return when {
            ar >= 5 && ar >= latin && ar >= other -> CueLang.AR
            latin >= 5 && ar == 0 && latin >= other -> CueLang.EN
            else -> CueLang.OTHER
        }
    }

    fun langOfCues(cues: List<Cue>): CueLang =
        scriptOf(cues.take(200).joinToString(" ") { it.text })

    /** Strict only for ar/en asks; other languages pass (script
     *  alone cannot prove e.g. Armenian vs Russian reliably). */
    /** Instinct quality gate: reject bad files, try next candidate.
     *  Gap limit 60s not 6s: real films have >6s dialogue gaps
     *  (trial gap was 6.98s in a good Arabic file). */
    fun arabicRatio(cues: List<Cue>): Double {
        var ar = 0; var letters = 0
        for (c in cues) for (ch in c.text) {
            if (!ch.isLetter()) continue
            letters++
            val b = ch.code
            if (b in 0x0600..0x06FF || b in 0x0750..0x077F ||
                b in 0x08A0..0x08FF || b in 0xFB50..0xFDFF ||
                b in 0xFE70..0xFEFF) ar++
        }
        return if (letters == 0) 0.0 else ar.toDouble() / letters
    }
    /** A file at or above this share of Arabic letters IS an
     *  Arabic file. Measured on the whole file, letters only, so
     *  it is the same number for both directions: an English file
     *  asks for Arabic and scores ~0%, an Arabic file asked for
     *  as English scores ~90%+. 30% leaves room for a real
     *  Arabic file with English signage, song titles or
     *  transliterated names, and no English file can reach it. */
    private const val ARABIC_FILE_MIN_RATIO = 0.30

    /** THE language gate (v2.8.6): one measurement, both
     *  directions, one place. This used to exist three times in
     *  three shapes - an Arabic-ratio check inside
     *  [qualityRejection] (download path only), a script check in
     *  the Captions sheet that ran AFTER the file had already been
     *  saved into the language slot, and nothing at all on the
     *  apply path - so a wrong-language file could be stored as
     *  the Arabic download and then re-applied from that slot
     *  forever. Every accept path now asks this, before anything
     *  is written. Returns the reason, or null when the file may
     *  be shown as [code3]. Only ar/en can be proven by script;
     *  other languages pass (see [scriptOf]). */
    fun languageRejection(cues: List<Cue>, code3: String): String? {
        if (cues.isEmpty()) return null
        val req = code3.trim().lowercase()
        val r = arabicRatio(cues)
        val pct = (r * 100).toInt()
        return when {
            req in setOf("ara", "ar") && r < ARABIC_FILE_MIN_RATIO ->
                "text is not Arabic (arabic letters $pct% of the file)"
            req in setOf("eng", "en") && r >= ARABIC_FILE_MIN_RATIO ->
                "text is Arabic, not English (arabic letters " +
                    "$pct% of the file)"
            else -> null
        }
    }

    fun qualityRejection(cues: List<Cue>, code3: String,
                         durationMs: Long): String? {
        if (durationMs > 600_000L && cues.size < 20)
            return "only ${cues.size} cues"
        if (cues.isNotEmpty() && durationMs > 600_000L &&
            cues.maxOf { it.endMs } - cues.minOf { it.startMs } < 60_000L)
            return "covers only a minute of the film"
        languageRejection(cues, code3)?.let { return it }
        // No hard gap rejection: real films have minutes-long
        // dialogue-free stretches (Prestige trial: good English
        // file rejected for a 229s gap, Arabic never arrived).
        // Span/fit scoring already penalises wrong cuts. A gap is
        // NEVER a reason to reject a file (v2.8.5 rule, kept).
        return null
    }

    /** Yes/no form of [languageRejection]; the reason text lives
     *  there only, so the two can never disagree. */
    fun cuesMatchLanguage(cues: List<Cue>, code3: String): Boolean =
        languageRejection(cues, code3) == null
    data class Cue(val startMs: Long, val endMs: Long, val text: String,
                   val align: String = "center",
                   val positionPct: Float? = null,
                   val linePct: Float? = null,
                   val sizePct: Float = 100f,
                   val vertical: String? = null)

    // SRT/VTT timing. Relaxed on purpose: 1-3 digit hours, 1-2 digit
    // minutes/seconds ("0:0:1,000"), '.' ',' or ':' before the
    // fraction, and "->"/"-->" arrows all occur in real downloads;
    // the strict form silently yielded zero cues for such files.
    // Groups: h?,m,s,frac, h?,m,s,frac (h absent = MM:SS form).
    private val timeRx = Regex(
        """(?:(\d{1,3}):)?(\d{1,2}):(\d{1,2})(?:[,.:](\d{1,3}))?\s*-+>\s*(?:(\d{1,3}):)?(\d{1,2}):(\d{1,2})(?:[,.:](\d{1,3}))?""")
    private val assTimeRx = Regex(
        """(\d+):(\d{1,2}):(\d{1,2})[.,](\d{1,3})""")
    private val microDvdRx = Regex("""^\{(\d+)\}\{(\d+)\}(.*)$""")
    private val mpl2Rx = Regex("""^\[(\d+)\]\[(\d+)\](.*)$""")
    private val tagRx = Regex("""<[^>]+>|\{\\[^}]*\}""")

    private fun ms(h: String, m: String, s: String, frac: String): Long =
        h.toLong() * 3_600_000 + m.toLong() * 60_000 + s.toLong() * 1000 +
            frac.padEnd(3, '0').take(3).toLong()

    private fun clean(raw: String): String = raw
        .replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
        .replace(tagRx, "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
        .replace(Regex("&#(x?[0-9a-fA-F]+);")) { m ->
            val v = m.groupValues[1]
            val code = if (v.startsWith("x", true))
                v.drop(1).toIntOrNull(16) else v.toIntOrNull()
            if (code != null && code in 1..0x10FFFF &&
                code !in 0xD800..0xDFFF)
                String(Character.toChars(code)) else m.value }
        .lines().map { it.trim() }.filter { it.isNotBlank() }
        .joinToString("\n").trim()

    /** First-strong-letter direction (reference JS
     *  detectDirection / dir=auto rule): Arabic line with an
     *  English name stays RTL, English line in an Arabic file
     *  stays LTR. Null = no letters (digits/dashes/music). */
    fun detectDirection(text: String): String? {
        for (ch in text) {
            val c = ch.code
            if (c in 0x0591..0x05F4 || c in 0x0620..0x064A ||
                c in 0x066E..0x06D3 || c == 0x06D5 ||
                c in 0x06E5..0x06EF || c in 0x06FA..0x06FC ||
                c in 0x0710..0x074A || c in 0x0750..0x077F ||
                c in 0x0780..0x07B1 || c in 0x0860..0x08FF ||
                c in 0xFB1D..0xFDFD || c in 0xFE70..0xFEFC)
                return "rtl"
            if (ch in 'A'..'Z' || ch in 'a'..'z' ||
                c in 0x00C0..0x024F || c in 0x0370..0x058F)
                return "ltr"
        }
        return null
    }

    /** Parse SRT / WebVTT / ASS / SSA / TTML / MicroDVD / MPL2. */
    fun parse(text: String): List<Cue> {
        val t = text.trimStart('\uFEFF').replace("\r\n", "\n").replace('\r', '\n')
        val out = ArrayList<Cue>()
        val isAss = t.contains("Dialogue:", ignoreCase = true) &&
            (t.contains("[Events]", ignoreCase = true) ||
                t.contains("[Script Info]", ignoreCase = true))
        val isTtml = Regex("""<tt[\s>]""", RegexOption.IGNORE_CASE)
            .containsMatchIn(t)
        when {
            isAss -> {
                // ASS/SSA Dialogue lines; field order from the
                // [Events] Format: line ONLY (the [V4+ Styles]
                // Format: line must not reset the indices).
                var startIdx = 1; var endIdx = 2; var textIdx = 9
                var fieldCount = 10
                var section = ""
                t.lines().forEach { rawLine ->
                    val line = rawLine.trim()
                    when {
                        line.startsWith("[") -> section = line.lowercase()
                        (section == "[events]" || section.isEmpty()) &&
                            line.startsWith("Format:", true) &&
                            line.contains("Start", true) -> {
                            val f = line.substringAfter(':').split(',')
                                .map { it.trim().lowercase() }
                            startIdx = f.indexOf("start").takeIf { it >= 0 } ?: 1
                            endIdx = f.indexOf("end").takeIf { it >= 0 } ?: 2
                            textIdx = f.indexOf("text").takeIf { it >= 0 } ?: 9
                            fieldCount = f.size
                        }
                        line.startsWith("Dialogue:", true) -> {
                            // Text last (normal): keep its commas.
                            // Text elsewhere: plain split, or the
                            // timing fields after it are swallowed.
                            val parts = if (textIdx >= fieldCount - 1)
                                line.substringAfter(':')
                                    .split(',', limit = textIdx + 1)
                            else line.substringAfter(':').split(',')
                            if (parts.size > textIdx) {
                                val st = assTimeRx.find(parts.getOrNull(startIdx) ?: "")
                                val en = assTimeRx.find(parts.getOrNull(endIdx) ?: "")
                                val body = clean(parts[textIdx])
                                if (st != null && en != null && body.isNotBlank()) {
                                    val g = st.groupValues; val h = en.groupValues
                                    out += Cue(
                                        ms(g[1], g[2], g[3], g[4]),
                                        ms(h[1], h[2], h[3], h[4]), body)
                                }
                            }
                        }
                    }
                }
            }
            isTtml -> {
                // Basic TTML: <p begin=".." end="..">text</p>
                val pRx = Regex(
                    """<p[^>]*\bbegin="([^"]+)"[^>]*\bend="([^"]+)"[^>]*>(.*?)</p>""",
                    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                fun ttmlMs(v: String): Long? {
                    // Clock form 00:00:01.000 or offset form 1.5s/1500ms.
                    val clock = assTimeRx.find(v)
                    if (clock != null) {
                        val g = clock.groupValues
                        return ms(g[1], g[2], g[3], g[4])
                    }
                    val off = Regex("""^([\d.]+)\s*(ms|s|m|h)$""")
                        .find(v.trim()) ?: return null
                    val n = off.groupValues[1].toDoubleOrNull() ?: return null
                    return when (off.groupValues[2]) {
                        "ms" -> n.toLong()
                        "s" -> (n * 1000).toLong()
                        "m" -> (n * 60_000).toLong()
                        else -> (n * 3_600_000).toLong()
                    }
                }
                pRx.findAll(t).forEach { m ->
                    val st = ttmlMs(m.groupValues[1])
                    val en = ttmlMs(m.groupValues[2])
                    val body = clean(m.groupValues[3].replace(
                        Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n"))
                    if (st != null && en != null && body.isNotBlank())
                        out += Cue(st, en, body)
                }
            }
            t.lineSequence().any { microDvdRx.matches(it.trim()) } -> {
                // MicroDVD {startFrame}{endFrame}text|line2. A first
                // {1}{1}<fps> line declares the frame rate.
                var fps = 23.976
                t.lines().forEach { rawLine ->
                    val m = microDvdRx.find(rawLine.trim())
                        ?: return@forEach
                    val body = clean(m.groupValues[3].replace('|', '\n'))
                    val declared = body.toDoubleOrNull()
                    if (declared != null && declared in 10.0..60.0 &&
                        m.groupValues[1] == m.groupValues[2]) {
                        fps = declared; return@forEach
                    }
                    if (body.isNotBlank()) out += Cue(
                        (m.groupValues[1].toLong() * 1000 / fps).toLong(),
                        (m.groupValues[2].toLong() * 1000 / fps).toLong(), body)
                }
            }
            t.lineSequence().any { mpl2Rx.matches(it.trim()) } -> {
                // MPL2 [startDecisec][endDecisec]text|line2.
                t.lines().forEach { rawLine ->
                    val m = mpl2Rx.find(rawLine.trim()) ?: return@forEach
                    val body = clean(m.groupValues[3].replace('|', '\n'))
                    if (body.isNotBlank()) out += Cue(
                        m.groupValues[1].toLong() * 100,
                        m.groupValues[2].toLong() * 100, body)
                }
            }
            else -> {
                // SRT / WebVTT, line-based (reference JS): cues
                // with NO blank line between them and missing cue
                // numbers still parse; WEBVTT/NOTE/STYLE/REGION
                // blocks are dropped; a cue number right before a
                // timing line is not subtitle text.
                var curStart = -1L; var curEnd = -1L
                var curAlign = "center"; var curPos: Float? = null
                var curLine: Float? = null; var curSize = 100f
                var curVertical: String? = null
                val curLines = ArrayList<String>()
                var skipBlock = false
                fun flush() {
                    if (curStart >= 0) {
                        val body = clean(curLines.joinToString("\n"))
                        if (body.isNotBlank())
                            out += Cue(curStart, curEnd, body, curAlign,
                                curPos, curLine, curSize, curVertical)
                    }
                    curStart = -1L; curLines.clear()
                    curAlign = "center"; curPos = null; curLine = null
                    curSize = 100f; curVertical = null
                }
                val allLines = t.lines()
                for (i in allLines.indices) {
                    val line = allLines[i]
                    val trimmed = line.trim()
                    val m = timeRx.find(line)
                    if (m != null && line.contains("->")) {
                        flush(); skipBlock = false
                        val g = m.groupValues
                        curStart = ms(g[1].ifBlank { "0" }, g[2], g[3],
                            g[4].ifBlank { "0" })
                        curEnd = ms(g[5].ifBlank { "0" }, g[6], g[7],
                            g[8].ifBlank { "0" })
                        // WebVTT cue settings after the end time:
                        // align/position/line/size/vertical apply
                        // in the overlay (audit FAIL fix).
                        val settings = line.substring(m.range.last + 1)
                        for (tok in settings.trim().split(Regex("\\s+"))) {
                            val kv = tok.split(":", limit = 2)
                            if (kv.size != 2) continue
                            val v = kv[1].trim()
                            when (kv[0].lowercase()) {
                                "align" -> curAlign = when (v.lowercase()) {
                                    "start", "left" -> "start"
                                    "end", "right" -> "end"
                                    else -> "center" }
                                "position" -> curPos = v.removeSuffix("%")
                                    .toFloatOrNull()?.coerceIn(0f, 100f)
                                "line" -> curLine = v.removeSuffix("%")
                                    .toFloatOrNull()?.coerceIn(0f, 100f)
                                "size" -> curSize = v.removeSuffix("%")
                                    .toFloatOrNull()?.coerceIn(10f, 100f) ?: 100f
                                "vertical" -> curVertical =
                                    v.lowercase().takeIf { it == "rl" || it == "lr" }
                            }
                        }
                        continue
                    }
                    if (trimmed.isEmpty()) { flush(); skipBlock = false; continue }
                    if (curStart < 0 && (trimmed.startsWith("WEBVTT", true) ||
                        Regex("^(NOTE|STYLE|REGION)(\\s|$)",
                            RegexOption.IGNORE_CASE).containsMatchIn(trimmed))) {
                        skipBlock = true; continue
                    }
                    if (skipBlock) continue
                    if (trimmed.all { it.isDigit() }) {
                        val next = allLines.getOrNull(i + 1) ?: ""
                        if (curStart < 0 || curLines.isEmpty() ||
                            next.contains("->")) { flush(); continue }
                    }
                    if (curStart >= 0) curLines += line
                }
                flush()
            }
        }
        return normalizeCues(out)
    }

    /**
     * Sort, drop invalid/duplicate cues, and undo a whole-hour
     * broadcast offset. Some releases time every cue from 01:00:00
     * (or 10:00:00); applied as-is they show nothing for the first
     * hour. Only shifted when the first of many cues sits within
     * 10 min after a whole hour, so a film whose first dialogue is
     * genuinely late (e.g. 1:23:00) is untouched.
     */
    fun normalizeCues(cues: List<Cue>): List<Cue> {
        var list = cues.filter { it.text.isNotBlank() }
            .map { c -> when {
                c.endMs < c.startMs ->
                    c.copy(startMs = c.endMs, endMs = c.startMs)
                c.endMs == c.startMs -> c.copy(endMs = c.startMs + 1000L)
                else -> c } }
            .filter { it.endMs > it.startMs }
            .distinctBy { Triple(it.startMs, it.endMs, it.text) }
            .sortedWith(compareBy<Cue> { it.startMs }.thenBy { it.endMs })
        val first = list.firstOrNull() ?: return list
        if (list.size >= 20 && first.startMs >= 55 * 60_000L &&
            first.startMs % 3_600_000L <= 10 * 60_000L) {
            val shift = (first.startMs / 3_600_000L) * 3_600_000L
            if (shift > 0) list = list.map {
                it.copy(startMs = it.startMs - shift,
                    endMs = it.endMs - shift)
            }
        }
        return polishCues(list)
    }

    /**
     * Anti-flicker polish, applied once at parse: merge the same
     * line repeated back-to-back (rapid duplicates blinked on/off
     * between copies), and give every cue a minimum 800ms display
     * so a 150ms flash cue is actually readable. Extension is
     * capped at the next cue's start so a stretched cue can never
     * resurface after the next line. Exact windows are otherwise
     * untouched (a normal 2s cue keeps its exact end).
     */
    fun polishCues(cues: List<Cue>): List<Cue> {
        if (cues.isEmpty()) return cues
        val merged = ArrayList<Cue>(cues.size)
        for (cue in cues) {
            val prev = merged.lastOrNull()
            if (prev != null &&
                prev.text.equals(cue.text, ignoreCase = true) &&
                cue.startMs <= prev.endMs + 300L) {
                merged[merged.lastIndex] = prev.copy(
                    endMs = maxOf(prev.endMs, cue.endMs))
            } else merged += cue
        }
        return merged.mapIndexed { i, cue ->
            // Cap absurd durations: a malformed cue ending hours
            // later (or a merged repeat chain) stayed frozen on
            // screen for the rest of the film. 90s is beyond any
            // real dialogue/sign cue.
            val cappedCue = if (cue.endMs > cue.startMs + 90_000L)
                cue.copy(endMs = cue.startMs + 90_000L) else cue
            val minEnd = cappedCue.startMs + 800L
            if (cappedCue.endMs >= minEnd) cappedCue else {
                val nextStart = merged.getOrNull(i + 1)?.startMs
                val capped = if (nextStart != null &&
                    nextStart > cappedCue.startMs)
                    minOf(minEnd, nextStart) else minEnd
                cappedCue.copy(endMs = maxOf(cappedCue.endMs, capped))
            }
        }
    }

    /**
     * Active cue text at [positionMs] (delay already applied).
     * Window is exact: start inclusive, end exclusive, no lookahead
     * and no post-end grace (the old 1.5s/250ms graces made lines
     * linger and masked boundary bugs). The latest-starting active
     * cue wins; scanning back is unbounded so a long cue under many
     * short stacked cues (common in English ASS releases) is still
     * found in the gaps instead of returning blank.
     */
    /** ALL cues active at [positionMs], start order. Overlapping
     *  cues STACK (sign + dialogue both show, reference behaviour);
     *  exact duplicate text+align collapses once. */
    fun activeCues(cues: List<Cue>, positionMs: Long): List<Cue> {
        if (cues.isEmpty() || positionMs < 0) return emptyList()
        // v2.8.0 (Instinct root cause, verified): NEVER break
        // on first startMs > position — one out-of-order cue
        // (credit/ad/resync block, common in downloaded SRTs)
        // hid every later cue forever: fit=98.9, active=false,
        // no line all film. Scan all, return start order.
        val seen = HashSet<String>(); val out = ArrayList<Cue>()
        for (c in cues) {
            if (c.startMs <= positionMs && positionMs < c.endMs &&
                seen.add(cueDedupeKey(c.text))) out += c
        }
        return out.sortedBy { it.startMs }
    }

    /** Cues starting before their predecessor (file disorder). */
    fun unsortedCount(cues: List<Cue>): Int =
        cues.zipWithNext().count { (a, b) -> b.startMs < a.startMs }

    fun activeText(cues: List<Cue>, positionMs: Long): String =
        activeCues(cues, positionMs)
            .joinToString("\n") { SubtitlePosMath.dedupeLines(it.text) }

    /**
     * Active cue with the per-file delay applied. Sign convention
     * (v2.6.6, kept): positive [delayMs] = subtitles LATER, so the
     * cue clock reads position - delay. Negative = earlier.
     */
    fun activeText(cues: List<Cue>, positionMs: Long, delayMs: Long): String =
        activeText(cues, positionMs - delayMs)

    /**
     * Fast active line for the player loop (v2.8.3): [sorted] is
     * sorted by startMs ONCE at load; binary search instead of
     * scanning all 800+ cues 20x/sec on the main thread of a weak
     * phone (touch/loading hang while software-decoding HEVC).
     * [holdMs]: a line that just ended stays up briefly so short
     * inter-cue gaps during speech don't blank the screen.
     */
    fun activeTextFast(sorted: List<Cue>, positionMs: Long,
                       delayMs: Long, holdMs: Long = 900L): String {
        if (sorted.isEmpty()) return ""
        val clock = positionMs - delayMs
        if (clock < 0) return ""
        var lo = 0; var hi = sorted.size - 1; var idx = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid].startMs <= clock) { idx = mid; lo = mid + 1 }
            else hi = mid - 1
        }
        if (idx < 0) return ""
        // Live cues first (code140 stacking root cause): the
        // hold kept the PREVIOUS line for 900ms after its end
        // even when the next cue had already started, so every
        // cue transition with a <900ms gap rendered two stacked
        // dialogue lines. A held cue now shows ONLY when no live
        // cue exists. Overlapping LIVE cues (sign + dialogue)
        // still stack, exact/near duplicates collapse.
        val seen = HashSet<String>(); val liveOut = ArrayList<Cue>()
        var held: Cue? = null
        var i = idx
        while (i >= 0 && sorted[i].endMs > clock - holdMs) {
            val c = sorted[i]
            val live = c.startMs <= clock && clock < c.endMs
            if (live) {
                if (seen.add(cueDedupeKey(c.text))) liveOut += c
            } else if (held == null &&
                clock - c.endMs in 0..holdMs) {
                held = c // latest-ended held cue only
            }
            if (!live && clock - c.endMs > holdMs) break
            i--
        }
        val out = if (liveOut.isNotEmpty()) liveOut.asReversed()
            else listOfNotNull(held)
        return out.joinToString("\n") {
            SubtitlePosMath.dedupeLines(it.text) }
    }

    /**
     * Dual (second-language) subtitle text at [positionMs].
     * The player used to look dual cues up by RAW position
     * (firstOrNull { position in start..end }): the per-file
     * delay the user tuned for the primary track never applied
     * to the dual track, so with any non-zero delay the two
     * languages drifted apart by exactly that delay, and the
     * inclusive end kept a dual line up one tick past its end
     * while the primary had already cleared. Same clock, same
     * sign convention, same [start, end) window as the primary:
     * pass the same delayMs. [dual] is the player's
     * (startMs, endMs, text) triple shape. Pure / unit-tested.
     */
    fun dualActiveText(dual: List<Triple<Long, Long, String>>,
                       positionMs: Long, delayMs: Long = 0L): String {
        if (dual.isEmpty()) return ""
        val clock = positionMs - delayMs
        if (clock < 0) return ""
        // Overlapping dual cues stack like the primary track.
        val seen = HashSet<String>(); val out = ArrayList<String>()
        for (c in dual.sortedBy { it.first }) {
            if (clock >= c.first && clock < c.second &&
                seen.add(c.third))
                out += SubtitlePosMath.dedupeLines(c.third)
        }
        return out.joinToString("\n")
    }

    /** Near-duplicate cue key (code140): the same line from two
     *  tracks/releases differs by dash, case or trailing
     *  punctuation ("- Hello." vs "Hello") and stacked as two
     *  lines. Normalise those away for dedupe only; the first
     *  display form is kept. */
    fun cueDedupeKey(text: String): String = text.lowercase()
        .replace(Regex("[\\p{Punct}]+"), " ")
        .trim().replace(Regex("\\s+"), " ")

    /**
     * Embedded (Media3 onCues) cue texts -> one display string
     * with LINE STRUCTURE PRESERVED. The player used to
     * joinToString(" ") them: a two-line cue and stacked
     * sign+dialogue cues flattened into one run-on line,
     * literal ASS \N breaks and HTML entities showed raw, and
     * the same cue delivered by two text tracks showed twice.
     * Each cue is cleaned like an external cue (tags/entities/
     * \N), exact-duplicate cues collapse, lines keep their
     * order and breaks. Pure / unit-tested.
     */
    fun embeddedCueText(texts: List<String?>): String {
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (raw in texts) {
            val cleaned = clean(raw ?: "")
            if (cleaned.isBlank()) continue
            if (!seen.add(cueDedupeKey(cleaned))) continue
            out += cleaned
        }
        return out.joinToString("\n")
    }

    /** Next cue starting after [positionMs] (delay applied), or null. */
    fun nextCue(cues: List<Cue>, positionMs: Long,
                delayMs: Long = 0L): Cue? {
        val clock = positionMs - delayMs
        return cues.filter { it.startMs > clock }
            .minByOrNull { it.startMs }
    }

    /** Any cue overlapping [positionMs] ± [windowMs] (delay applied). */
    fun hasCueNear(cues: List<Cue>, positionMs: Long,
                   windowMs: Long = 120_000L, delayMs: Long = 0L): Boolean {
        val clock = positionMs - delayMs
        return cues.any {
            it.endMs >= clock - windowMs && it.startMs <= clock + windowMs }
    }

    data class Validation(
        val ok: Boolean, val reason: String, val cueCount: Int,
        val firstMs: Long, val lastMs: Long, val overlapping: Int,
        /** Last cue ends minutes before the film (wrong cut/fps),
         *  beyond any credits allowance. See [spanMismatch]. */
        val spanMismatch: Boolean = false,
        val earlyByMs: Long = 0L)

    data class SpanMismatch(
        val mismatch: Boolean, val earlyByMs: Long,
        val excessMs: Long, val creditsAllowanceMs: Long)

    /** Silent credits / quiet ending a correct subtitle may
     *  legitimately precede: ~2% of runtime, clamped 90-180s. */
    fun creditsAllowanceMs(durationMs: Long): Long =
        if (durationMs <= 0) 0L
        else (durationMs * 2 / 100).coerceIn(90_000L, 180_000L)

    /**
     * Do cues ending at [lastMs] end implausibly early for a film
     * of [durationMs]? Backrooms v2.6.9: 1056 English cues
     * 0:06-1:43:20 on a 1:50:28 film — 7 min early, yet density
     * and coverage looked perfect and the old validate() only
     * rejected ending before the halfway point, so the wrong
     * cut applied silently. A mismatch needs ALL of: film at
     * least 20 min, last cue >3 min before the end, >3% of the
     * runtime early, and >90s beyond the credits allowance —
     * so a correct subtitle ending 2-3 min into the credits of
     * a long film is never flagged. Judged on fps-SCALED cues
     * by callers, so a correctable fps pairing is not a
     * mismatch. Pure / unit-tested.
     */
    fun spanMismatch(lastMs: Long, durationMs: Long): SpanMismatch {
        if (durationMs <= 0 || lastMs <= 0)
            return SpanMismatch(false, 0L, 0L, 0L)
        val early = durationMs - lastMs
        val allowance = creditsAllowanceMs(durationMs)
        val excess = early - allowance
        val mismatch = durationMs >= 20 * 60_000L &&
            early > 180_000L && excess > 90_000L &&
            early.toDouble() / durationMs > 0.03
        return SpanMismatch(mismatch, early.coerceAtLeast(0L),
            excess, allowance)
    }

    /** Plain warning for an applied span-mismatched subtitle,
     *  or null when the span fits. Pure / unit-tested. */
    fun earlyEndWarning(lastMs: Long, durationMs: Long): String? {
        val span = spanMismatch(lastMs, durationMs)
        if (!span.mismatch) return null
        val minutes = Math.round(span.earlyByMs / 60_000.0)
        return "These subtitles end $minutes min before the " +
            "film — likely wrong version. Try next."
    }

    /**
     * Does this cue list plausibly belong to a film of
     * [durationMs]? Catches the silent failures: signs/forced-only
     * files (few cues over a long film), wrong-cut files whose
     * cues end in the first minutes or start after the film ends,
     * and empty parses. Unknown duration only checks parse sanity.
     * Pure / unit-tested.
     */
    fun validate(cues: List<Cue>, durationMs: Long): Validation {
        if (cues.isEmpty()) return Validation(false,
            "no readable lines", 0, 0, 0, 0)
        val first = cues.first().startMs
        val last = cues.last().endMs
        val overlapping = if (durationMs > 0)
            cues.count { it.endMs > 0 && it.startMs < durationMs }
            else cues.size
        val span = spanMismatch(last, durationMs)
        fun bad(reason: String) = Validation(false, reason,
            cues.size, first, last, overlapping,
            span.mismatch, span.earlyByMs)
        if (cues.size < 3 || cues.map { it.text }.distinct().size < 2)
            return bad("only ${cues.size} line(s) — not a full subtitle")
        if (durationMs <= 0) return Validation(true, "looks fine",
            cues.size, first, last, overlapping,
            span.mismatch, span.earlyByMs)
        if (overlapping == 0 || first >= durationMs)
            return bad("lines start at ${formatClock(first)}, " +
                "after this film ends")
        // Signs/forced-only: dialogue films carry hundreds of cues;
        // under ~1 cue per 2 minutes over a long film is not dialogue.
        if (durationMs >= 30 * 60_000L &&
            cues.size < durationMs / 120_000L)
            return bad("only ${cues.size} lines for a " +
                "${durationMs / 60_000} min film — signs-only file")
        // A full dialogue subtitle runs to near the credits; one
        // ending before the halfway point is another title/episode
        // (a 44-min TV episode passed the old quarter check inside
        // the 129-min Love and would show wrong lines for 44 min).
        if (durationMs >= 20 * 60_000L && last < durationMs / 2)
            return bad("lines end at ${formatClock(last)}, " +
                "long before the film does — wrong release")
        // Ending minutes before the film, past any credits
        // allowance, is the same wrong-cut evidence in milder
        // form (Backrooms: 7 min early on a 110-min film passed
        // the halfway check above). Callers that compare several
        // candidates treat this one failure as a heavy penalty
        // rather than a hard reject (see downloadBestFit).
        if (span.mismatch)
            return bad("these subtitles end " +
                "${Math.round(span.earlyByMs / 60_000.0)} min " +
                "before the film — likely wrong version")
        // The Love symptom: lines running minutes PAST the end
        // (23.976-timed cues on a 25fps-timed file) passed every
        // old check — only ending too early was rejected. Callers
        // validate the fps-scaled cues, so a correctable candidate
        // still passes; what remains past the end is a wrong cut.
        if (durationMs >= 20 * 60_000L &&
            last > durationMs + maxOf(90_000L, durationMs * 15 / 1000))
            return bad("lines run to ${formatClock(last)}, " +
                "${(last - durationMs) / 1000}s past this film's end " +
                "— wrong fps/cut")
        if (overlapping < cues.size / 2)
            return bad("most lines fall outside this film's length")
        return Validation(true, "fits this film",
            cues.size, first, last, overlapping,
            span.mismatch, span.earlyByMs)
    }

    /**
     * Whole-hour shift judged against the film length: when the
     * cues as-is barely overlap the film but shifting by whole
     * hours makes them fit, shift. Covers offsets the blind
     * first-cue heuristic misses (first line at 01:12, or a short
     * cue list). Never shifts a list that already fits.
     */
    fun normalizeForDuration(cues: List<Cue>, durationMs: Long): List<Cue> {
        if (cues.isEmpty() || durationMs <= 0) return cues
        fun overlap(list: List<Cue>) =
            list.count { it.endMs > 0 && it.startMs < durationMs }
        val base = overlap(cues)
        if (base >= cues.size * 3 / 4) return cues
        var best = cues; var bestOverlap = base
        for (hours in 1..12) {
            val shift = hours * 3_600_000L
            if (cues.first().startMs < shift) break
            val shifted = cues.map { it.copy(
                startMs = it.startMs - shift, endMs = it.endMs - shift) }
            val n = overlap(shifted)
            if (n > bestOverlap) { best = shifted; bestOverlap = n }
        }
        return if (bestOverlap >= cues.size * 3 / 4) best else cues
    }

    /** "1:02:03" / "2:03" clock for diagnostics. */
    fun formatClock(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0) / 1000)
        val h = totalSec / 3600; val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s)
            else "%d:%02d".format(m, s)
    }

    data class FpsInference(
        val subFps: Double, val videoFps: Double,
        val subInferred: Boolean, val videoInferred: Boolean)

    private fun snapStandardFps(fps: Double): Double? =
        listOf(23.976, 24.0, 25.0, 29.97)
            .minByOrNull { kotlin.math.abs(it - fps) }
            ?.takeIf { kotlin.math.abs(it - fps) <= 0.03 }

    /** Canonical (sub, video) pair for a known fps time-scale. */
    private fun pairForScale(scale: Double): Pair<Double, Double>? =
        listOf(23.976 to 25.0, 24.0 to 25.0, 23.976 to 24.0,
            25.0 to 23.976, 25.0 to 24.0, 24.0 to 23.976)
            .firstOrNull {
                kotlin.math.abs(it.first / it.second - scale) < 0.0005 }

    /**
     * Fill in a missing sub/video fps from evidence, labelled
     * inferred — never guess silently. Evidence, in order: an
     * applied time-scale plus one known fps gives the other
     * exactly; a scale alone gives its canonical standard pair;
     * native timing whose span fits a long film implies both
     * fps are the known one (a 25-vs-23.976 pairing would end
     * ~4% early/late and mismatch); a mismatched span whose
     * ratio to the ideal last-cue point snaps to a standard fps
     * implies that fps. Backrooms (sub 23.976, cues ending
     * 7 min early) implies a non-standard ~22.9, so NOTHING is
     * inferred there — diagnostics says "unknown" and warns
     * about the span instead of inventing an fps. Caller-
     * supplied values are always used as-is. Pure / tested.
     */
    fun inferFps(lastMs: Long, durationMs: Long, scale: Double,
                 subFps: Double, videoFps: Double): FpsInference {
        var sub = SubtitleDownloader.normalizeFps(subFps)
        var vid = SubtitleDownloader.normalizeFps(videoFps)
        var subInf = false; var vidInf = false
        val scaled = scale.isFinite() &&
            kotlin.math.abs(scale - 1.0) >= 0.0005
        if (scaled) {
            when {
                sub > 0 && vid <= 0 -> {
                    vid = snapStandardFps(sub / scale) ?: (sub / scale)
                    vidInf = true
                }
                vid > 0 && sub <= 0 -> {
                    sub = snapStandardFps(vid * scale) ?: (vid * scale)
                    subInf = true
                }
                sub <= 0 && vid <= 0 -> pairForScale(scale)?.let {
                    sub = it.first; vid = it.second
                    subInf = true; vidInf = true
                }
                else -> {}
            }
            return FpsInference(sub, vid, subInf, vidInf)
        }
        if (durationMs < 20 * 60_000L || lastMs <= 0 ||
            (sub > 0) == (vid > 0))
            return FpsInference(sub, vid, false, false)
        val span = spanMismatch(lastMs, durationMs)
        val fits = !span.mismatch &&
            lastMs <= durationMs + 90_000L &&
            span.earlyByMs <= span.creditsAllowanceMs + 90_000L
        if (fits && durationMs >= 40 * 60_000L) {
            if (sub > 0) { vid = sub; vidInf = true }
            else { sub = vid; subInf = true }
            return FpsInference(sub, vid, subInf, vidInf)
        }
        // Span ratio: ideal last cue (credits allowance before
        // the end) vs actual last cue implies the missing fps.
        val ideal = durationMs - creditsAllowanceMs(durationMs)
        if (ideal > 0) {
            val implied = if (sub > 0) sub * lastMs / ideal
                else vid * ideal / lastMs
            listOf(23.976, 24.0, 25.0, 29.97)
                .minByOrNull { kotlin.math.abs(it - implied) }
                ?.takeIf { kotlin.math.abs(it - implied) / it <= 0.0075 }
                ?.let {
                    if (sub > 0) { vid = it; vidInf = true }
                    else { sub = it; subInf = true }
                }
        }
        return FpsInference(sub, vid, subInf, vidInf)
    }

    /**
     * Diagnostics for the Captions sheet: candidate/release name,
     * cue count, first/last cue, film duration, fps/scale applied,
     * and the cue preview at the current position. Makes a silent
     * or drifting subtitle visible instead of a mystery.
     */
    fun diagnostics(fileName: String?, cues: List<Cue>,
                    positionMs: Long, delayMs: Long = 0L,
                    durationMs: Long = 0L, scale: Double = 1.0,
                    releaseName: String? = null,
                    subFps: Double = 0.0,
                    videoFps: Double = 0.0): String {
        if (cues.isEmpty()) return "No subtitle lines loaded" +
            (fileName?.let { " ($it)" } ?: "") + "."
        val next = nextCue(cues, positionMs, delayMs)
        val active = activeText(cues, positionMs, delayMs)
        return buildString {
            append(releaseName?.takeIf { it.isNotBlank() }
                ?: fileName?.takeIf { it.isNotBlank() } ?: "Subtitle")
            append(" • ").append(cues.size).append(" lines • ")
            append(formatClock(cues.first().startMs)).append("–")
            append(formatClock(cues.maxOf { it.endMs }))
            if (durationMs > 0)
                append(" • film ").append(formatClock(durationMs))
            // Caller-supplied fps is used as-is; a missing side is
            // inferred from scale/span when a standard pair
            // explains it (labelled), otherwise plain "unknown" —
            // never a bare "?" (Backrooms showed "23.976→?").
            val fps = inferFps(cues.maxOf { it.endMs }, durationMs,
                scale, subFps, videoFps)
            append(" • fps ")
            if (fps.subFps <= 0 && fps.videoFps <= 0) {
                append("unknown")
            } else {
                append(if (fps.subFps > 0) trimFps(fps.subFps)
                    else "unknown")
                if (fps.subInferred && !fps.videoInferred)
                    append(" (inferred)")
                append("→")
                append(if (fps.videoFps > 0) trimFps(fps.videoFps)
                    else "unknown")
                if (fps.videoInferred) append(" (inferred)")
            }
            if (kotlin.math.abs(scale - 1.0) >= 0.0005)
                append(" • scaled ×%.4f".format(scale))
            append(" • now ").append(formatClock(positionMs))
            val preview = previewAt(cues, positionMs, delayMs)
            when {
                active.isNotBlank() -> {
                    append(" • line showing ✓")
                    if (preview.isNotBlank())
                        append(" “").append(preview).append("”")
                }
                next != null -> {
                    append(" • next line at ")
                        .append(formatClock(next.startMs + delayMs))
                    if (preview.isNotBlank())
                        append(" “").append(preview).append("”")
                }
                else -> append(" • no lines after this point")
            }
            // Applied-but-wrong-version must be plain, not buried
            // in clock arithmetic the user has to do themselves.
            earlyEndWarning(cues.maxOf { it.endMs }, durationMs)
                ?.let { append(" • ⚠ ").append(it) }
        }
    }

    /** Scale every cue time by [scale] (fps correction). The saved
     *  subtitle file is never rewritten; scaling is applied to the
     *  parsed cues at load, so it can never double-apply. */
    fun scaleCues(cues: List<Cue>, scale: Double): List<Cue> {
        if (cues.isEmpty() || !scale.isFinite() ||
            kotlin.math.abs(scale - 1.0) < 0.0005) return cues
        val f = scale.coerceIn(0.85, 1.18)
        return cues.map { it.copy(
            startMs = Math.round(it.startMs * f),
            endMs = Math.round(it.endMs * f)) }
    }

    /** Standard fps pairs whose ratio is a plausible time scale. */
    private val KNOWN_SCALES = listOf(
        23.976 / 25.0, 24.0 / 25.0, 23.976 / 24.0,
        25.0 / 23.976, 25.0 / 24.0, 24.0 / 23.976)

    private fun isStandardFps(fps: Double): Boolean =
        listOf(23.976, 24.0, 25.0, 29.97).any {
            kotlin.math.abs(it - fps) <= 0.01 }

    /** How implausible a last-cue position is for this film.
     *  Ideal: last dialogue shortly before the credits. Running
     *  past the end is hard evidence (steep); ending a little
     *  early is soft (long credits / silent ending), so it is
     *  cheap — but ending minutes early past the credits
     *  allowance ([spanMismatch]) is wrong-cut evidence and is
     *  steep too. The old flat early cap (30, halved in cueFit)
     *  let Backrooms' 7-min-early cues score ~91/100 on density
     *  and coverage alone. */
    private fun lastCuePenalty(lastMs: Long, durationMs: Long): Double {
        if (durationMs <= 0) return 0.0
        val ideal = durationMs - creditsAllowanceMs(durationMs)
        return when {
            lastMs > durationMs -> 40.0 + minOf(120.0,
                (lastMs - durationMs) / 1000.0 * 0.8)
            lastMs > ideal -> (lastMs - ideal) / 1000.0 * 0.15
            else -> {
                val span = spanMismatch(lastMs, durationMs)
                val base = (ideal - lastMs) / 1000.0 * 0.06
                if (!span.mismatch) minOf(30.0, base)
                else minOf(95.0, base + 45.0 + minOf(30.0,
                    (span.excessMs - 90_000L) / 1000.0 * 0.1))
            }
        }
    }

    data class ScaleDecision(val scale: Double, val reason: String)

    /**
     * Choose an fps time-scale for [cues] on a film of
     * [durationMs]. Evidence, strongest first: explicit sub/video
     * fps pair; subtitle fps + cue span running past the end
     * (implies the video runs faster — Love: 23.976 cues ending
     * 2:12:25 on a 2:09:22 file imply a 25fps-timed video, scale
     * 23.976/25); span alone. The span must CORROBORATE: provider
     * fps metadata can lie (a live Love candidate labelled 23.976
     * already had 25-timed cues ending 2:06:43 — scaling it would
     * have broken a perfect fit), so a scale only wins when the
     * scaled last cue is clearly more plausible than unscaled.
     * Scale-up on span alone is almost never taken: ending early
     * usually just means credits. Pure / unit-tested.
     */
    fun chooseScale(cues: List<Cue>, durationMs: Long,
                    subFps: Double = 0.0,
                    videoFps: Double = 0.0): ScaleDecision {
        if (cues.isEmpty() || durationMs < 20 * 60_000L)
            return ScaleDecision(1.0, "no scale (short/unknown film)")
        val last = cues.maxOf { it.endMs }
        val sub = SubtitleDownloader.normalizeFps(subFps)
        val vid = SubtitleDownloader.normalizeFps(videoFps)
        // scale -> (prior penalty, reason); lower prior = trusted.
        val options = LinkedHashMap<Double, Pair<Double, String>>()
        options[1.0] = 0.0 to "native timing"
        if (sub > 0 && vid > 0 &&
            kotlin.math.abs(sub - vid) > 0.01) {
            options[sub / vid] = 2.0 to
                "fps ${trimFps(sub)}→${trimFps(vid)}"
        }
        for (scale in KNOWN_SCALES) {
            if (options.keys.any {
                    kotlin.math.abs(it - scale) < 0.0005 }) continue
            // Tiny 23.976<->24 scales need explicit fps evidence;
            // span cannot distinguish 0.1%.
            if (kotlin.math.abs(scale - 1.0) < 0.005) continue
            // Scale-down only when cues actually overrun (hard
            // evidence); scale-up only when they end very early
            // or minutes-early past the credits allowance. The
            // old 90%-of-runtime gate excluded exactly the
            // Backrooms shape (ends at 93.5%).
            if (scale < 1.0 && last <= durationMs + 15_000L) continue
            if (scale > 1.0 && last >= durationMs * 90 / 100 &&
                !spanMismatch(last, durationMs).mismatch) continue
            val impliedVideo = if (sub > 0) sub / scale else 0.0
            val impliedSub = if (vid > 0) vid * scale else 0.0
            // A span-implied scale must form a plausible STANDARD
            // fps pair with whichever fps is known. Backrooms:
            // sub 23.976 known, scaling up by 25/23.976 implies a
            // 23.0fps video — not standard — so the wrong cut is
            // NOT scaled into looking right; it stays mismatched,
            // is penalised, and diagnostics warns. Scaling up is
            // only taken when e.g. sub 25 / video unknown implies
            // the standard 25→23.976 pair.
            if ((sub > 0 || vid > 0) &&
                !isStandardFps(impliedVideo) &&
                !isStandardFps(impliedSub)) continue
            val prior = when {
                isStandardFps(impliedVideo) ||
                    isStandardFps(impliedSub) -> 3.0
                else -> 8.0
            }
            options[scale] = prior to
                "span-implied fps scale %.4f".format(scale)
        }
        var bestScale = 1.0; var bestCost = Double.MAX_VALUE
        var bestReason = "native timing"
        for ((scale, priorReason) in options) {
            val cost = lastCuePenalty(
                Math.round(last * scale), durationMs) + priorReason.first
            if (cost < bestCost - 0.001) {
                bestCost = cost; bestScale = scale
                bestReason = priorReason.second
            }
        }
        // Never scale on a marginal win: native timing is the
        // default and a wrong scale drifts the whole film.
        val nativeCost = lastCuePenalty(last, durationMs)
        if (bestScale != 1.0 && nativeCost - bestCost < 6.0)
            return ScaleDecision(1.0, "native timing")
        return ScaleDecision(bestScale, bestReason)
    }

    fun trimFps(fps: Double): String =
        if (fps == fps.toLong().toDouble()) fps.toLong().toString()
        else "%.3f".format(fps).trimEnd('0').trimEnd('.')

    data class CueFit(
        val score: Double, val scale: Double, val scaleReason: String,
        val scaledCues: List<Cue>, val firstMs: Long,
        val lastMs: Long, val densityPerMin: Double,
        /** Scaled cues end minutes before the film (wrong cut). */
        val spanMismatch: Boolean = false,
        val earlyByMs: Long = 0L,
        /** Supplied fps, or span/scale-inferred when missing. */
        val effectiveSubFps: Double = 0.0,
        val effectiveVideoFps: Double = 0.0,
        val fpsInferred: Boolean = false)

    /**
     * Fit of a DOWNLOADED candidate against this film: duration
     * fit (scaled last cue vs film end), dialogue density (cues
     * per minute over their span — signs-only and karaoke/HI-
     * inflated files both score down), coverage across the film,
     * first-cue and largest-gap sanity. This is the score that
     * picks between downloaded candidates; downloads count is
     * only a tiebreak added by the caller. Pure / unit-tested.
     */
    fun cueFit(cues: List<Cue>, durationMs: Long,
               subFps: Double = 0.0,
               videoFps: Double = 0.0): CueFit {
        val fitted = normalizeForDuration(cues.filterNot {
            it.text.contains("opensubtitles", true) ||
            it.text.contains("subscene", true) }, durationMs)
        val decision = ScaleDecision(1.0, "native timing, no fps scale (v2.7.7)")
        val scaled = scaleCues(fitted, decision.scale)
        if (scaled.isEmpty())
            return CueFit(-100.0, 1.0, decision.reason, scaled, 0, 0, 0.0,
                effectiveSubFps =
                    SubtitleDownloader.normalizeFps(subFps),
                effectiveVideoFps =
                    SubtitleDownloader.normalizeFps(videoFps))
        val first = scaled.first().startMs
        val last = scaled.maxOf { it.endMs }
        val spanMin = maxOf(1.0, (last - first) / 60_000.0)
        val density = scaled.size / spanMin
        var score = 100.0
        if (durationMs > 0) {
            score -= minOf(60.0, lastCuePenalty(last, durationMs) * 0.5)
            // Coverage: 5-min buckets (before the credits) with at
            // least one cue. A wrong episode/cut leaves holes.
            val bucketMs = 5 * 60_000L
            val buckets = maxOf(1,
                ((durationMs - 120_000L) / bucketMs).toInt())
            val covered = scaled.map { (it.startMs / bucketMs).toInt() }
                .filter { it in 0 until buckets }.toSet().size
            score -= (1.0 - covered.toDouble() / buckets) * 25.0
        }
        if (first > 120_000L)
            score -= minOf(15.0, (first - 120_000L) / 60_000.0)
        score -= when {
            density < 3.0 -> minOf(25.0, (3.0 - density) * 8.0)
            density > 20.0 -> minOf(20.0, (density - 20.0) * 1.5)
            density > 16.0 -> (density - 16.0) * 0.5
            else -> 0.0
        }
        var largestGap = 0L
        for (i in 1 until scaled.size) {
            val gap = scaled[i].startMs - scaled[i - 1].endMs
            if (gap > largestGap) largestGap = gap
        }
        if (largestGap > 15 * 60_000L)
            score -= minOf(15.0,
                (largestGap - 15 * 60_000L) / 300_000.0)
        if (decision.scale != 1.0) score -= 4.0 // prefer native fit
        val span = spanMismatch(last, durationMs)
        val fps = inferFps(last, durationMs, decision.scale,
            subFps, videoFps)
        return CueFit(score, decision.scale, decision.reason,
            scaled, first, last, density,
            spanMismatch = span.mismatch,
            earlyByMs = span.earlyByMs,
            effectiveSubFps = fps.subFps,
            effectiveVideoFps = fps.videoFps,
            fpsInferred = fps.subInferred || fps.videoInferred)
    }

    /** Preview line at [positionMs]: the showing cue, else the
     *  next one. Truncated, single-line, for the Captions sheet. */
    fun previewAt(cues: List<Cue>, positionMs: Long,
                  delayMs: Long = 0L): String {
        val active = activeText(cues, positionMs, delayMs)
        val text = active.ifBlank {
            nextCue(cues, positionMs, delayMs)?.text ?: "" }
        val flat = text.replace('\n', ' ').trim()
        return if (flat.length <= 80) flat
            else flat.take(77).trimEnd() + "…"
    }

    /**
     * Bounded auto-fallback decision: suspect only well into the
     * film, with no cue near the position, at most twice per file.
     */
    fun shouldFallback(cues: List<Cue>, positionMs: Long,
                       durationMs: Long, attempts: Int,
                       delayMs: Long = 0L): Boolean =
        attempts < 2 && cues.isNotEmpty() &&
            positionMs >= 90_000L &&
            (durationMs <= 0 || positionMs < durationMs - 60_000L) &&
            !hasCueNear(cues, positionMs, 120_000L, delayMs)

    /**
     * Rank a candidate sidecar name for [base]: lower is better,
     * null = not a sidecar for this video. Same order as
     * [SubtitleMemory.autoLangOrder]: the saved [preferred]
     * language first (saved Arabic beats an English sidecar),
     * then English (no-preference default), plain, other
     * languages, Arabic; .srt before .ass/.vtt within a tier.
     * Pure / unit-tested.
     */
    fun sidecarRank(fileName: String, base: String,
                    preferred: String? = null): Int? {
        val name = fileName.lowercase()
        val prefix = base.lowercase() + "."
        if (!name.startsWith(prefix)) return null
        val rest = name.removePrefix(prefix) // e.g. "en.srt" / "srt"
        val extRank = when {
            rest.endsWith(".srt") || rest == "srt" -> 0
            rest.endsWith(".ass") || rest == "ass" -> 1
            rest.endsWith(".ssa") || rest == "ssa" -> 2
            rest.endsWith(".vtt") || rest == "vtt" -> 3
            else -> return null
        }
        // Tokens between basename and extension: "en", "forced.en",
        // "en.forced", or none for a plain Movie.srt.
        val langTokens = rest.split('.').dropLast(1)
        val sidecarLang = langTokens.firstNotNullOfOrNull { tok ->
            when (tok) {
                "english" -> "en"
                "arabic" -> "ar"
                else -> SubtitleMemory.normalizeLang(tok)
            }
        }
        val langRank = when {
            sidecarLang != null &&
                sidecarLang == SubtitleMemory.normalizeLang(preferred) -> 0
            sidecarLang == "en" -> 1
            langTokens.isEmpty() -> 2 // plain Movie.srt
            sidecarLang == "ar" -> 4
            else -> 3 // any other language variant
        }
        return langRank * 10 + extRank
    }

    /** Sidecar next to the video (VLC auto-load): saved
     *  [preferred] language first, English default when none. */
    fun findSidecar(mediaId: String,
                    preferred: String? = null): File? {
        val path = try {
            val uri = Uri.parse(mediaId)
            if (uri.scheme == "file") uri.path else if (uri.scheme == null) mediaId else null
        } catch (e: Exception) { null } ?: return null
        val video = File(path)
        val dir = video.parentFile ?: return null
        val base = video.name.substringBeforeLast('.')
        // Case-insensitive directory scan: Movie.EN.SRT / movie.eng.srt
        // must be found on a case-sensitive filesystem too.
        return runCatching {
            dir.listFiles()
                ?.filter { it.isFile && it.length() > 0 }
                ?.mapNotNull { f ->
                    sidecarRank(f.name, base, preferred)?.let { it to f } }
                ?.minByOrNull { it.first }?.second
        }.getOrNull()
    }
}

/**
 * Per-file subtitle delay (ms), remembered across sessions AND per
 * language. The legacy slot "<sha>" is the ACTIVE delay the player
 * reads (SubDelay.get); "<sha>:lang:en" etc. hold each language's
 * own offset and "<sha>:activeLang" records whose offset is active.
 * One shared offset was a Love-bug cause: a delay tuned to sync
 * Arabic shifted the freshly downloaded English cues away from the
 * dialogue, so English toasted "on" with zero lines.
 * Sign: positive = subtitles later (see SubtitleEngine.activeText).
 */
object SubDelay {
    const val MAX_MS = 30_000L

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("sebplayer_sub_delay", Context.MODE_PRIVATE)

    fun clamp(delayMs: Long): Long = delayMs.coerceIn(-MAX_MS, MAX_MS)

    fun keyFor(mediaHash: String, languageId: String?): String {
        val lang = SubtitleMemory.normalizeLang(languageId)
        return if (lang == null) mediaHash else "$mediaHash:lang:$lang"
    }

    /**
     * Pure switch decision: given the active delay, the stored delay
     * for the new language (null = never set), and the languages
     * involved, return (language to stash the active delay under,
     * new active delay). Switching to a language with no stored
     * delay starts at 0, never at the previous language's offset.
     */
    fun switchedDelay(activeDelayMs: Long, storedForNewMs: Long?,
                      previousLang: String?, newLang: String?,
                      activeLang: String?): Pair<String?, Long> {
        val prev = SubtitleMemory.normalizeLang(activeLang)
            ?: SubtitleMemory.normalizeLang(previousLang)
        val next = SubtitleMemory.normalizeLang(newLang)
        if (next == null || next == prev)
            return null to clamp(activeDelayMs)
        return prev to clamp(storedForNewMs ?: 0L)
    }

    /** Active delay for this file (what the player applies). */
    fun get(ctx: Context, mediaId: String): Long =
        clamp(prefs(ctx).getLong(SecureStore.sha256Hex(mediaId), 0L))

    fun getForLanguage(ctx: Context, mediaId: String,
                       languageId: String?): Long {
        val hash = SecureStore.sha256Hex(mediaId)
        val lang = SubtitleMemory.normalizeLang(languageId)
            ?: return get(ctx, mediaId)
        if (!prefs(ctx).contains(keyFor(hash, lang))) return 0L
        return clamp(prefs(ctx).getLong(keyFor(hash, lang), 0L))
    }

    fun activeLanguage(ctx: Context, mediaId: String): String? =
        SubtitleMemory.normalizeLang(prefs(ctx).getString(
            SecureStore.sha256Hex(mediaId) + ":activeLang", null))

    /** Set the active delay; mirrors into the active language slot. */
    fun set(ctx: Context, mediaId: String, delayMs: Long) {
        val hash = SecureStore.sha256Hex(mediaId)
        val edit = prefs(ctx).edit().putLong(hash, clamp(delayMs))
        activeLanguage(ctx, mediaId)?.let { lang ->
            edit.putLong(keyFor(hash, lang), clamp(delayMs)) }
        edit.apply()
    }

    fun setForLanguage(ctx: Context, mediaId: String,
                       languageId: String?, delayMs: Long) {
        val hash = SecureStore.sha256Hex(mediaId)
        val lang = SubtitleMemory.normalizeLang(languageId)
        val edit = prefs(ctx).edit()
        if (lang == null) {
            edit.putLong(hash, clamp(delayMs))
        } else {
            edit.putLong(keyFor(hash, lang), clamp(delayMs))
            if (activeLanguage(ctx, mediaId) == lang)
                edit.putLong(hash, clamp(delayMs))
        }
        edit.apply()
    }

    /**
     * Make [newLang]'s delay the active one for this file: stash
     * the current active delay under the previous/active language,
     * restore [newLang]'s stored delay (0 first time). Called by
     * download() before the player attaches the new subtitle, so
     * the existing SubDelay.get() read picks up the right offset
     * with no player change. Returns the new active delay.
     */
    fun activateLanguage(ctx: Context, mediaId: String,
                         newLang: String?, previousLang: String?): Long {
        val hash = SecureStore.sha256Hex(mediaId)
        val prefs = prefs(ctx)
        val next = SubtitleMemory.normalizeLang(newLang)
            ?: return get(ctx, mediaId)
        val stored = if (prefs.contains(keyFor(hash, next)))
            prefs.getLong(keyFor(hash, next), 0L) else null
        val (stashUnder, newActive) = switchedDelay(
            activeDelayMs = prefs.getLong(hash, 0L),
            storedForNewMs = stored,
            previousLang = previousLang, newLang = next,
            activeLang = activeLanguage(ctx, mediaId))
        val edit = prefs.edit()
        if (stashUnder != null)
            edit.putLong(keyFor(hash, stashUnder),
                clamp(prefs.getLong(hash, 0L)))
        edit.putLong(hash, newActive)
            .putLong(keyFor(hash, next), newActive)
            .putString("$hash:activeLang", next)
            .apply()
        return newActive
    }
}

/**
 * Subtitle size default: 15sp (old default, persisted by Settings
 * saves) was too small on Love. One-time migration to 18sp for a
 * stored exact-15 that was never a deliberate choice; after the
 * migration flag is set, a user-chosen 15sp is respected.
 */
object SubtitleSizeDefault {
    const val OLD_DEFAULT_SP = 15f
    const val NEW_DEFAULT_SP = 18f
    fun migrated(storedSp: Float, alreadyMigrated: Boolean): Float =
        if (!alreadyMigrated && storedSp == OLD_DEFAULT_SP)
            NEW_DEFAULT_SP else storedSp

    /**
     * V3 migration (v2.7.1): Shehab still saw 15sp in the v2.7.0
     * trial. V2 required an EXACT 15.0f with no user-choice
     * marker; a slider touch stores ~15.x (displays "15sp") and
     * sets the marker, so V2 never fired. V3 is a one-time,
     * unconditional floor: any stored size under 16sp becomes
     * 18sp exactly once (flag written by the caller); after
     * that a deliberate 15sp is respected forever.
     */
    fun migratedV3(storedSp: Float, alreadyMigratedV3: Boolean): Float =
        if (!alreadyMigratedV3 && storedSp.isFinite() && storedSp < 16f)
            NEW_DEFAULT_SP else storedSp
}

/** Single source of truth for subtitle position (v2.6.6).
 *  pos 0 = very bottom (small safe inset), 1 = near top.
 *  Preview and render both use [bottomFraction]. */
object SubtitlePosMath {
    fun bottomFraction(pos: Float): Float =
        0.015f + pos.coerceIn(0f, 1f) * 0.80f
    fun posFromBottomFraction(frac: Float): Float =
        ((frac - 0.015f) / 0.80f).coerceIn(0f, 1f)
    /** Controls lift: never below seek-bar zone, saved pos unchanged. */
    fun effectivePos(pos: Float, controlsVisible: Boolean): Float =
        if (controlsVisible) maxOf(pos, 0.16f) else pos
    fun dedupeLines(text: String): String =
        text.lines().map { it.trim() }.filter { it.isNotBlank() }
            .distinct().joinToString("\n")
}
