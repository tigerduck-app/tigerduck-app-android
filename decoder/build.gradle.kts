plugins {
    alias(libs.plugins.android.dynamic.feature)
}

// libVLC's native libraries as a feature module of the Play bundle, which the app asks Play for when
// a file first needs them (#544). Nothing else is in it: libVLC's Java classes are the app's own, as
// its code is written against them. Built only with -PdecoderOnDemand (settings.gradle.kts).
android {
    namespace = "org.ntust.app.tigerduck.decoder"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    defaultConfig { minSdk = 29 }
    // As in :app, whose comment says what it takes out.
    providers.gradleProperty("stripWithNdk").orNull?.let { ndkVersion = it }
    enableKotlin = false
    flavorDimensions += "distribution"
    productFlavors { create("play") { dimension = "distribution" } }
}

/** The libraries out of libVLC's AAR. Taken as a dependency they would be :app's, which has it too. */
abstract class DecoderLibraries : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val aar: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val archives: ArchiveOperations

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun extract() {
        files.sync {
            from(archives.zipTree(aar.singleFile))
            include("jni/arm*/*.so")
            // A bundle's modules must all have the same processors, and the app runs on x86 too. This,
            // the smallest, stands in there: without the others none of it loads, and the viewer
            // goes without (SoftwarePlayback.reachable).
            include("jni/x86*/libvlcjni.so")
            includeEmptyDirs = false
            eachFile { path = path.removePrefix("jni/") }
            into(outputDir)
        }
    }
}

val libvlcAar = configurations.create("libvlcAar") {
    isCanBeConsumed = false
    isTransitive = false
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
}
val decoderLibraries = tasks.register<DecoderLibraries>("decoderLibraries") { aar.from(libvlcAar) }

androidComponents {
    onVariants { it.sources.jniLibs?.addGeneratedSourceDirectory(decoderLibraries, DecoderLibraries::outputDir) }
}

dependencies {
    // The app alone: what it is built on is in it, and R8 refuses a class it finds here as well.
    implementation(project(":app")) { isTransitive = false }
    libvlcAar(libs.libvlc)
}
