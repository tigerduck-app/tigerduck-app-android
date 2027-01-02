import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

// google-services plugin is consumed only by the `play` flavor. The JSON
// lives under src/play/ (not app root) so the plugin's per-variant scanner
// only registers a `process<Variant>GoogleServices` task for play* — fdroid
// variants stay clean and don't trip on the package-id mismatch caused by
// our `.fdroid` applicationIdSuffix. The plugin still has to be applied at
// project level, which we gate on the JSON's presence so a fresh checkout
// without it (e.g. the F-Droid buildserver) is buildable end-to-end.
val hasGoogleServices = file("src/play/google-services.json").exists() ||
        file("google-services.json").exists()
if (hasGoogleServices) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
    // Without this, building the fdroid flavor fails because the plugin
    // walks every variant and demands a google-services.json for each. With
    // the JSON only under src/play/, fdroid* variants now warn instead of
    // erroring; play* variants still pick up the file and process it.
    extensions.configure<com.google.gms.googleservices.GoogleServicesPlugin.GoogleServicesPluginConfig> {
        missingGoogleServicesStrategy =
            com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy.IGNORE
    }
}

// Pull dev push-server URL out of root-level local.properties so it never
// ends up in VCS. project.findProperty() only reads gradle.properties,
// so do it manually here.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

/**
 * Hands a test a file's path as a system property and declares the file an
 * input of the test task, so the two cannot drift apart.
 */
class InputFileProperty(
    @get:Input val name: String,
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) val file: File,
) : CommandLineArgumentProvider {
    override fun asArguments() = listOf("-D$name=${file.absolutePath}")
}

fun localProp(key: String, default: String = ""): String =
    localProps.getProperty(key) ?: (project.findProperty(key) as? String) ?: default

/**
 * libVLC's libraries, some 22 MB to download, are left out of the bundle Google Play gets, which has
 * them in a module of its own (:decoder) for the app to ask for when a file first needs them. Every
 * other build has no Play to ask and keeps them inside: F-Droid's, the Play APK on GitHub, a debug
 * build. So the bundle alone is built with -PdecoderOnDemand, and neither can be built the other's way.
 */
val decoderOnDemand = providers.gradleProperty("decoderOnDemand").isPresent
gradle.taskGraph.whenReady {
    val packaging = allTasks.filter { it.project == project }.map { it.name }.filter { it.startsWith("packagePlay") }
    val wrong = packaging.firstOrNull { if (decoderOnDemand) it in listOf("packagePlayDebug", "packagePlayRelease") else it.endsWith("Bundle") }
    if (wrong != null) {
        throw GradleException(
            if (decoderOnDemand) "$wrong: an APK has libVLC's libraries inside. Build it without -PdecoderOnDemand."
            else "$wrong: a Play bundle has libVLC's libraries in a module of its own. Build it with -PdecoderOnDemand, and alone.",
        )
    }
}

android {
    namespace = "org.ntust.app.tigerduck"
    if (decoderOnDemand) dynamicFeatures += ":decoder"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "org.ntust.app.tigerduck"
        minSdk = 29
        targetSdk = 36
        versionCode = 33
        versionName = "4.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Earliest set expiry in :shared's BuiltInPins. Used by TigerDuckApp
        // to surface a logcat warning when the built-in pins are within 30
        // days of expiry; past it a set falls back to system CA trust unless
        // a TigerSync document extends it.
        // 2027-07-21T00:00:00Z = 1816128000000L epoch ms (the clubs set);
        // BuiltInPinsTest fails when it stops matching the table.
        buildConfigField("long", "PIN_EXPIRY_EPOCH", "1816128000000L")
    }

    signingConfigs {
        create("release") {
            storeFile = file("keystore.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    // The NDK whose strip takes the debug information out of the libraries' native code: libVLC's
    // libc++_shared.so for 64-bit ARM comes with 8 MB of it. The release workflows name the one their
    // runner has; without one a build goes on, and packages them as they came.
    providers.gradleProperty("stripWithNdk").orNull?.let { ndkVersion = it }

    buildTypes {
        debug {
            // Default to the local backend, NOT production — a debug build must
            // never silently hit api.tigerduck.app (mirrors the iOS Debug
            // resolver, which defaults to localhost). 10.0.2.2 is the Android
            // emulator's host-loopback (the Mac running the backend); physical
            // devices override `pushBaseUrl` in local.properties with the Mac's
            // LAN IP. Cleartext to this host is permitted by the debug network_security_config.
            buildConfigField(
                "String",
                "PUSH_BASE_URL",
                "\"${localProp("pushBaseUrl", "http://10.0.2.2:40000/v3")}\"",
            )
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            ndk {
                debugSymbolLevel = "FULL"
            }
            val keystoreFile = file("keystore.jks")
            if (keystoreFile.exists() && System.getenv("KEYSTORE_PASSWORD")?.isNotEmpty() == true) {
                signingConfig = signingConfigs.getByName("release")
            }
            buildConfigField(
                "String",
                "PUSH_BASE_URL",
                "\"${
                    System.getenv("PUSH_BASE_URL")
                        ?: localProp("pushBaseUrlRelease", "https://api.tigerduck.app/v3")
                }\"",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            // Matches :shared. Without it any JVM unit test that reaches a
            // real android.util.Log call throws "not mocked", which would
            // limit migration and cache coverage to log-free code paths.
            isReturnDefaultValues = true
            // Merged resources and manifest for Robolectric, so a Compose UI
            // test can resolve stringResource and launch the ui-test-manifest
            // ComponentActivity. CI runs the debug unit tests only, the
            // variant that manifest is added to.
            isIncludeAndroidResources = true
            // Robolectric's API 36 sandbox sets up ApplicationSharedMemory by
            // writing a FileDescriptor through jdk.internal.access.SharedSecrets,
            // which java.base does not export. Without this, any test pinned
            // to API 36 fails before its first line runs.
            all { it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED") }
            // Gradle gives each test JVM 512 MB. One JVM running the whole suite
            // filled that: G1 ran out of room to copy into and stopped for a
            // full collection, which a 4-core CI runner took long enough over
            // for a Glance test's 10 s wait to run out (WidgetScaleTest). At
            // 320 MB it ran out of memory; at 1 GB it never collects in full.
            all { it.maxHeapSize = "1g" }
            // The test classes are dealt out to several JVMs at once: half the
            // cores, and at most four. A CI runner's four cores are two, with two
            // threads each, which one JVM nearly keeps busy: there two JVMs took
            // the suite from 126-133 s to 105-114 s, and three were no faster
            // for 1.5 GB more. Where there are more cores the JVMs gain more:
            // four on sixteen took 52-65 s, against 103-123 s for one. Each JVM
            // builds the Robolectric sandboxes its own classes need.
            all { it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4) }
            // The pull request gate runs both flavors' suites side by side, and all but a few of their
            // tests are the same ones of src/test: with -PhalfOfCommonTests=0 and =1 each leg runs its
            // own half of those. A test that speaks of a flavor, and what either suite alone has, runs
            // in both. Without the property everything runs.
            providers.gradleProperty("halfOfCommonTests").orNull?.toInt()?.let { half ->
                val common = file("src/test/java")
                all {
                    it.exclude { element ->
                        val test = element.path.substringBefore('$').removeSuffix(".class")
                        val source = common.resolve("$test.kt")
                        !element.isDirectory && !test.endsWith("Export") && Math.floorMod(test.hashCode(), 2) != half &&
                            source.isFile && !source.readText().contains(Regex("fdroid|flavor", RegexOption.IGNORE_CASE))
                    }
                }
            }
            // ReleaseLogRulesTest reads the R8 rules, which are no input of the
            // test task otherwise: a change to them alone would leave it UP-TO-DATE.
            all { it.inputs.file("proguard-rules.pro") }
            // BuiltInPinsTest reads both network configs, to check no pin-set
            // is left in them. They reach the test only through these
            // providers, which declare each file an input, so an edit to the
            // XML alone reruns the checks.
            all {
                it.jvmArgumentProviders += InputFileProperty(
                    "tigerduck.nsc.release", file("src/main/res/xml/network_security_config.xml"),
                )
                it.jvmArgumentProviders += InputFileProperty(
                    "tigerduck.nsc.debug", file("src/debug/res/xml/network_security_config.xml"),
                )
            }
            // ReleaseLogLinesTest and AllHttpsClientsPinnedTest read the watch's
            // sources too, and BuiltInPinsTest the watch's manifest, network
            // config and build file, which nothing here builds.
            all {
                it.inputs.files(
                    fileTree("../wear/src/main") { include("**/*.kt", "AndroidManifest.xml", "res/xml/**") },
                    file("../wear/build.gradle.kts"),
                ).withPathSensitivity(PathSensitivity.RELATIVE)
            }
            // AccountStateInventoryTest and AccountSwitchTest read the account state inventory
            // and every source set's sources, the other flavor's and debug's included, which a
            // test task of one variant does not compile.
            all {
                it.inputs.files(
                    file("../docs/account-state.md"),
                    fileTree("src") { include("main/java/**/*.kt", "play/java/**/*.kt", "fdroid/java/**/*.kt", "debug/java/**/*.kt") },
                ).withPathSensitivity(PathSensitivity.RELATIVE)
            }
        }
    }

    // Two distribution channels:
    //   * play   — Google Play Store + sideload. Uses FCM for real-time push.
    //   * fdroid — F-Droid. 100% FOSS, no Google Play Services. The
    //              announcements list still works (manual refresh / open-app
    //              poll); push is simply absent. Add UnifiedPush here later
    //              if real-time delivery becomes a requirement.
    flavorDimensions += "distribution"
    productFlavors {
        create("play") {
            dimension = "distribution"
            // No suffix — this is the canonical applicationId.
            // The variant Android Studio opens on. Without this AGP picks the
            // first flavor alphabetically, which is fdroid.
            isDefault = true
        }
        create("fdroid") {
            dimension = "distribution"
            applicationIdSuffix = ".fdroid"
            versionNameSuffix = "-fdroid"
        }
    }

    // No `sourceSets { main { assets.directories.add(file("name-abbr")) } }`
    // here, deliberately. That maps the whole submodule in, which ships its
    // README and scraper script to every user and puts its LICENSE on
    // assets/LICENSE — the path the app's own licence is copied to, leaving
    // the merge order to decide which licence the page shows. copyLicenseAssets
    // below copies the two JSONs and both licences under distinct names.

    // Per-app language picker hands users any locale we ship, but Play's
    // default per-language AAB splits only deliver the split matching the
    // device's system locale at install time. Result: picking any other
    // language falls back to values/ (English) because that locale's
    // strings.xml isn't on disk. Bundle every language into the base APK
    // so the picker always has resources to resolve against. The added
    // install size is small — strings.xml only, no per-language assets.
    bundle {
        language {
            enableSplit = false
        }
    }

    packaging {
        resources {
            // angus-mail, jakarta.mail-api, angus-activation and
            // jakarta.activation-api each ship these, and all four differ.
            // Concatenate them: picking one silently drops the other three,
            // which are the notices those projects publish to be
            // redistributed with the code.
            merges += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md")
        }
        jniLibs {
            // libVLC, some 20 MB compressed for each kind of processor, is for phones and tablets,
            // whose are ARM. On x86 the viewer goes without it (SoftwarePlayback.available).
            excludes += setOf("lib/x86/libvlc*.so", "lib/x86_64/libvlc*.so", "lib/x86/libc++_shared.so", "lib/x86_64/libc++_shared.so")
            if (decoderOnDemand) excludes += setOf("lib/*/libvlc*.so", "lib/*/libc++_shared.so")
        }
    }
}

// Fail fast if the name-abbr submodule wasn't checked out — otherwise the
// app silently ships without abbreviation JSONs (the loader catches the
// FileNotFoundException and returns an empty map). v1.3.2 hit Play Store
// in exactly this state because the release workflows were missing
// `submodules: true` on actions/checkout.
val verifyNameAbbrSubmodule = tasks.register("verifyNameAbbrSubmodule") {
    val nameAbbrDir = rootProject.file("name-abbr")
    // Explicit contract: files the runtime loader requires by name, plus
    // the submodule's own LICENSE, which the licences page shows because
    // this data ships under MIT rather than the app's AGPL. Update this
    // list when a loader starts reading additional JSONs.
    val requiredFiles = listOf("class-name-abbr.json", "classroom-name-abbr.json", "club-search-keywords.json", "LICENSE")
    doLast {
        val hint =
            "Run `git submodule update --init` (or pass submodules: true to actions/checkout in CI)."
        val jsonFiles = nameAbbrDir.listFiles { f -> f.isFile && f.extension == "json" }.orEmpty()
        if (jsonFiles.isEmpty()) {
            throw GradleException("name-abbr submodule is empty (no JSON files in $nameAbbrDir). $hint")
        }
        val missing = requiredFiles.filterNot { nameAbbrDir.resolve(it).exists() }
        if (missing.isNotEmpty()) {
            throw GradleException("name-abbr submodule is missing required files: $missing. $hint")
        }
    }
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }
    .configureEach { dependsOn(verifyNameAbbrSubmodule) }

// Assets the licences page and the abbreviation loader read at runtime,
// copied on every build so neither can drift from the file it came from.
// Each lands under its own name: two files called LICENSE competing for
// assets/LICENSE is how the app's own licence and name-abbr's used to
// collide, with only the merge order deciding which one the page showed.
abstract class CopyLicenseAssets : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val appLicense: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val nameAbbrLicense: RegularFileProperty

    /** `class-name-abbr.json`, `classroom-name-abbr.json` and `club-search-keywords.json`, under their own names. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val nameAbbrData: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get()
        appLicense.get().asFile.copyTo(out.file("tigerduck-license.txt").asFile, overwrite = true)
        nameAbbrLicense.get().asFile.copyTo(out.file("name-abbr-license.txt").asFile, overwrite = true)
        nameAbbrData.forEach { it.copyTo(out.file(it.name).asFile, overwrite = true) }
    }
}

val copyLicenseAssets = tasks.register<CopyLicenseAssets>("copyLicenseAssets") {
    dependsOn(verifyNameAbbrSubmodule)
    val nameAbbr = rootProject.layout.projectDirectory.dir("name-abbr")
    appLicense.set(rootProject.layout.projectDirectory.file("LICENSE"))
    nameAbbrLicense.set(nameAbbr.file("LICENSE"))
    nameAbbrData.from(
        nameAbbr.file("class-name-abbr.json"), nameAbbr.file("classroom-name-abbr.json"), nameAbbr.file("club-search-keywords.json"),
    )
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyLicenseAssets, CopyLicenseAssets::outputDir)
    }
    // F-Droid and GitHub serve one APK for every phone, so libVLC's libraries are compressed in it.
    // Play cuts the bundle up by processor and compresses the download itself.
    onVariants(selector().withFlavor("distribution" to "fdroid")) { variant ->
        variant.packaging.jniLibs.useLegacyPackaging.set(true)
    }
    onVariants(selector().withFlavor("distribution" to "play").withBuildType("release")) { variant ->
        if (!decoderOnDemand) variant.packaging.jniLibs.useLegacyPackaging.set(true)
    }
    // The module is for Play alone.
    beforeVariants(selector().withFlavor("distribution" to "fdroid")) { if (decoderOnDemand) it.enable = false }
}

// Settings → Others → Open-source licences reads res/raw/aboutlibraries.json,
// one per flavor because play ships Firebase and Play Services and fdroid
// ships neither. Generated from each release variant's dependency graph,
// then committed. Regenerate after changing a dependency:
//   ./gradlew -PexportLicenses :app:exportLibraryDefinitionsPlayRelease :app:exportLibraryDefinitionsFdroidRelease
//
// The plugin is applied only for that command. Applied unconditionally it
// hooks every variant's resource generation, rebuilding the list and
// downloading licence texts on each build; the build itself (the F-Droid
// buildserver's included) should neither reach the network nor come out
// different from one run to the next.
if (providers.gradleProperty("exportLicenses").isPresent) {
    apply(plugin = libs.plugins.aboutlibraries.get().pluginId)
    extensions.configure<com.mikepenz.aboutlibraries.plugin.AboutLibrariesExtension> {
        collect {
            // Licence texts the plugin can't find on its own, keyed by the
            // hash it reports for them: Angus Mail's EPL-2.0 and EDL-1.0
            // (published under names the plugin doesn't map to SPDX) and
            // GPL-2.0 with the Classpath Exception (whose SPDX text URL
            // doesn't exist). Also 0BSD's terms without the SPDX text's
            // sample copyright line, which names its author, not XZ for
            // Java's; extra_licenses.json carries XZ's own. And RE2/J's Go
            // licence (BSD-3-Clause), which its POM names only by a link, and
            // libVLC's LGPL-2.1.
            configPath.set(file("aboutlibraries"))
            // BOMs only pin versions; nothing from them ships.
            includePlatform.set(false)
        }
        export {
            prettyPrint.set(true)
        }
        exports {
            create("playRelease") {
                outputFile.set(file("src/play/res/raw/aboutlibraries.json"))
            }
            create("fdroidRelease") {
                outputFile.set(file("src/fdroid/res/raw/aboutlibraries.json"))
            }
        }
    }

    registerBundledNoticesExport("play")
    registerBundledNoticesExport("fdroid")
    // The watch's list lives in the phone's play resources; see
    // wear/build.gradle.kts for why it is shown there rather than on the
    // watch. Only the play flavor gets one — :wear is play-only.
    registerBundledNoticesExport(
        name = "Wear",
        classpath = { project(":wear").configurations.getByName("releaseRuntimeClasspath") },
        libraryList = file("src/play/res/raw/aboutlibraries_wear.json"),
        output = file("src/play/res/raw/bundled_notices_wear.json"),
        exportTask = ":wear:exportLibraryDefinitionsRelease",
        // The watch shares almost every notice with the phone — both ship
        // Play Services. Reference those by the hash the phone's file
        // already carries instead of writing them a second time; the app
        // reads the two documents into one map.
        sharedWith = file("src/play/res/raw/bundled_notices.json"),
    )
}

/**
 * Notices a dependency ships *inside* its own artifact, which a POM-driven
 * list like AboutLibraries' cannot see. Two kinds:
 *
 *  - `META-INF/NOTICE*` and the like. Apache-2.0 section 4(d) requires
 *    these be redistributed; kotlinx.coroutines' arrives this way, inside
 *    androidx.concurrent.
 *  - Google's `third_party_licenses.txt` plus its `.json` offset index,
 *    which is how Play Services and Firebase carry the licences of the
 *    third-party code compiled into those closed SDKs.
 *
 * Both are extracted into `res/raw/bundled_notices.json` and committed, for
 * the same reason the library list is: the build must not reach the network
 * or vary between runs. Texts are stored once and referenced by hash — the
 * Play Services artifacts repeat the same few licences hundreds of times.
 */
fun registerBundledNoticesExport(flavor: String) {
    val variant = "${flavor}Release"
    registerBundledNoticesExport(
        name = variant.replaceFirstChar(Char::uppercase),
        classpath = { configurations.getByName("${variant}RuntimeClasspath") },
        libraryList = file("src/$flavor/res/raw/aboutlibraries.json"),
        output = file("src/$flavor/res/raw/bundled_notices.json"),
        exportTask = "exportLibraryDefinitions${variant.replaceFirstChar(Char::uppercase)}",
    )
}

fun registerBundledNoticesExport(
    name: String,
    // Resolved in the task action: AGP creates the variant configurations
    // long after this script is evaluated.
    classpath: () -> Configuration,
    libraryList: File,
    output: File,
    exportTask: String,
    sharedWith: File? = null,
) {
    val export = tasks.register("exportBundledNotices$name") {
        dependsOn(exportTask)
        // The watch's document references texts by the hashes the phone's
        // already carries, so the phone's has to exist first. A real
        // dependency rather than `mustRunAfter`: `sharedWith` is declared as
        // an input below, and Gradle rejects reading another task's output
        // without one.
        if (sharedWith != null) dependsOn("exportBundledNoticesPlayRelease")
        inputs.file(libraryList).withPathSensitivity(PathSensitivity.NONE)
        sharedWith?.let { inputs.file(it).withPathSensitivity(PathSensitivity.NONE) }
        // Declared so Gradle knows this file is *produced*, not merely
        // present. res/raw feeds merge*Resources, and with no output
        // declaration a single `-PexportLicenses assemble…` invocation could
        // have the merge read this file while this task rewrote it, silently.
        // Now that is a validation error instead of a race.
        outputs.file(output)
        // The classpath is deliberately not a declared input — resolving it
        // at configuration time would cost every build — so this task can
        // never be up to date. That is the safe direction: it re-reads the
        // dependency graph on every run and so cannot quietly go stale.
        outputs.upToDateWhen { false }
        doLast {
            val needsNotice = librariesMissingTheirCopyright(libraryList)
            val alreadyWritten = sharedWith?.let { noticeTextHashes(it) }.orEmpty()
            val texts = sortedMapOf<String, String>()
            val libraries = sortedMapOf<String, MutableList<Map<String, String>>>()
            resolveModuleArchives(classpath()).forEach { (module, archive) ->
                ZipFile(archive).use { zip ->
                    bundledNotices(zip).forEach { (name, text) ->
                        // A bundled copy of the licence the page already
                        // prints in full is noise — AndroidX ships one per
                        // artifact. Keep it only where that printed text is
                        // the SPDX template, whose `<year> <copyright
                        // holders>` line the bundled copy fills in. NOTICE
                        // files are always kept; they exist to be passed on.
                        val isLicenseCopy = name.substringBeforeLast('.').equals("LICENSE", ignoreCase = true) ||
                            name.substringBeforeLast('.').equals("LICENCE", ignoreCase = true)
                        if (isLicenseCopy && module !in needsNotice) return@forEach
                        val hash = MessageDigest.getInstance("SHA-256")
                            .digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(12)
                        if (hash !in alreadyWritten) texts[hash] = text
                        libraries.getOrPut(module) { mutableListOf() }
                            .add(mapOf("name" to name, "hash" to hash))
                    }
                }
            }
            output.writeText(
                groovy.json.JsonOutput.prettyPrint(
                    groovy.json.JsonOutput.toJson(mapOf("texts" to texts, "libraries" to libraries)),
                ) + "\n",
            )
            logger.lifecycle("$name: ${libraries.size} libraries carry notices, ${texts.size} distinct texts")
        }
    }
    // The plugin creates its export tasks late, so match rather than name:
    // one `exportLibraryDefinitions…` command refreshes both files.
    val owner = if (exportTask.startsWith(":")) project(exportTask.substringBeforeLast(':')) else project
    owner.tasks.matching { it.name == exportTask.substringAfterLast(':') }
        .configureEach { finalizedBy(export) }
}

/** The hashes a previously written notices document already carries. */
@Suppress("UNCHECKED_CAST")
fun noticeTextHashes(document: File): Set<String> =
    if (!document.isFile) {
        emptySet()
    } else {
        ((groovy.json.JsonSlurper().parse(document) as Map<String, Any>)["texts"] as Map<String, String>).keys
    }

/** Every resolved module's own `.aar`/`.jar`, not the `classes.jar` AGP transforms it into. */
fun resolveModuleArchives(classpath: Configuration): Map<String, File> {
    fun view(type: String) = classpath.incoming.artifactView {
        isLenient = true
        attributes.attribute(Attribute.of("artifactType", String::class.java), type)
    }.artifacts
    val aar = view("aar")
    val jar = view("jar")
    // Leniency is required: the `aar` view has nothing to offer a pure-JAR
    // module, and project(":shared") cannot be materialised here. But it
    // also swallows genuine failures — a corrupted entry in the module
    // cache, a transient repository error, a failed artifact transform —
    // and the only symptom would be a *shorter* notices file written by a
    // green build. A notice dropped that way is one the app is legally
    // obliged to reproduce, so fail loudly rather than write it short.
    val failures = aar.failures + jar.failures
    if (failures.isNotEmpty()) {
        throw GradleException(
            "${classpath.name}: ${failures.size} artifact(s) could not be resolved, so the " +
                "notices would be written incomplete:\n" +
                failures.joinToString("\n") { "  ${it.message}" },
        )
    }
    val archives = linkedMapOf<String, File>()
    (aar.artifacts + jar.artifacts).forEach { artifact ->
        val id = artifact.id.componentIdentifier
        if (id is ModuleComponentIdentifier && artifact.file.name != "classes.jar") {
            archives.putIfAbsent("${id.group}:${id.module}", artifact.file)
        }
    }
    return archives
}

/**
 * Libraries whose licence text reaches the page as the SPDX template, with
 * the copyright line left as `<year> <copyright holders>` — MIT and the BSD
 * family. Both licences require that the real notice be reproduced, and the
 * only place it exists is inside the artifact.
 */
@Suppress("UNCHECKED_CAST")
fun librariesMissingTheirCopyright(libraryList: File): Set<String> {
    val placeholder = Regex("""<(year|copyright holders?|owner)>|\[(year|fullname)]""", RegexOption.IGNORE_CASE)
    val parsed = groovy.json.JsonSlurper().parse(libraryList) as Map<String, Any>
    val templated = (parsed["licenses"] as Map<String, Map<String, Any>>)
        .filterValues { placeholder.containsMatchIn((it["content"] as String?).orEmpty()) }
        .keys
    return (parsed["libraries"] as List<Map<String, Any>>)
        .filter { library -> (library["licenses"] as? List<String>).orEmpty().any { it in templated } }
        .map { it["uniqueId"] as String }
        .toSet()
}

// The extensions are listed rather than `\w+` so that a class named after a
// licence — `License.class`, `Notice.class` — is not read as one. Only the
// nested `classes.jar` inside an AAR is filtered out by name; a plain JAR is
// walked whole, bytecode and all.
private val legalFileName =
    Regex(
        """^(LICEN[CS]E|NOTICE|COPYING|THIRD[-_]?PARTY[-_]?NOTICES)(\.(txt|md|html?|rst))?$""",
        RegexOption.IGNORE_CASE,
    )

/** `name to text` for every notice bundled in one artifact. */
@Suppress("UNCHECKED_CAST")
fun bundledNotices(zip: ZipFile): List<Pair<String, String>> {
    val index = zip.getEntry("third_party_licenses.json")
    val blob = zip.getEntry("third_party_licenses.txt")
    if (index != null && blob != null) {
        val bytes = zip.getInputStream(blob).use { it.readBytes() }
        val entries = zip.getInputStream(index).use {
            groovy.json.JsonSlurper().parse(it) as Map<String, Map<String, Int>>
        }
        return entries.entries.sortedBy { it.key }.mapNotNull { (name, at) ->
            val start = at["start"] ?: return@mapNotNull null
            val length = at["length"] ?: return@mapNotNull null
            val text = String(bytes, start, length, Charsets.UTF_8).trim()
            if (text.isEmpty()) null else name to text
        }
    }
    val own = zip.entries().toList().filter { !it.isDirectory && legalFileName.matches(it.name.substringAfterLast('/')) }
        .map { entry -> entry.name to zip.getInputStream(entry).use { it.readBytes() } }
    // What an AAR's library keeps with its classes is a JAR further in: rar-reader's NOTICE, for one.
    val withClasses = zip.getEntry("classes.jar")?.let { jar ->
        ZipInputStream(zip.getInputStream(jar)).use { classes ->
            generateSequence { classes.nextEntry }
                .filter { !it.isDirectory && legalFileName.matches(it.name.substringAfterLast('/')) }
                .map { it.name to classes.readBytes() }.toList()
        }
    }.orEmpty()
    return (own.sortedBy { it.first } + withClasses.sortedBy { it.first }).mapNotNull { (name, bytes) ->
        val text = bytes.toString(Charsets.UTF_8).trim()
        if (text.isEmpty()) null else name.substringAfterLast('/') to text
    }
}

dependencies {
    implementation(project(":shared"))
    "playImplementation"(libs.play.services.wearable)
    "playImplementation"(libs.play.app.update.ktx)
    // In-app review (issue #332): Play only, as fdroid has no Play Store to rate on.
    "playImplementation"(libs.play.review)
    // Fetches libVLC's libraries when a file first needs them (DecoderModule), where they came with the :decoder module.
    "playImplementation"(libs.play.feature.delivery)
    // School Mail's Scan document: Google's scanner, whose page, camera and models are in Play services.
    // Scanning stays on the phone, but ML Kit reports its use to Google, as no other camera here does.
    "playImplementation"(libs.play.services.mlkit.document.scanner)
    // WearScheduleBridge / WearDebugClockBridge use kotlinx.coroutines.tasks.await();
    // declare it directly instead of leaning on firebase-messaging's transitive edge.
    "playImplementation"(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.core.ktx)
    // The Live Update, posted the way each phone's skin needs it, and the skin table behind the
    // permission rows: tigerduck-app/live-updates-compat, which IslandCheck measures with. From
    // Maven Central, signed, under the app.tigerduck namespace only tigerduck-app can publish to.
    implementation(libs.live.updates.compat)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    // Already shipped through emoji2; named here because AppReturns watches the whole app come and go.
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    // What Gemini and other assistants on the phone may ask the app (AssistantFunctions).
    implementation(libs.androidx.appfunctions)
    ksp(libs.androidx.appfunctions.compiler)

    // Hilt DI
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // Hilt 2.60.1 bundles kotlin-metadata-jvm 2.4, which refuses Kotlin 2.5 class metadata
    // ("maximum supported version is 2.4.0"); the processor takes the one matching Kotlin instead.
    ksp(libs.kotlin.metadata.jvm)
    implementation(libs.hilt.navigation.compose)

    // Network
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.retrofit)
    implementation(libs.gson)
    implementation(libs.jsoup)

    // Find in page's regular expressions: linear time, so no pattern can hang a search.
    implementation(libs.re2j)

    // School Mail — IMAP/SMTP. Used under its GPL-2.0 with Classpath
    // Exception option, which is what makes it compatible with AGPL-3.0.
    implementation(libs.angus.mail)

    // Security
    implementation(libs.security.crypto)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // QR Code
    implementation(libs.zxing.core)
    // The camera that scans a class table's share code, decoding with ZXing above on both
    // flavors: nothing about a scan leaves the device, unlike Google's code scanner, whose ML Kit
    // reports its use to Google.
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.compose)

    // Firebase Cloud Messaging — confined to the `play` flavor so the
    // F-Droid APK contains zero Google Play Services code. FcmService.kt
    // and FcmBootstrap.kt live under src/play/ and are not compiled when
    // building fdroid* variants.
    "playImplementation"(platform(libs.firebase.bom))
    "playImplementation"(libs.firebase.messaging)
    "playImplementation"(libs.firebase.analytics)

    // The TigerDuck browser clears everything a WebView keeps (WebStorageCompat.deleteBrowsingData).
    implementation(libs.androidx.webkit)
    // The file viewer's video and sound.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    // Its decoders of its own, for a video or a sound the phone has none for (SoftwarePlayback).
    implementation(libs.libvlc)
    // The file viewer's archives: ZIP, tar and 7z, and XZ for 7z's LZMA and .xz.
    implementation(libs.commons.compress)
    implementation(libs.xz)
    // And RAR: tigerduck-app/rar-reader, libarchive's two RAR readers and nothing else of it. Native code,
    // which only the isolated process it runs in loads (RarService).
    implementation(libs.rar.reader)
    implementation(libs.androidx.appcompat)

    // Background work scheduling
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // Glance (home screen widgets)
    implementation(libs.glance.appwidget)

    // Markdown rendering for announcement bodies
    implementation(libs.markdown.renderer.m3)

    // DataStore Preferences (server-push popup dedupe set)
    implementation(libs.androidx.datastore.preferences)

    // Reads the generated licence list for Open-source licences
    implementation(libs.aboutlibraries.core)

    // Testing
    testImplementation(libs.junit)
    // Android's bundled org.json classes are stubbed out (return null / no-op)
    // under the default JVM unit-test runner — see SettingsDocumentApiClientTest's
    // KDoc. The real reference implementation shares the org.json.* package name
    // and shadows the stub on the unit-test classpath.
    testImplementation(libs.json)
    testImplementation(testFixtures(project(":shared")))
    // Virtual time for NotificationSettingsSync's push queue, whose debounce
    // and retry backoffs are real delays (250 ms, 5 s, 30 s).
    testImplementation(libs.kotlinx.coroutines.test)
    // In-memory IMAP/SMTP server for the mail tests. Its own bundled
    // org.eclipse.angus:jakarta.mail would duplicate angus-mail's classes.
    testImplementation(libs.greenmail) {
        exclude(group = "org.eclipse.angus", module = "jakarta.mail")
    }
    // A real WorkManager on the JVM, for what BackgroundSyncWorker queues.
    // work-testing supplies the in-process WorkManager; Robolectric the
    // Context and SQLite it runs on.
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.robolectric)
    // Hand-made certificates and Ed25519 keys for the TLS pin tests.
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.bouncycastle.bcprov)
    // DebugPinDocument signs its stand-in for TigerSync's document; :shared ships it to every build already.
    debugImplementation(libs.bouncycastle.bcprov)
    // Compose UI tests on Robolectric, for composables whose behaviour hangs
    // on permission state the JVM can fake and a device cannot: revoking a
    // runtime permission kills the instrumented process.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}

// The strings, generated from app-translation's source/*.json on every build.
apply(from = rootProject.file("gradle/app-translation.gradle.kts"))
apply(from = rootProject.file("gradle/robolectric-sdks.gradle.kts"))
val appTranslationStrings = tasks.named("generateAppTranslationStrings")

androidComponents {
    onVariants { variant ->
        // The task's class lives in that script, so its output is reached by name.
        variant.sources.res?.addGeneratedSourceDirectory(appTranslationStrings) { it.property("outputDir") as DirectoryProperty }
    }
}
