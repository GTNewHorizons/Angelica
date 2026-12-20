plugins {
    `java-library`
    `maven-publish`
}

val moltenvkVersion = (findProperty("moltenvkVersion") as String?) ?: libs.versions.lwjgl3Release.get()

extra["companionName"] = "moltenvk"
extra["companionVersion"] = moltenvkVersion
extra["companionCorePlugin"] = "com.gtnewhorizons.angelica.moltenvk.loading.MoltenVKCorePlugin"
apply(from = "../gradle/companion-jar.gradle.kts")

val moltenvkNatives by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    listOf("natives-macos", "natives-macos-arm64").forEach { nativesClassifier ->
        moltenvkNatives(libs.lwjgl3.vulkan) {
            artifact { classifier = nativesClassifier }
            isTransitive = false
        }
    }
}

val extractMoltenVK = tasks.register<Sync>("extractMoltenVK") {
    val outDir = layout.buildDirectory.dir("generated/resources/moltenvk")
    from(provider { moltenvkNatives.files.map { zipTree(it) } }) {
        include("macos/**/libMoltenVK.dylib")
    }
    includeEmptyDirs = false
    into(outDir)
    doLast {
        listOf("macos/x64", "macos/arm64").forEach { dir ->
            val rel = "$dir/org/lwjgl/vulkan/libMoltenVK.dylib"
            if (!outDir.get().file(rel).asFile.isFile) {
                throw GradleException("MoltenVK dylib missing after extraction: $rel")
            }
        }
    }
}
sourceSets["main"].resources.srcDir(extractMoltenVK)
