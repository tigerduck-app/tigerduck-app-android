// The Android framework jars Robolectric runs tests on, resolved by Gradle. Applied by :app and
// :wear.
//
// Left to itself, Robolectric downloads each into ~/.m2 when the first test asks for it. CI's Gradle
// cache does not keep that directory, and Gradle's retries do not cover the download, so a Maven
// Central 429 there failed a job (#958). Told where the jars are, Robolectric downloads nothing.
//
// One for each level a test runs on. The versions are those Robolectric's DefaultSdkProvider names,
// so both a new level and a new Robolectric may need a change here: a test that asks for a jar not
// listed fails with "no artifacts found for" and the name to add.
val androidJars = listOf(
    "11-robolectric-6757853-i7", // 30
    "12-robolectric-7732740-i7", // 31
    "13-robolectric-9030017-i7", // 33
    "16-robolectric-13921718-2-i7", // 36
).map { "org.robolectric:android-all-instrumented:$it" }

val robolectricSdks = tasks.register<WriteProperties>("robolectricSdks") {
    description = "Writes where the Android jars Robolectric runs tests on are."
    destinationFile = layout.buildDirectory.file("robolectric-sdks/robolectric-deps.properties")
    androidJars.forEach { name ->
        // A configuration each: in one, only the newest of the versions would be left.
        val jar = configurations.detachedConfiguration(dependencies.create(name)).apply { isTransitive = false }
        property(name, jar.elements.map { it.single().asFile.path })
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(robolectricSdks)
    systemProperty("robolectric-deps.properties", robolectricSdks.get().destinationFile.get().asFile.path)
}
