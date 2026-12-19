package com.ksra.sebplayer

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import org.json.JSONArray
import org.json.JSONObject

/** Profile and app-lock PINs are exactly 4 digits (Shehab's
 *  order, reaffirmed v2.7.1): set/change only ever store 4
 *  digits, entry auto-submits on the 4th digit, and there is
 *  no "longer PIN" mode anywhere in the UI. (Vault PIN is its
 *  own thing, up to 8 digits, in Vault.kt.) */
const val PIN_LENGTH = 4
fun isFourDigitPin(pin: String): Boolean =
    pin.length == PIN_LENGTH && pin.all { it.isDigit() }

/** Watch Party relay endpoint. Empty = the sheet says the server is not set up. */
const val WATCH_PARTY_ENDPOINT_DEFAULT = ""

/** All settings + profile live on-device only. No server, no account. */
object Settings {
    private var ctx: Context? = null
    private fun prefs() = ctx!!.getSharedPreferences("sebplayer_settings", Context.MODE_PRIVATE)

    var gridView by mutableStateOf(true)
    var columns by mutableStateOf(3)
    var defaultSort by mutableStateOf("Recent")
    var darkness by mutableStateOf(1) // 0 pure black, 1 calm dark, 2 charcoal
    // Spec accent (Vault §3): amber #E8A458, the only hue.
    var accentArgb by mutableStateOf(0xFFE8A458.toInt())
    var bgImagePath by mutableStateOf("")
    var bgStyle by mutableStateOf("Spec") // Spec|Cinematic Glow|Midnight|Cinema|Music|Forest|Sunset|Plain
    // App-wide corner shape: Sharp|Rounded|Soft. Every shared radius
    // (SebMetrics, SebType.cardRadius, MaterialTheme shapes, Home)
    // multiplies by shapeFactor, so one pick reshapes the whole app.
    var shapeStyle by mutableStateOf("Rounded")
    val shapeFactor: Float get() = when (shapeStyle) {
        "Sharp" -> 0.35f; "Soft" -> 1.5f; else -> 1f }
    fun applyShape(style: String) {
        shapeStyle = if (style in listOf("Sharp","Rounded","Soft")) style else "Rounded"
        save()
    }
    var adBlock by mutableStateOf(true)
    var fontScale by mutableStateOf(1f)
    // Eye night mode: warm dim overlay over SeB screens.
    var eyeNightMode by mutableStateOf(false)
    // This launch entry-scene tint; session-only, never backed up.
    var launchSceneTintArgb by mutableStateOf(0)

    var doubleTapSec by mutableStateOf(10)
    var gestureBrightness by mutableStateOf(true)
    var gestureVolume by mutableStateOf(true)
    var gestureSeek by mutableStateOf(true)
    var longPressSpeed by mutableStateOf(2f)
    var defaultSpeed by mutableStateOf(1f)
    var watchPartyEndpoint by mutableStateOf(WATCH_PARTY_ENDPOINT_DEFAULT)
    var resumeOn by mutableStateOf(true)
    var resumeThresholdSec by mutableStateOf(5)
    var autoplayNext by mutableStateOf(true)
    var backgroundPlay by mutableStateOf(true)
    var pipOn by mutableStateOf(true)
    var lockByDefault by mutableStateOf(false)
    var subtitleSize by mutableStateOf(18f)
    var subtitleColorArgb by mutableStateOf(0xFFFFFFFF.toInt())
    var subtitleBgAlpha by mutableStateOf(0.5f)
    var subtitleBottom by mutableStateOf(0.08f)
    // v2.6.6 precise position: 0 = very bottom, 1 = near top.
    var subtitlePos by mutableStateOf(0.04f)
    var subtitleLayout by mutableStateOf("Classic")
    var subtitleSmart by mutableStateOf(false)
    var subtitleFont by mutableStateOf("Default") // Default|Sans|Serif|Monospace|Cursive
    var subtitleBold by mutableStateOf(true)
    var subtitleOutline by mutableStateOf(1f) // 0..3
    var subtitleBgColorArgb by mutableStateOf(0xFF000000.toInt())
    var subtitleAutoDownload by mutableStateOf(false)
    var prefAudioLang by mutableStateOf("")
    var prefSubLang by mutableStateOf("")
    // App language: "" = not chosen yet (first-launch picker), "en"/"ar".
    // Drives default subtitle/audio language + notification/toast text.
    var appLanguage by mutableStateOf("")
    val isArabic: Boolean get() = appLanguage == "ar"
    fun tr(en: String, ar: String): String = if (isArabic) ar else en
    /** App-wide accent: every Amber/SebSpec.Accent getter reads
     *  this state, so one pick recolours all modes at once. */
    fun applyAccent(argb: Int) { accentArgb = argb; save() }
    fun applyAppLanguage(lang: String) {
        appLanguage = if (lang == "ar") "ar" else "en"
        // Audio + notification/toast language follow the pick;
        // subtitles default to English either way (Shehab's
        // standing default; per-file choices still win).
        prefSubLang = "en"; prefAudioLang = appLanguage
        save()
    }

    var hideShortSec by mutableStateOf(0)
    var seriesGrouping by mutableStateOf(true)
    var excludedFolders by mutableStateOf<Set<String>>(emptySet())
    var onboarded by mutableStateOf(false)
    var animations by mutableStateOf(true)
    // General settings (Home reference): Photos grid density +
    // day headings. Real, persisted, applied by PhotosLibrary.
    var photosColumns by mutableStateOf(3)
    var photosDayHeadings by mutableStateOf(true)
    var performanceMode by mutableStateOf("Auto") // Auto | Performance | Balanced | Quality
    // User toggle ONLY (v2.7.2 audit): the weak-device tier
    // shortens/fades motion (Motion.ms/fadeOnly), it never
    // switches it off. Tier 0 used to kill every animation
    // here while Motion/Vault/SebLoading still animated.
    val animationsOn: Boolean get() = animations
    var movieMinMinutes by mutableStateOf(40)
    var autoScan by mutableStateOf("On open") // On open | Hourly | Daily | Off
    var lastScanAt by mutableStateOf(0L)

    // Optional app lock (cold-start PIN). Only a salted hash is stored,
    // inside the encrypted settings blob; never exported in backups.
    var appLockEnabled by mutableStateOf(false)
    var appLockSalt: String = ""
    var appLockHash: String = ""

    fun setAppLockPin(pin: String) {
        // 4-digit rule enforced here too: a non-4 PIN is never
        // stored (UI already enforces; legacy-hash upgrade in
        // checkAppLockPin with an old longer PIN simply no-ops
        // until the reset prompt sets a 4-digit PIN).
        if (!isFourDigitPin(pin)) return
        appLockSalt = SecureStore.newSalt()
        appLockHash = SecureStore.pinHash(pin, appLockSalt)
        appLockEnabled = true
        save()
    }

    fun clearAppLock() {
        appLockEnabled = false; appLockSalt = ""; appLockHash = ""
        save()
    }

    fun checkAppLockPin(pin: String): Boolean {
        if (!appLockEnabled ||
            !SecureStore.pinMatches(pin, appLockSalt, appLockHash)) return false
        // Upgrade a legacy stretched-SHA hash to PBKDF2 on first match.
        if (!appLockHash.startsWith("pbkdf2:")) setAppLockPin(pin)
        return true
    }

    val accent: Color get() = Color(accentArgb)
    // Spec tokens (Vault §3/§5, picker §2; see SebSpec in
    // Ui.kt). Darkness only moves between spec stops: pure
    // black = bg-bottom, calm dark = bg-mid, charcoal =
    // surface-lo. Cards sit on card-hi / row-fill / surface-hi.
    val bg: Color get() = sceneBlend(when (darkness) {
        0 -> SebSpec.BgBottom; 2 -> SebSpec.SurfaceLo
        else -> SebSpec.BgMid
    }, 0.10f)
    val card: Color get() = sceneBlend(when (darkness) {
        0 -> SebSpec.RowFill; 2 -> SebSpec.SurfaceHi
        else -> SebSpec.CardHi
    }, 0.07f)
    private fun sceneBlend(base: Color, amount: Float): Color =
        if (launchSceneTintArgb == 0) base
        else lerp(base, Color(launchSceneTintArgb),
            if (eyeNightMode) amount * 0.65f else amount)

    fun init(context: Context) {
        ctx = context.applicationContext
        Perf.init(context)
        val p = prefs()
        // Encrypted settings blob (current format). Legacy per-key
        // primitives below are only the migration source / fallback.
        val rawBlob = try { p.getString("settings_enc", null) } catch (e: Exception) { null }
        val blob = SecureStore.getString(p, "settings_enc", null)
        if (blob != null) {
            val parsed = runCatching { JSONObject(blob) }.getOrNull()
            if (parsed != null) {
                fromJson(parsed, fromStorage = true)
                Profile.init(context)
                return
            }
        }
        if (rawBlob != null && SecureStore.isEncrypted(rawBlob)) {
            // Blob exists but cannot be decrypted right now: keep the
            // stored bytes untouched (do not overwrite with defaults)
            // and run on defaults for this session.
            sanitize()
            Profile.init(context)
            return
        }
        gridView = p.getBoolean("gridView", true)
        columns = p.getInt("columns", 3)
        defaultSort = p.getString("defaultSort", "Recent") ?: "Recent"
        darkness = p.getInt("darkness", 1)
        accentArgb = p.getInt("accentArgb", 0xFFE8A458.toInt())
        bgImagePath = p.getString("bgImagePath", "") ?: ""
        bgStyle = p.getString("bgStyle", "Spec") ?: "Spec"
        shapeStyle = p.getString("shapeStyle", "Rounded") ?: "Rounded"
        fontScale = p.getFloat("fontScale", 1f)
        eyeNightMode = p.getBoolean("eyeNightMode", false)
        doubleTapSec = p.getInt("doubleTapSec", 10)
        gestureBrightness = p.getBoolean("gBright", true)
        gestureVolume = p.getBoolean("gVol", true)
        gestureSeek = p.getBoolean("gSeek", true)
        longPressSpeed = p.getFloat("longPressSpeed", 2f)
        defaultSpeed = p.getFloat("defaultSpeed", 1f)
        resumeOn = p.getBoolean("resumeOn", true)
        resumeThresholdSec = p.getInt("resumeThresholdSec", 5)
        autoplayNext = p.getBoolean("autoplayNext", true)
        backgroundPlay = p.getBoolean("backgroundPlay", true)
        pipOn = p.getBoolean("pipOn", true)
        lockByDefault = p.getBoolean("lockByDefault", false)
        subtitleSize = p.getFloat("subtitleSize", 18f)
        subtitleColorArgb = p.getInt("subtitleColorArgb", 0xFFFFFFFF.toInt())
        subtitleBgAlpha = p.getFloat("subtitleBgAlpha", 0.5f)
        subtitleBottom = p.getFloat("subtitleBottom", 0.08f)
        subtitlePos = p.getFloat("subtitlePos", -1f)
            .takeIf { it >= 0f } ?: (subtitleBottom / 0.4f * 0.25f)
        subtitleLayout = p.getString("subtitleLayout", "Classic") ?: "Classic"
        subtitleSmart = p.getBoolean("subtitleSmart", false)
        subtitleFont = p.getString("subtitleFont", "Default") ?: "Default"
        subtitleBold = p.getBoolean("subtitleBold", true)
        subtitleOutline = p.getFloat("subtitleOutline", 1f)
        subtitleBgColorArgb = p.getInt("subtitleBgColorArgb", 0xFF000000.toInt())
        subtitleAutoDownload = p.getBoolean("subtitleAutoDownload", false)
        prefAudioLang = p.getString("prefAudioLang", "") ?: ""
        prefSubLang = p.getString("prefSubLang", "") ?: ""
        appLanguage = p.getString("appLanguage", "") ?: ""
        hideShortSec = p.getInt("hideShortSec", 0)
        seriesGrouping = p.getBoolean("seriesGrouping", true)
        excludedFolders = p.getStringSet("excludedFolders", emptySet()) ?: emptySet()
        onboarded = p.getBoolean("onboarded", false)
        animations = p.getBoolean("animations", true)
        photosColumns = p.getInt("photosColumns", 3)
        photosDayHeadings = p.getBoolean("photosDayHeadings", true)
        performanceMode = p.getString("performanceMode", "Auto") ?: "Auto"
        movieMinMinutes = p.getInt("movieMinMinutes", 40)
        autoScan = p.getString("autoScan", "On open") ?: "On open"
        lastScanAt = p.getLong("lastScanAt", 0L)
        appLockEnabled = p.getBoolean("appLockEnabled", false)
        appLockSalt = p.getString("appLockSalt", "") ?: ""
        appLockHash = p.getString("appLockHash", "") ?: ""
        sanitize()
        Profile.init(context)
        save() // migrate legacy plaintext settings into the encrypted blob
    }

    /** Clamp every numeric setting so bad prefs/backup values can't crash-loop. */
    private fun Float.finiteOr(d: Float) = if (isFinite()) this else d
    fun sanitize() {
        // NaN survives coerceIn and can crash text sizing: kill it.
        fontScale = fontScale.finiteOr(1f)
        longPressSpeed = longPressSpeed.finiteOr(2f)
        defaultSpeed = defaultSpeed.finiteOr(1f)
        subtitleSize = subtitleSize.finiteOr(18f)
        subtitleBgAlpha = subtitleBgAlpha.finiteOr(0.6f)
        subtitleBottom = subtitleBottom.finiteOr(0.08f)
        subtitleOutline = subtitleOutline.finiteOr(1f)
        // Spec migration: the old default golds become the
        // spec amber #E8A458. Any other accent was an explicit
        // user pick and is kept (bloom follows it, Ui.kt).
        if (accentArgb == 0xFFF5A623.toInt() ||
            accentArgb == 0xFFE3B96B.toInt())
            accentArgb = 0xFFE8A458.toInt()
        // Old default background becomes the spec layered
        // background; named themes/Plain/custom image are
        // explicit picks and stay.
        if (bgStyle == "Cinematic Glow") bgStyle = "Spec"
        columns = columns.coerceIn(2, 5)
        photosColumns = photosColumns.coerceIn(2, 5)
        darkness = darkness.coerceIn(0, 2)
        fontScale = fontScale.coerceIn(0.85f, 1.3f)
        doubleTapSec = doubleTapSec.coerceIn(5, 30)
        longPressSpeed = longPressSpeed.coerceIn(0.25f, 3f)
        defaultSpeed = defaultSpeed.coerceIn(0.25f, 3f)
        resumeThresholdSec = resumeThresholdSec.coerceIn(0, 120)
        subtitleSize = subtitleSize.coerceIn(12f, 32f)
        subtitleBgAlpha = subtitleBgAlpha.coerceIn(0f, 1f)
        subtitleBottom = subtitleBottom.coerceIn(0f, 0.4f)
        subtitleOutline = subtitleOutline.coerceIn(0f, 3f)
        subtitlePos = subtitlePos.finiteOr(0.04f).coerceIn(0f, 1f)
        if (subtitleLayout !in listOf("Classic", "Cinema", "Raised",
                "Top", "Custom", "Smart")) subtitleLayout = "Classic"
        if (subtitleFont !in listOf("Default", "Sans", "Serif", "Monospace", "Cursive"))
            subtitleFont = "Default"
        hideShortSec = hideShortSec.coerceIn(0, 3600)
        movieMinMinutes = movieMinMinutes.coerceIn(5, 180)
        if (defaultSort !in listOf("Recent", "Name", "Duration", "Size")) defaultSort = "Recent"
        if (autoScan !in listOf("On open", "Hourly", "Daily", "Off")) autoScan = "On open"
        if (performanceMode !in listOf("Auto", "Performance", "Balanced", "Quality")) performanceMode = "Auto"
        if (appLanguage !in listOf("", "en", "ar")) appLanguage = ""
        if (bgStyle !in listOf("Spec", "Cinematic Glow", "Midnight",
                "Cinema", "Music", "Forest", "Sunset", "Plain"))
            bgStyle = "Spec"
        if (shapeStyle !in listOf("Sharp", "Rounded", "Soft"))
            shapeStyle = "Rounded"
    }

    private val legacyKeys = listOf(
        "gridView", "columns", "posterTall", "showFolders", "defaultSort",
        "darkness", "accentArgb", "fontScale", "doubleTapSec", "gBright",
        "gVol", "gSeek", "longPressSpeed", "defaultSpeed", "resumeOn",
        "resumeThresholdSec", "autoplayNext", "backgroundPlay", "pipOn",
        "lockByDefault", "subtitleSize", "subtitleColorArgb",
        "subtitleBgAlpha", "subtitleBottom", "prefAudioLang", "prefSubLang",
        "hideShortSec", "seriesGrouping", "excludedFolders", "onboarded",
        "animations", "performanceMode", "movieMinMinutes", "autoScan", "lastScanAt",
        "flagSecure", "appLockEnabled", "appLockSalt", "appLockHash"
    )

    fun save() {
        // Preferred: one encrypted blob; legacy plaintext keys removed
        // only after the encrypted copy is written in the same edit.
        val enc = SecureStore.encrypt(toJson(forStorage = true).toString())
        if (enc != null) {
            val e = prefs().edit().putString("settings_enc", enc)
            legacyKeys.forEach { e.remove(it) }
            e.apply()
            return
        }
        // Encryption unavailable: fall back to legacy plaintext keys so
        // settings are never lost.
        prefs().edit()
            .putBoolean("gridView", gridView).putInt("columns", columns)
                        .putString("defaultSort", defaultSort).putInt("darkness", darkness)
            .putInt("accentArgb", accentArgb).putString("bgImagePath", bgImagePath).putString("bgStyle", bgStyle).putString("shapeStyle", shapeStyle).putFloat("fontScale", fontScale).putBoolean("eyeNightMode", eyeNightMode)
            .putInt("doubleTapSec", doubleTapSec)
            .putBoolean("gBright", gestureBrightness).putBoolean("gVol", gestureVolume)
            .putBoolean("gSeek", gestureSeek).putFloat("longPressSpeed", longPressSpeed)
            .putFloat("defaultSpeed", defaultSpeed).putBoolean("resumeOn", resumeOn)
            .putInt("resumeThresholdSec", resumeThresholdSec)
            .putBoolean("autoplayNext", autoplayNext).putBoolean("backgroundPlay", backgroundPlay)
            .putBoolean("pipOn", pipOn).putBoolean("lockByDefault", lockByDefault)
            .putFloat("subtitleSize", subtitleSize).putInt("subtitleColorArgb", subtitleColorArgb)
            .putFloat("subtitleBgAlpha", subtitleBgAlpha).putFloat("subtitleBottom", subtitleBottom)
            .putFloat("subtitlePos", subtitlePos).putString("subtitleLayout", subtitleLayout)
            .putBoolean("subtitleSmart", subtitleSmart)
            .putString("subtitleFont", subtitleFont).putBoolean("subtitleBold", subtitleBold)
            .putFloat("subtitleOutline", subtitleOutline).putInt("subtitleBgColorArgb", subtitleBgColorArgb)
            .putBoolean("subtitleAutoDownload", subtitleAutoDownload).putBoolean("adBlock", adBlock)
            .putString("prefAudioLang", prefAudioLang).putString("prefSubLang", prefSubLang)
            .putString("appLanguage", appLanguage)
            .putInt("hideShortSec", hideShortSec).putBoolean("seriesGrouping", seriesGrouping)
            .putStringSet("excludedFolders", excludedFolders)
            .putBoolean("onboarded", onboarded).putBoolean("animations", animations)
            .putInt("photosColumns", photosColumns)
            .putBoolean("photosDayHeadings", photosDayHeadings).putString("performanceMode", performanceMode).putInt("movieMinMinutes", movieMinMinutes)
            .putString("autoScan", autoScan).putLong("lastScanAt", lastScanAt)
            .putBoolean("appLockEnabled", appLockEnabled)
            .putString("appLockSalt", appLockSalt).putString("appLockHash", appLockHash)
            .apply()
    }

    fun toJson(forStorage: Boolean = false): JSONObject = JSONObject().apply {
        put("gridView", gridView); put("columns", columns)
        put("defaultSort", defaultSort); put("darkness", darkness)
        put("accentArgb", accentArgb); put("bgImagePath", bgImagePath)
        put("bgStyle", bgStyle); put("shapeStyle", shapeStyle)
        put("adBlock", adBlock)
        put("fontScale", fontScale.toDouble()); put("eyeNightMode", eyeNightMode)
        put("doubleTapSec", doubleTapSec); put("gBright", gestureBrightness)
        put("gVol", gestureVolume); put("gSeek", gestureSeek)
        put("longPressSpeed", longPressSpeed.toDouble()); put("defaultSpeed", defaultSpeed.toDouble())
        put("resumeOn", resumeOn); put("resumeThresholdSec", resumeThresholdSec)
        put("autoplayNext", autoplayNext); put("backgroundPlay", backgroundPlay)
        put("pipOn", pipOn); put("lockByDefault", lockByDefault)
        put("subtitleSize", subtitleSize.toDouble()); put("subtitleColorArgb", subtitleColorArgb)
        put("subtitleBgAlpha", subtitleBgAlpha.toDouble()); put("subtitleBottom", subtitleBottom.toDouble())
        put("subtitleFont", subtitleFont); put("subtitleBold", subtitleBold)
        put("subtitleOutline", subtitleOutline.toDouble())
        put("subtitleBgColorArgb", subtitleBgColorArgb)
        // v2.7.1 (audit): these four were missing from the encrypted
        // blob, so position/layout/smart/auto-download reset on
        // every cold start and vanished from backups.
        put("subtitlePos", subtitlePos.toDouble())
        put("subtitleLayout", subtitleLayout)
        put("subtitleSmart", subtitleSmart)
        put("subtitleAutoDownload", subtitleAutoDownload)
        put("prefAudioLang", prefAudioLang); put("prefSubLang", prefSubLang)
        put("appLanguage", appLanguage)
        put("hideShortSec", hideShortSec); put("seriesGrouping", seriesGrouping)
        put("excludedFolders", JSONArray(excludedFolders.toList())); put("animations", animations); put("performanceMode", performanceMode); put("movieMinMinutes", movieMinMinutes); put("autoScan", autoScan)
        put("onboarded", onboarded)
        put("photosColumns", photosColumns)
        put("photosDayHeadings", photosDayHeadings)
        if (forStorage) {
            // Device-local only: never in a backup file.
            put("lastScanAt", lastScanAt)
            put("appLockEnabled", appLockEnabled)
            put("appLockSalt", appLockSalt); put("appLockHash", appLockHash)
        }
    }

    fun fromJson(o: JSONObject, fromStorage: Boolean = false) {
        gridView = o.optBoolean("gridView", true); columns = o.optInt("columns", 3)
                defaultSort = o.optString("defaultSort", "Recent"); darkness = o.optInt("darkness", 1)
        accentArgb = o.optInt("accentArgb", accentArgb)
        bgImagePath = o.optString("bgImagePath", "")
        bgStyle = o.optString("bgStyle", "Spec")
        shapeStyle = o.optString("shapeStyle", shapeStyle)
        adBlock = o.optBoolean("adBlock", true)
        fontScale = o.optDouble("fontScale", 1.0).toFloat()
        eyeNightMode = o.optBoolean("eyeNightMode", false)
        doubleTapSec = o.optInt("doubleTapSec", 10)
        gestureBrightness = o.optBoolean("gBright", true); gestureVolume = o.optBoolean("gVol", true)
        gestureSeek = o.optBoolean("gSeek", true)
        longPressSpeed = o.optDouble("longPressSpeed", 2.0).toFloat()
        defaultSpeed = o.optDouble("defaultSpeed", 1.0).toFloat()
        resumeOn = o.optBoolean("resumeOn", true); resumeThresholdSec = o.optInt("resumeThresholdSec", 5)
        autoplayNext = o.optBoolean("autoplayNext", true); backgroundPlay = o.optBoolean("backgroundPlay", true)
        pipOn = o.optBoolean("pipOn", true); lockByDefault = o.optBoolean("lockByDefault", false)
        subtitleSize = o.optDouble("subtitleSize", 18.0).toFloat()
        subtitleColorArgb = o.optInt("subtitleColorArgb", subtitleColorArgb)
        subtitleBgAlpha = o.optDouble("subtitleBgAlpha", 0.5).toFloat()
        subtitleBottom = o.optDouble("subtitleBottom", 0.08).toFloat()
        subtitleFont = o.optString("subtitleFont", "Default")
        subtitleBold = o.optBoolean("subtitleBold", true)
        subtitleOutline = o.optDouble("subtitleOutline", 1.0).toFloat()
        subtitleBgColorArgb = o.optInt("subtitleBgColorArgb", 0xFF000000.toInt())
        subtitlePos = o.optDouble("subtitlePos", subtitlePos.toDouble()).toFloat()
        subtitleLayout = o.optString("subtitleLayout", subtitleLayout)
        subtitleSmart = o.optBoolean("subtitleSmart", subtitleSmart)
        subtitleAutoDownload = o.optBoolean("subtitleAutoDownload", subtitleAutoDownload)
        prefAudioLang = o.optString("prefAudioLang", ""); prefSubLang = o.optString("prefSubLang", "")
        appLanguage = o.optString("appLanguage", "")
        hideShortSec = o.optInt("hideShortSec", 0); seriesGrouping = o.optBoolean("seriesGrouping", true); animations = o.optBoolean("animations", true); performanceMode = o.optString("performanceMode", "Auto"); movieMinMinutes = o.optInt("movieMinMinutes", 40)
        autoScan = o.optString("autoScan", autoScan)
        onboarded = o.optBoolean("onboarded", onboarded)
        photosColumns = o.optInt("photosColumns", photosColumns)
        photosDayHeadings = o.optBoolean("photosDayHeadings", photosDayHeadings)
        if (fromStorage) {
            lastScanAt = o.optLong("lastScanAt", 0L)
            appLockEnabled = o.optBoolean("appLockEnabled", false)
            appLockSalt = o.optString("appLockSalt", "")
            appLockHash = o.optString("appLockHash", "")
            if (appLockSalt.isEmpty() || appLockHash.isEmpty()) appLockEnabled = false
        }
        val arr = o.optJSONArray("excludedFolders")
        excludedFolders = if (arr == null) emptySet()
            else (0 until arr.length()).map { arr.optString(it) }.toSet()
        sanitize()
        save()
    }
}

data class LocalProfile(
    val id: String, var name: String, var coverArgb: Int,
    // v2.6.7 Netflix-style profiles: salted PBKDF2 PIN hash only
    // (PIN itself never stored/exported), access permissions,
    // guest flag. Empty denied = full access (admin always full).
    var pinSalt: String = "", var pinHash: String = "",
    var denied: Set<String> = emptySet(), var guest: Boolean = false
) {
    val hasPin: Boolean get() = pinSalt.isNotEmpty() && pinHash.isNotEmpty()
}

/** Areas a profile can be denied (hidden UI when denied). */
object ProfileAreas {
    val ALL = listOf("vault", "downloads", "browser", "services",
        "storage", "backup", "settings", "arcade", "music", "books", "media")
    fun label(a: String) = when (a) {
        "vault" -> "Vault (lock)"; "downloads" -> "Downloads"
        "browser" -> "Browser"; "services" -> "Services"
        "storage" -> "Storage"; "backup" -> "Backup"
        "settings" -> "Settings"; "arcade" -> "Arcade games"
        "music" -> "Music"; "books" -> "Books"; else -> "Media library"
    }
}

object Profile {
    /** Hard cap (Shehab 2026-12-13): at most 3 local profiles.
     *  Every creation path (drawer, Who's watching, Settings,
     *  Edit profile, guest) must go through [add]. Data already
     *  over the cap (older builds / imported backup) is NEVER
     *  truncated or deleted here — it stays fully usable and
     *  switchable; only adding another is refused until the
     *  count drops below the cap. */
    const val MAX_PROFILES = 3
    val canAddProfile: Boolean get() = profiles.size < MAX_PROFILES
    fun limitMessage(): String = Settings.tr(
        "3 profiles max — delete one to add another.",
        "الحد الأقصى 3 حسابات — احذف واحدًا لإضافة آخر.")
    /** The ONLY way to create a profile. Returns false (and
     *  changes nothing) when already at [MAX_PROFILES]. */
    fun add(p: LocalProfile): Boolean {
        if (!canAddProfile) return false
        profiles = profiles + p
        save()
        return true
    }
    /** "Profile N" with N unused, so deleting one then adding
     *  never produces a duplicate name. */
    fun nextProfileName(): String {
        val names = profiles.map { it.name }.toSet()
        var n = profiles.size + 1
        while ("Profile $n" in names) n++
        return "Profile $n"
    }

    private var ctx: Context? = null
    var profiles by mutableStateOf<List<LocalProfile>>(listOf(LocalProfile("p1", "Profile", 0xFF232027.toInt())))
    var activeId by mutableStateOf("p1")
    val active: LocalProfile get() = profiles.firstOrNull { it.id == activeId } ?: profiles.first()

    fun init(context: Context) {
        ctx = context.applicationContext
        Perf.init(context)
        val p = ctx!!.getSharedPreferences("sebplayer_profile", Context.MODE_PRIVATE)
        val raw = SecureStore.getString(p, "profiles", null)
        if (raw != null) {
            try {
                val arr = JSONArray(raw)
                val list = (0 until arr.length()).map {
                    val o = arr.getJSONObject(it)
                    LocalProfile(o.optString("id", "p$it"), o.optString("name", "Profile"),
                        o.optInt("cover", 0xFF232027.toInt()),
                        o.optString("pinSalt", ""), o.optString("pinHash", ""),
                        o.optJSONArray("denied")?.let { a ->
                            (0 until a.length()).map { i -> a.optString(i) }.toSet()
                        } ?: emptySet(),
                        o.optBoolean("guest", false))
                }
                if (list.isNotEmpty()) profiles = list
            } catch (e: Exception) { }
        }
        activeId = SecureStore.getString(p, "activeId", profiles.first().id) ?: profiles.first().id
        // v2.6.8 (Shehab: picker on EVERY app open): Who's
        // watching is ON by default. The old "whoWatching" key
        // was written by every save() (default "0"), so it can't
        // tell "never chose" from "chose off" — migration uses a
        // new explicit-choice flag: absent => never chose =>
        // default ON (even if the old key says "0"); only an
        // explicit toggle in Profiles & users (setWhoWatching)
        // sets the flag and is then honoured forever.
        whoWatchingChosen =
            SecureStore.getString(p, "whoWatchingSet", "0") == "1"
        whoWatching = if (whoWatchingChosen)
            SecureStore.getString(p, "whoWatching", "1") == "1"
        else true
        autoLock = SecureStore.getString(p, "autoLock", "0") == "1"
        // Generous default timeout (30 min) for when auto-lock
        // is enabled; auto-lock itself stays OFF by default so
        // warm returns never re-ask Who's watching (v2.6.9).
        autoLockMinutes = (SecureStore.getString(p, "autoLockMinutes", "30")
            ?.toIntOrNull() ?: 30).takeIf { it in listOf(0, 1, 5, 15, 30) } ?: 30
    }

    var whoWatching by mutableStateOf(true)
    private var whoWatchingChosen = false
    /** The ONLY way to change the picker setting: records an
     *  explicit choice so the default-on migration never
     *  overrides the user again. Plain save() must NOT mark
     *  the choice as made. */
    fun chooseWhoWatching(on: Boolean) {
        whoWatchingChosen = true
        whoWatching = on
        save()
    }
    var autoLock by mutableStateOf(false)
    /** Minutes away before Who's watching returns; 0 = on leave. */
    var autoLockMinutes by mutableStateOf(30)
    val isAdmin: Boolean get() = activeId == profiles.firstOrNull()?.id
    /** v2.7.1 (audit): a profile created while the admin is
     *  PIN-locked (or by a non-admin) must not start with full
     *  access — that bypassed the admin PIN from Who's watching.
     *  It starts denied everywhere; the admin grants areas in
     *  Profiles & users. No admin PIN = nothing to bypass. */
    fun creationDenied(): Set<String> =
        if (profiles.firstOrNull()?.hasPin == true || !isAdmin)
            ProfileAreas.ALL.toSet() else emptySet()
    fun isAdmin(p: LocalProfile) = p.id == profiles.firstOrNull()?.id
    fun can(area: String): Boolean = isAdmin || area !in active.denied
    fun setPin(p: LocalProfile, pin: String?) {
        // 4-digit rule enforced here too (null/blank = remove).
        if (!pin.isNullOrBlank() && !isFourDigitPin(pin)) return
        if (pin.isNullOrBlank()) { p.pinSalt = ""; p.pinHash = "" }
        else {
            p.pinSalt = SecureStore.newSalt()
            p.pinHash = SecureStore.pinHash(pin, p.pinSalt)
        }
        save()
    }
    fun checkPin(p: LocalProfile, pin: String): Boolean =
        !p.hasPin || SecureStore.pinMatches(pin, p.pinSalt, p.pinHash)
    // Wrong-PIN throttle kept HERE (not in the dialog) so
    // cancelling and reopening the PIN pad can't reset it.
    // In-memory only: 5 wrong tries => 30s lock for that profile.
    private val pinFails = mutableMapOf<String, Pair<Int, Long>>()
    fun pinLockedUntil(id: String): Long = pinFails[id]?.second ?: 0L
    /** Records a wrong try; returns lock-until epoch ms (0 = not locked). */
    fun recordPinFailure(id: String): Long {
        val tries = (pinFails[id]?.first ?: 0) + 1
        val until = if (tries >= 5)
            System.currentTimeMillis() + 30_000 else 0L
        pinFails[id] = (if (until > 0) 0 else tries) to until
        return until
    }
    fun recordPinSuccess(id: String) { pinFails.remove(id) }
    /** Create the limited Guest profile if none exists.
     *  Returns it, or null at the 3-profile cap / guest exists. */
    fun addGuest(): LocalProfile? {
        profiles.firstOrNull { it.guest }?.let { return it }
        val g = LocalProfile("guest${System.currentTimeMillis()}",
            "Guest", 0xFF232027.toInt(),
            denied = setOf("vault", "settings", "backup", "storage"),
            guest = true)
        return if (add(g)) g else null
    }
    /** Switch active profile (caller verified PIN). */
    fun switchTo(id: String) {
        if (profiles.none { it.id == id }) return
        activeId = id; save(); Store.onProfileChanged()
    }
    fun delete(p: LocalProfile) {
        if (isAdmin(p) || profiles.size <= 1) return
        profiles = profiles.filter { it.id != p.id }
        if (activeId == p.id) activeId = profiles.first().id
        runCatching { avatarFileFor(p.id).delete() }
        save(); Store.onProfileChanged()
    }

    fun save() {
        val arr = JSONArray()
        profiles.forEach { arr.put(JSONObject().apply {
            put("id", it.id); put("name", it.name); put("cover", it.coverArgb)
            put("pinSalt", it.pinSalt); put("pinHash", it.pinHash)
            put("denied", JSONArray(it.denied.toList()))
            put("guest", it.guest) }) }
        val e = ctx!!.getSharedPreferences("sebplayer_profile", Context.MODE_PRIVATE).edit()
        SecureStore.putString(e, "profiles", arr.toString())
        SecureStore.putString(e, "activeId", activeId)
        SecureStore.putString(e, "whoWatching", if (whoWatching) "1" else "0")
        SecureStore.putString(e, "whoWatchingSet",
            if (whoWatchingChosen) "1" else "0")
        SecureStore.putString(e, "autoLock", if (autoLock) "1" else "0")
        SecureStore.putString(e, "autoLockMinutes", autoLockMinutes.toString())
        e.apply()
        profiles = profiles.toList()
    }

    /** Sanitized per-profile avatar file (id may come from a backup). */
    fun avatarFileFor(id: String): java.io.File = java.io.File(ctx!!.filesDir,
        "avatar_" + id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64)
            .ifBlank { "profile" } + ".jpg")
    fun avatarFile(): java.io.File = avatarFileFor(activeId)

    fun toJson(): JSONObject = JSONObject().apply {
        put("activeId", activeId)
        put("profiles", JSONArray().apply {
            profiles.forEach { put(JSONObject().apply {
                put("id", it.id); put("name", it.name); put("cover", it.coverArgb)
                put("denied", JSONArray(it.denied.toList()))
                put("guest", it.guest) }) }
        })
    }

    fun fromJson(o: JSONObject) {
        val arr = o.optJSONArray("profiles") ?: return
        val list = (0 until arr.length()).mapNotNull {
            val x = arr.optJSONObject(it) ?: return@mapNotNull null
            LocalProfile(x.optString("id", "p$it").ifBlank { "p$it" },
                x.optString("name", "Profile").ifBlank { "Profile" },
                x.optInt("cover", 0xFF232027.toInt()),
                denied = x.optJSONArray("denied")?.let { a ->
                    (0 until a.length()).map { i -> a.optString(i) }.toSet()
                } ?: emptySet(),
                guest = x.optBoolean("guest", false))
        }
        if (list.isNotEmpty()) {
            profiles = list
            activeId = o.optString("activeId", list.first().id)
                .takeIf { id -> list.any { it.id == id } } ?: list.first().id
            save()
        }
    }
}

/**
 * Adaptive performance tiers so SeB stays smooth on very weak phones
 * (1-2 GB RAM, old SoCs) without dumbing it down on strong ones.
 * Tier is detected from total RAM / low-RAM flag / CPU cores; the
 * user can override in Settings > Display > Performance mode.
 */
object Perf {
    // 0 = very weak, 1 = low-end, 2 = normal, 3 = strong
    var detectedTier: Int = 2; private set
    var ramGb: Double = 0.0; private set
    fun init(context: Context) {
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE)
                as android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            ramGb = mi.totalMem / 1073741824.0
            val cores = Runtime.getRuntime().availableProcessors()
            detectedTier = when {
                am.isLowRamDevice || ramGb < 2.2 -> 0
                ramGb < 3.4 || cores <= 4 -> 1
                ramGb < 6.0 -> 2
                else -> 3
            }
        }
    }
    val tier: Int get() = when (Settings.performanceMode) {
        "Performance" -> 0
        "Balanced" -> minOf(detectedTier, 2).coerceAtLeast(1)
        "Quality" -> 3
        else -> detectedTier
    }
    val tierLabel: String get() = listOf(
        "very weak device", "low-end device", "normal device", "strong device")[tier]
    /** Concurrent poster/frame jobs while scrolling. */
    val imageConcurrency: Int get() = listOf(1, 1, 2, 3)[tier]
    /** Longest edge (px) for decoded posters/frames. */
    val imageMaxPx: Int get() = listOf(160, 200, 270, 360)[tier]
    /** In-memory image cache budget (KB) per cache. */
    val imageCacheKb: Int get() = listOf(3, 5, 8, 12)[tier] * 1024
    /** Retriever frame extraction is the priciest scroll work; skip on very weak. */
    val frameExtraction: Boolean get() = tier >= 1
    /** Prefetch posters for the whole library only when it won't hurt. */
    val prefetchPosters: Boolean get() = tier >= 2
    /** Decorative particles/drift only when the phone can afford them. */
    val particlesAllowed: Boolean get() = tier >= 2
    /** Plain-words summary of what the current tier actually does. */
    val effectSummary: String get() = when (tier) {
        0 -> "Short fade animations, no particles, smallest posters " +
            "(${imageMaxPx}px), one image at a time — smoothest on weak phones."
        1 -> "Shorter gentle animations, no heavy particles, small " +
            "posters (${imageMaxPx}px), light caching."
        2 -> "Full animations and particles, clear posters " +
            "(${imageMaxPx}px), poster prefetch on."
        else -> "Full animations and particles, sharpest posters " +
            "(${imageMaxPx}px), fastest image loading."
    }
}
