plugins {
    `java-library`
    `maven-publish`
}

val bindingsVersion = libs.versions.lwjgl3Release.get()
val companionJarVersion = (findProperty("lwjgl-vulkanVersion") as String?) ?: bindingsVersion

extra["companionName"] = "lwjgl-vulkan"
extra["companionVersion"] = companionJarVersion
extra["companionCorePlugin"] = "com.gtnewhorizons.angelica.lwjglvulkan.loading.LwjglVulkanCorePlugin"
apply(from = "../gradle/companion-jar.gradle.kts")

repositories {
    maven {
        name = "GTNH Maven"
        url = uri("https://nexus.gtnewhorizons.com/repository/public/")
        content { includeGroup("com.gtnewhorizons.retrofuturabootstrap") }
    }
}

val bindings by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

val vmaNatives by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

val vmaClassifiers = listOf("natives-linux", "natives-linux-arm64", "natives-windows", "natives-windows-arm64", "natives-macos", "natives-macos-arm64")

val propertiesName = "angelica-lwjgl-vulkan.properties"

dependencies {
    compileOnly(libs.retrofuturabootstrap) { isTransitive = false }

    bindings(libs.lwjgl3.vulkan) { isTransitive = false }
    bindings(libs.lwjgl3.vma) { isTransitive = false }

    vmaClassifiers.forEach { nativesClassifier ->
        vmaNatives(libs.lwjgl3.vma) {
            artifact { classifier = nativesClassifier }
            isTransitive = false
        }
    }
}

val extractBindings = tasks.register<Sync>("extractBindings") {
    from(provider { bindings.files.map { zipTree(it) } }) {
        include("org/lwjgl/vulkan/**", "org/lwjgl/util/vma/**")
    }
    from(provider { vmaNatives.files.map { zipTree(it) } }) {
        include("*/*/org/lwjgl/vma/*")
    }
    includeEmptyDirs = false
    into(layout.buildDirectory.dir("generated/resources/bindings"))
}
sourceSets["main"].resources.srcDir(extractBindings)

tasks.named<ProcessResources>("processResources") {
    val tokens = mapOf("version" to companionJarVersion, "bindingsVersion" to bindingsVersion)
    inputs.properties(tokens)
    filesMatching("META-INF/**/$propertiesName") {
        expand(tokens)
    }
}

val verifyDistJar = tasks.register("verifyDistJar") {
    val jar = tasks.named<Jar>("distJar").flatMap { it.archiveFile }
    inputs.file(jar)
    val contents = zipTree(jar)
    val libraries = vmaClassifiers.size
    val required = listOf(
        "org/lwjgl/vulkan/VK10.class",
        "org/lwjgl/util/vma/Vma.class",
        "org/lwjgl/util/vma/LibVma.class",
        "META-INF/rfb-plugin/$propertiesName",
        "META-INF/$propertiesName",
        "com/gtnewhorizons/angelica/lwjglvulkan/loading/LwjglVulkanRfbPlugin.class",
        (project.extra["companionCorePlugin"] as String).replace('.', '/') + ".class",
    )
    doLast {
        val entries = hashSetOf<String>()
        contents.visit { if (!isDirectory) entries.add(path) }
        val missing = required.filterNot { it in entries }
        if (missing.isNotEmpty()) throw GradleException("${jar.get().asFile.name} lacks $missing")
        val found = entries.filter { it.endsWith(".so") || it.endsWith(".dll") || it.endsWith(".dylib") }
        if (found.size != libraries) throw GradleException("${jar.get().asFile.name} has $found, not $libraries VMA libraries")
    }
}
tasks.named("distJar") { finalizedBy(verifyDistJar) }
