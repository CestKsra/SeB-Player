import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.ksra.sebplayer"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.ksra.sebplayer"
        minSdk = 26
        targetSdk = 35
        // ABI splits below: armeabi-v7a + arm64-v8a
        // v2 of the design pass (bento home, Photos grid, swipe
        // triage, multi-select, entry clips from res/raw).
        versionCode = 185
        versionName = "3.15"
        // Drop unused library locales from the APK (app UI is English).
        resourceConfigurations += listOf("en", "ar")
    }
    signingConfigs {
        getByName("debug") {
            // Signing key location comes from local.properties
            // (seb.keystore=/path/to/keystore, seb.keystore.password,
            // seb.key.alias, seb.key.password) so no personal path or
            // secret is committed. Defaults are the standard Android
            // debug values; the same key must sign every release so
            // updates install over the installed app.
            val local = Properties().apply {
                val f = rootProject.file("local.properties")
                if (f.exists()) f.inputStream().use { load(it) }
            }
            val ksPath = local.getProperty("seb.keystore")
                ?: System.getenv("SEB_KEYSTORE")
                ?: "/home/hatch/workspace/tools/seb-debug.keystore"
            storeFile = file(ksPath)
            storePassword = local.getProperty("seb.keystore.password") ?: "android"
            keyAlias = local.getProperty("seb.key.alias") ?: "androiddebugkey"
            keyPassword = local.getProperty("seb.key.password") ?: "android"
        }
    }
    // Unit-test JVM heap: source-guard tests read the whole
    // (now large) source tree; the default test heap OOMed in CI.
    // code96 budget: 1g is ample for reading ~7MB of sources;
    // code95's 2g stacked on Gradle+Kotlin-daemon heaps and the
    // total peaked past runner RAM. One fork, heap dump on OOM.
    testOptions { unitTests.all {
        it.jvmArgs("-Djava.net.preferIPv4Stack=true",
            "-XX:+HeapDumpOnOutOfMemoryError")
        it.maxHeapSize = "1g"
        it.maxParallelForks = 1
    } }
    buildTypes {
        release {
            // R8 minify/obfuscate release builds. Debug APKs (the usual
            // test builds) are NOT minified. Keep rules: proguard-rules.pro
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    splits { abi {
        isEnable = true; reset()
        include("armeabi-v7a", "arm64-v8a")
        isUniversalApk = false
    } }
    lint { checkReleaseBuilds = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        jniLibs {
            // ytdlnis Python 3.14.8 (curl_cffi on arm64) ships the
            // same libpython.so/libpython.zip.so names as
            // youtubedl-android; the ytdlnis copy must win so
            // --impersonate works for TikTok's TLS bot wall.
            pickFirsts += setOf(
                "**/libpython.so", "**/libpython.zip.so")
            keepDebugSymbols += "**/*.so"
        }
        resources {
            excludes += listOf(
                "nonJvmMain/**", "commonMain/**", "nativeMain/**",
                "META-INF/*.kotlin_module",
                "META-INF/kotlin-project-structure-metadata.json",
                "META-INF/*.version",
                // code179 size phase 1: BouncyCastle Picnic
                // (post-quantum) parameter files, 1.23MB. SMB
                // uses BC for ordinary crypto only; nothing in
                // the app touches Picnic. Retest SMB on device.
                "org/bouncycastle/pqc/crypto/picnic/**",
                "org/bouncycastle/x509/CertPathReviewerMessages_*.properties"
            )
            pickFirsts += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
}
configurations.all {
    resolutionStrategy {
        force("androidx.collection:collection:1.4.0")
        force("androidx.collection:collection-ktx:1.4.0")
        force("androidx.collection:collection-jvm:1.4.0")
        force("androidx.appcompat:appcompat:1.4.2")
    }
}
dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    // code179: previews live in src/debug only.
    debugImplementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    val media3 = "1.7.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-session:$media3")
    // FFmpeg software decoders (HEVC Main10 etc.) for weak phones
    implementation("io.github.anilbeesetti:nextlib-media3ext:1.7.1-0.9.0")
    implementation("androidx.media:media:1.7.0")
    implementation(files("libs/zxing-core-3.5.3.jar")) // QR backup transfer (vendored, Apache-2.0)
    // Watch Party: WebSocket client for the relay (no socket stack existed).
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    // Real org.json on the JVM unit-test classpath (Android stub
    // jar throws): catalogue/settings JSON parsers are unit-tested.
    testImplementation("org.json:json:20240303")
    // Chromecast (Default Media Receiver) + SMB2/3 network shares.
    implementation("com.google.android.gms:play-services-cast-framework:21.5.0")
    implementation("androidx.mediarouter:mediarouter:1.6.0-beta01")
    implementation("com.hierynomus:smbj:0.11.5") {
        exclude(group = "org.bouncycastle", module = "bcprov-jdk15on")
    }
    implementation("org.bouncycastle:bcprov-jdk18on:1.77")
    implementation("com.frostwire:jlibtorrent-android:2.1.3.3")
    // Python 3.14.8 with curl_cffi pre-bundled (arm64-v8a) +
    // QuickJS; must precede youtubedl-android so its libpython
    // wins packaging pickFirsts. Fixes TikTok 403/no-impersonate.
    implementation("io.github.deniscerri:ytdlnis_packages.python:3.14.8") {
        // Native libs only: its transitives (core-ktx 1.17,
        // appcompat 1.7.1, material 1.13, kotlin-stdlib 2.2.10)
        // would force toolchain/API upgrades the app does not use.
        exclude(group = "androidx.core")
        exclude(group = "androidx.appcompat")
        exclude(group = "com.google.android.material")
        exclude(group = "org.jetbrains.kotlin")
    }
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1") {
        exclude(group = "androidx.appcompat")
    }
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1") {
        exclude(group = "androidx.appcompat")
    }
}

// Sequential heavy tasks (code99 CI OOM): the workflow runs
// testDebugUnitTest + assembleRelease together, which put debug
// compile, release compile, the test fork and R8 in one graph.
// With workers.max=1 they should already serialize, but make the
// order explicit so no two heavy JVM phases ever overlap and the
// 6g Kotlin daemon (gradle.properties) serves one compile at a
// time: debug compile -> release compile -> unit-test compile ->
// unit tests (1g fork) -> R8 minify. mustRunAfter only orders
// tasks already in the graph; it adds no new dependencies, so
// local single-task runs are unaffected.
val sebHeavyOrder = listOf(
    "compileDebugKotlin",
    "compileReleaseKotlin",
    "compileDebugUnitTestKotlin",
    "testDebugUnitTest",
    "minifyReleaseWithR8"
)
sebHeavyOrder.zipWithNext().forEach { (before, after) ->
    tasks.matching { it.name == after }.configureEach {
        mustRunAfter(before)
    }
}

// code180: imports fixed (Gradle Kotlin DSL `java`
// extension accessor shadows the java package, so fully
// qualified java.* names in the script body do not resolve;
// import the classes and use them unqualified).
// code179: curl_cffi FIRST, then phase-1 size pruning.
// pickFirsts did NOT reliably pick the ytdlnis Python: the
// shipped code178 arm64 APK contained Python 3.12 with no
// curl_cffi, so every --impersonate rung was guaranteed to
// fail on TikTok. Dependency order is not a guarantee, so
// after native libs merge we deterministically replace the
// arm64 libpython.so/libpython.zip.so with the ytdlnis
// 3.14.8 copies, prune build-time/test-only entries from
// the zip (libquickjs.a link archive, stdlib test/ensurepip/
// idlelib/tkinter, _test* modules, ncurses/readline libs
// yt-dlp never loads), and FAIL the build if curl_cffi is
// not inside the result. armeabi keeps its existing Python
// (curl_cffi is arm64-only; impersonate rungs already skip
// there). No feature is removed: yt-dlp, QuickJS (libqjs.so
// untouched) and all download paths stay.
val sebPythonPkg by configurations.creating { isTransitive = false }
dependencies {
    sebPythonPkg("io.github.deniscerri:ytdlnis_packages.python:3.14.8@aar")
}
listOf("Debug", "Release").forEach { variant ->
    tasks.matching { it.name == "merge${variant}NativeLibs" }
        .configureEach {
            inputs.files(sebPythonPkg)
            doLast {
                val aar = sebPythonPkg.singleFile
                val targets = outputs.files.flatMap { root ->
                    root.walkTopDown().filter {
                        it.isFile && it.name == "libpython.zip.so" &&
                            it.parentFile?.name == "arm64-v8a"
                    }.toList()
                }
                check(targets.isNotEmpty()) {
                    "sebPython: no arm64 libpython.zip.so in " +
                        "merge${variant}NativeLibs output"
                }
                ZipFile(aar).use { zip ->
                    val pyEntry = zip.getEntry(
                        "jni/arm64-v8a/libpython.zip.so")
                        ?: error("sebPython: ytdlnis AAR has no " +
                            "jni/arm64-v8a/libpython.zip.so")
                    val soEntry = zip.getEntry(
                        "jni/arm64-v8a/libpython.so")
                    val pyBytes = zip.getInputStream(pyEntry)
                        .readBytes()
                    val soBytes = soEntry?.let {
                        zip.getInputStream(it).readBytes() }
                    // Prune + verify curl_cffi in one pass.
                    val pruned = ByteArrayOutputStream()
                    var hasCurlCffi = false
                    var removed = 0
                    ZipInputStream(
                        ByteArrayInputStream(pyBytes)
                    ).use { zin ->
                        ZipOutputStream(pruned)
                            .use { zout ->
                                zout.setLevel(9)
                                var e = zin.nextEntry
                                while (e != null) {
                                    val n = e.name
                                    if (n.contains("curl_cffi/"))
                                        hasCurlCffi = true
                                    val drop =
                                        n == "usr/lib/quickjs/" +
                                            "libquickjs.a" ||
                                        Regex("usr/lib/python3\\.\\d+/" +
                                            "(test|ensurepip|idlelib|" +
                                            "tkinter)/")
                                            .containsMatchIn(n) ||
                                        n.contains("/lib-dynload/_test") ||
                                        n.contains("/lib-dynload/_curses") ||
                                        n.contains("/lib-dynload/_readline") ||
                                        Regex("usr/lib/lib(ncursesw?|" +
                                            "readline|history|panel|form|" +
                                            "menu)\\.so")
                                            .containsMatchIn(n)
                                    if (drop) removed++ else {
                                        zout.putNextEntry(
                                            ZipEntry(n))
                                        zin.copyTo(zout)
                                        zout.closeEntry()
                                    }
                                    e = zin.nextEntry
                                }
                            }
                    }
                    check(hasCurlCffi) {
                        "sebPython: curl_cffi missing from " +
                            "ytdlnis libpython.zip.so - refusing " +
                            "to ship a build where --impersonate " +
                            "cannot work"
                    }
                    targets.forEach { target ->
                        target.writeBytes(pruned.toByteArray())
                        if (soBytes != null) {
                            File(target.parentFile,
                                "libpython.so").writeBytes(soBytes)
                        }
                    }
                    logger.lifecycle("sebPython: arm64 Python " +
                        "replaced with ytdlnis 3.14.8, " +
                        "curl_cffi present, pruned $removed " +
                        "entries, zip ${pyBytes.size} -> " +
                        "${pruned.size()} bytes")
                }
            }
        }
}
