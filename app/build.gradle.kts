import com.android.build.api.artifact.SingleArtifact
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.openui)
}

val uploadKey = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use(::load) } }

// The NDK proot is built with (scripts/fetch-proot.sh); wlbridge uses the same one.
val prootNdk = rootProject.file("scripts/fetch-proot.sh").readLines().first { it.startsWith("NDK_VERSION=") }.substringAfter('=')

val sherpaAar = file("libs/sherpa-onnx.aar")
val localEdge = providers.gradleProperty("localEdge").orNull == "true"
val petrDeckOptIn = providers.gradleProperty("petrDeckOptIn").orNull == "true"
val petrLockedVoice = providers.gradleProperty("petrLockedVoice").orNull == "true"
val edgeDir = file("libs/edge")
val editorLibrary = edgeDir.resolve("native/arm64-v8a/liboma_editor.so")
val localEditor = localEdge && editorLibrary.isFile
if (localEditor) {
    val digest = MessageDigest.getInstance("SHA-256").digest(editorLibrary.readBytes()).joinToString("") { "%02x".format(it) }
    val checksum = File(editorLibrary.path + ".sha256")
    check(checksum.isFile && checksum.readText().trim() == digest && edgeDir.resolve("assets/edge-editor.json").isFile) {
        "Run scripts/fetch-giga-editor.sh to prepare Giga600M"
    }
}
val edgeAars = listOf("giga-edge", "gigaedge-enhance-sdk", "gigaedge-enhance-model-quality48").map { edgeDir.resolve("$it-release.aar") }
if (localEdge) {
    for (key in listOf("asr", "voice_2", "voice_3", "archives")) {
        check(edgeDir.resolve("assets/edge-$key.json").isFile) { "Run scripts/fetch-giga-edge.sh to prepare $key" }
    }
    for (aar in edgeAars) {
        val digest = aar.takeIf { it.isFile }?.readBytes()?.let { MessageDigest.getInstance("SHA-256").digest(it) }?.joinToString("") { "%02x".format(it) }
        val checksum = File(aar.path + ".sha256")
        check(digest != null && checksum.isFile && checksum.readText().trim() == digest) { "Run scripts/fetch-giga-edge.sh to prepare $aar" }
    }
    ZipFile(edgeAars.first()).use {
        check(it.getEntry("jni/arm64-v8a/libgiga_edge.so") != null) { "Missing arm64 GigaEdge. Run scripts/fetch-giga-edge.sh" }
    }
}

android {
    namespace = "dev.omalauncher"
    sourceSets.getByName("main") {
        kotlin.srcDir(if (localEdge) "src/withEdge/kotlin" else "src/withoutEdge/kotlin")
        if (localEditor) jniLibs.srcDir(edgeDir.resolve("native"))
        if (localEdge) assets.srcDir(edgeDir.resolve("assets"))
    }
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    ndkVersion = prootNdk

    defaultConfig {
        buildConfigField("boolean", "GIGA_EDITOR", localEditor.toString())
        buildConfigField("boolean", "PETR_DECK_OPT_IN", petrDeckOptIn.toString())
        buildConfigField("boolean", "PETR_LOCKED_VOICE", petrLockedVoice.toString())
        manifestPlaceholders["petrHandsFree"] = petrLockedVoice.toString()
        applicationId = "dev.omalauncher"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 29
        targetSdk = 37
        versionCode = 51
        versionName = "1.15.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures {
        buildConfig = true
        aidl = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // Play's in-app updates library is closed source; F-Droid builds the foss flavor, without it.
    flavorDimensions += "store"
    productFlavors {
        create("foss") {
            dimension = "store"
            isDefault = true
        }
        create("play") { dimension = "store" }
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    packaging {
        jniLibs {
            // Extract .so files to nativeLibraryDir: proot is exec'd from there.
            useLegacyPackaging = true
            keepDebugSymbols += listOf("**/libproot.so", "**/libproot-loader.so")
        }
    }

    // Play's language splits would carry only the phone's language; settings can pick another (AppLanguage).
    bundle { language { enableSplit = false } }

    // android.util.Log and friends are no-ops in JVM tests instead of throwing.
    testOptions { unitTests.isReturnDefaultValues = true }

    signingConfigs {
        create("release") {
            uploadKey?.let {
                storeFile = rootProject.file(it.getProperty("storeFile"))
                storePassword = it.getProperty("storePassword")
                keyAlias = it.getProperty("keyAlias")
                keyPassword = it.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // en-XA and ar-XB: text that stays plain English or left-to-right there isn't in res/ yet.
        debug { isPseudoLocalesEnabled = true }
        release {
            isMinifyEnabled = true
            if (localEdge) proguardFiles("proguard-edge.pro")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-sherpa.pro", "proguard-room.pro", "proguard-overlay.pro", "proguard-reproducible.pro")
            signingConfig = signingConfigs.getByName(if (uploadKey != null) "release" else "debug")
        }
    }
}

tasks.withType<Test>().configureEach {
    inputs.dir("src/main/assets/widgets")
    inputs.dir("src/main/cpp")
    inputs.dir("src/main/assets")
    inputs.dir(rootProject.file("owl/src"))
    inputs.dir(rootProject.file("scripts"))
    inputs.dir(rootProject.file("patches"))
    inputs.files(rootProject.file("build.gradle.kts"), rootProject.file("settings.gradle.kts"), rootProject.file("owl/build.gradle.kts"))
    inputs.files(rootProject.fileTree("store") { include("**/*.py") })
}

tasks.matching { it.name.matches(Regex("pre\\w*ReleaseBuild")) }.configureEach {
    val proot = file("src/main/jniLibs/arm64-v8a/libproot.so")
    doFirst { check(proot.exists()) { "$proot is missing; run scripts/fetch-proot.sh" } }
}

// Gitignored libraries don't follow a pull. CI lints a debug build without any.
tasks.matching { it.name.matches(Regex("pre\\w*(Debug|Release)Build")) }.configureEach {
    val libs = file("src/main/jniLibs/arm64-v8a")
    val root = rootProject.projectDir
    val sources = listOf(rootProject.file("scripts/fetch-proot.sh")) +
        rootProject.fileTree("patches/proot").files.filter { !it.name.startsWith(".") }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }
    inputs.files(sources)
    doFirst {
        if (!File(libs, "libproot.so").exists()) return@doFirst
        val digest = MessageDigest.getInstance("SHA-256")
        sources.forEach { digest.update(it.readBytes()) }
        val now = digest.digest().joinToString("") { "%02x".format(it) }
        val built = File(libs, ".source").takeIf { it.isFile }?.readText()?.trim()
        check(built == now) { "$libs was built from an older patches/proot or scripts/fetch-proot.sh; run scripts/fetch-proot.sh" }
        val pinned = sources.first().readLines().first { it.startsWith("PROOT=") }.substringAfter('=')
        val binary = File(libs, "libproot.so").readBytes().toString(Charsets.ISO_8859_1)
        check("\u0000$pinned\u0000" in binary) { "$libs/libproot.so is not proot $pinned; run scripts/fetch-proot.sh" }
    }
}

tasks.matching { it.name.matches(Regex("pre\\w*(Debug|Release)Build")) }.configureEach {
    val vt = file("src/main/cpp/ghostty-vt")
    val script = rootProject.file("scripts/fetch-ghostty-vt.sh")
    inputs.file(script)
    doFirst {
        val built = File(vt, ".source").takeIf { it.isFile }?.readText()?.trim() ?: return@doFirst
        val now = MessageDigest.getInstance("SHA-256").digest(script.readBytes()).joinToString("") { "%02x".format(it) }
        check(built == now) { "$vt was built by an older scripts/fetch-ghostty-vt.sh; run it again" }
    }
}

tasks.matching { it.name.matches(Regex("pre\\w*(Debug|Release)Build")) }.configureEach {
    val script = rootProject.file("scripts/fetch-sherpa.sh")
    val aar = sherpaAar
    val source = File(aar.path + ".source")
    inputs.file(script)
    doFirst {
        check(aar.isFile) { "$aar is missing; run scripts/fetch-sherpa.sh" }
        val now = MessageDigest.getInstance("SHA-256").digest(script.readBytes()).joinToString("") { "%02x".format(it) }
        check(source.takeIf { it.isFile }?.readText()?.trim() == now) { "$aar was built by an older scripts/fetch-sherpa.sh; run it again" }
    }
}

abstract class CheckPlayPermissions : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val allowed: RegularFileProperty

    @get:OutputFile
    abstract val checked: RegularFileProperty

    @TaskAction
    fun check() {
        val declared =
            Regex("""<uses-permission(?:-sdk-23)?\s[^>]*?android:name="([^"]+)"""")
                .findAll(manifest.get().asFile.readText()).map { it.groupValues[1] }.toSortedSet()
        val listed = allowed.get().asFile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSortedSet()
        val added = declared - listed
        val gone = listed - declared
        check(added.isEmpty()) {
            "The play build asks for ${added.joinToString()}, which app/play-permissions.txt doesn't list. A permission Play " +
                "restricts goes in app/src/foss/AndroidManifest.xml, and the code checks context.declares(...) before using it. " +
                "Add it to play-permissions.txt only when Play allows it for this app."
        }
        check(gone.isEmpty()) { "The play build no longer asks for ${gone.joinToString()}: remove it from app/play-permissions.txt" }
        checked.get().asFile.writeText(declared.joinToString("\n", postfix = "\n"))
    }
}

androidComponents {
    onVariants(selector().withFlavor("store" to "play")) { variant ->
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val checkPermissions =
            tasks.register<CheckPlayPermissions>("check${name}Permissions") {
                manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
                allowed.set(layout.projectDirectory.file("play-permissions.txt"))
                checked.set(layout.buildDirectory.file("intermediates/play-permissions/${variant.name}.txt"))
            }
        tasks.matching { it.name in setOf("assemble$name", "bundle$name", "lint$name") }.configureEach { dependsOn(checkPermissions) }
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("app/compose-stability.conf"))
}

tasks.matching { it.name.startsWith("lintAnalyze") }.configureEach {
    mustRunAfter(tasks.matching { it.name.startsWith("ksp") })
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(platform(libs.ai.elements.bom))
    implementation(libs.ai.elements.chat)
    implementation(libs.ai.elements.ui)
    implementation(libs.commons.compress)
    implementation(libs.androidsvg)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation(libs.zxing.core)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(project(":owl"))
    implementation(files(sherpaAar))
    if (localEdge) implementation(files(edgeAars))
    "playImplementation"(libs.play.app.update)
    // Play's library brings fragment 1.0.0, too old for registerForActivityResult.
    "playImplementation"(libs.androidx.fragment)
    "fossImplementation"(libs.shizuku.api)
    "fossImplementation"(libs.shizuku.provider)
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation(libs.junit)
    // android.jar only has stubs of org.json.
    testImplementation(libs.org.json)
}
