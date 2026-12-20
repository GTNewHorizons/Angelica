plugins {
    `java-library`
    `maven-publish`
}

val kosmickrispVersion = (findProperty("kosmickrispVersion") as String?) ?: libs.versions.vulkanSdk.get()

extra["companionName"] = "kosmickrisp"
extra["companionVersion"] = kosmickrispVersion
extra["companionCorePlugin"] = "com.gtnewhorizons.angelica.kosmickrisp.loading.KosmicKrispCorePlugin"
apply(from = "../gradle/companion-jar.gradle.kts")

val vulkanSdkRoot = ((findProperty("vulkanSdkDir") as String?) ?: System.getenv("VULKAN_SDK"))?.takeIf { it.isNotBlank() }?.let { file(it) }

val stagedDir = layout.buildDirectory.dir("generated/resources/kosmickrisp")
val bundleDir = "macos/arm64/kosmickrisp"
val sdkFiles = mapOf(
    "libvulkan.1.dylib" to "lib/libvulkan.1.dylib",
    "libvulkan_kosmickrisp.dylib" to "lib/libvulkan_kosmickrisp.dylib",
    "libkosmickrisp_icd.json" to "share/vulkan/icd.d/libkosmickrisp_icd.json",
)
val icdOldPath = "\"library_path\": \"../../../lib/libvulkan_kosmickrisp.dylib\""
val icdNewPath = "\"library_path\": \"./libvulkan_kosmickrisp.dylib\""

val stageKosmicKrisp = tasks.register<Sync>("stageKosmicKrisp") {
    val oldPath = icdOldPath
    val newPath = icdNewPath
    into(stagedDir.map { it.dir(bundleDir) })
    if (vulkanSdkRoot != null) {
        sdkFiles.forEach { (name, path) ->
            from(vulkanSdkRoot.resolve(path)) {
                rename { name }
                if (path.endsWith(".json")) filter { it.replace(oldPath, newPath) }
            }
        }
    }
    doLast {
        val json = destinationDir.resolve("libkosmickrisp_icd.json")
        if (json.isFile && !json.readText().contains(newPath)) {
            throw GradleException("ICD json does not contain $newPath after rewrite: $json")
        }
    }
}
sourceSets["main"].resources.srcDir(stageKosmicKrisp.map { stagedDir })

tasks.named("distJar") {
    val bundle = stagedDir.map { it.dir(bundleDir).asFile }
    val required = sdkFiles.keys.toList()
    doFirst {
        val dir = bundle.get()
        val missing = required.filter { !dir.resolve(it).isFile }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "angelica-kosmickrisp needs the LunarG Vulkan SDK: missing $missing in $dir. " +
                    "Pass -PvulkanSdkDir=<sdk>/macOS or set VULKAN_SDK (see .github/scripts/install-vulkan-sdk.sh)."
            )
        }
    }
}
