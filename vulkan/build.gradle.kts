plugins {
    `java-library`
    `maven-publish`
}

version = rootProject.version

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
    withSourcesJar()
}

val rfgObfAttr = Attribute.of("com.gtnewhorizons.retrofuturagradle.obfuscation", String::class.java)
val rfgTransformedAttr = Attribute.of("rfgDeobfuscatorTransformed", Boolean::class.javaObjectType)

configurations {
    listOf("apiElements", "runtimeElements").forEach { name ->
        named(name) {
            attributes {
                attribute(rfgObfAttr, "mcp")
                attribute(rfgTransformedAttr, true)
            }
        }
    }
}

val lwjglNatives: String by extra

repositories {
    mavenLocal()
    maven {
        name = "Mojang"
        url = uri("https://libraries.minecraft.net")
    }
    maven {
        name = "GTNH Maven"
        url = uri("https://nexus.gtnewhorizons.com/repository/public/")
    }
    maven {
        name = "Forge"
        url = uri("https://maven.minecraftforge.net/")
    }
    maven {
        name = "taumc"
        url = uri("https://maven.taumc.org/releases")
    }
    maven {
        name = "Sonatype Snapshots"
        url = uri("https://oss.sonatype.org/content/repositories/snapshots/")
    }
    maven {
        name = "Maven Central Snapshots"
        url = uri("https://central.sonatype.com/repository/maven-snapshots/")
    }
    mavenCentral()
}

dependencies {
    api(project(":glsm"))
    api(project(":spirv-shader"))
    api(project(":gpu-common"))

    compileOnly(libs.lwjgl3ify) { artifact { classifier = "dev" }; isTransitive = false }
    compileOnly(libs.retrofuturabootstrap) { isTransitive = false }
    compileOnly(libs.celeritas.common) { isTransitive = false }

    compileOnly(libs.lwjgl3.opengl)

    implementation(libs.bundles.lwjgl3.sdlgpu)
    libs.bundles.lwjgl3.sdlgpu.get().forEach {
        runtimeOnly(it) { artifact { classifier = lwjglNatives } }
    }

    compileOnly(libs.lwjgl3.vulkan) { isTransitive = false }
    compileOnly(libs.lwjgl3.vma) { isTransitive = false }

    compileOnly(libs.lombok) { isTransitive = false }
    annotationProcessor(libs.lombok)
    compileOnly(libs.log4j.api)
    compileOnly(libs.annotations)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(testFixtures(project(":glsm")))
    testImplementation(testFixtures(project(":spirv-shader")))
    testImplementation(testFixtures(project(":gpu-common")))
    testImplementation(project(":glsm")) {
        capabilities { requireCapability("${project.group}:glsm-stubs") }
    }
    testImplementation(libs.celeritas.common) { isTransitive = false }
    testImplementation(libs.lwjgl3.opengl)
    testImplementation(libs.lwjgl3.vulkan) { isTransitive = false }
    testImplementation(libs.lwjgl3.vma) { isTransitive = false }
    testRuntimeOnly(libs.lwjgl3.vma) { artifact { classifier = lwjglNatives }; isTransitive = false }
    testRuntimeOnly(libs.lwjgl3.opengl) { artifact { classifier = lwjglNatives } }
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.log4j.core)
    testRuntimeOnly(libs.fastutil)
    testRuntimeOnly(libs.joml)
    testRuntimeOnly(libs.commons.lang3)
    testRuntimeOnly(libs.guava)
    testImplementation(libs.asm.tree.test)
}

val glsmLwjgl2Stubs: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}
val glsmRedirectAgent: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    glsmLwjgl2Stubs(project(":glsm", "lwjgl2Stubs"))
    glsmRedirectAgent(project(":glsm", "redirectAgent"))
}

val vkRigTag = "vk-rig"
val vkStartTag = "vk-start"
val vkGlRigTag = "vk-gl-rig"
val vkGlRigFallbackTag = "vk-gl-rig-fallback"
val vkGlRigWindowTag = "vk-gl-rig-window"
val vkGlRigTracyTag = "vk-gl-rig-tracy"
val vkGlRigAccessTag = "vk-gl-rig-access"
val withTracy = "angelica.vulkan.rig.tracy" to "true"

tasks.withType<Test>().configureEach {
    if (System.getProperty("os.name").startsWith("Mac")) {
        jvmArgs("-XstartOnFirstThread")
    }
}

val lwjgl3ifyFakes = objects.sourceDirectorySet("lwjgl3ifyFakes", "lwjgl3ify as gpu-common fakes it").apply {
    srcDir(project(":gpu-common").file("src/test/java"))
    include("me/eigenraven/**", "org/lwjglx/input/Mouse.java", "org/lwjglx/opengl/PixelFormat.java", "org/lwjglx/opengl/ContextAttribs.java")
}
sourceSets["test"].java.source(lwjgl3ifyFakes)

val testRuntime = sourceSets["test"].runtimeClasspath.withoutLwjgl2()
val glRigClasses = "**/glrig/**"

tasks.test {
    classpath = testRuntime
    exclude(glRigClasses)
    useJUnitPlatform {
        excludeTags(vkRigTag, vkStartTag, vkGlRigTag, vkGlRigAccessTag)
    }
    limitRunTime()
}

val forwardedProperties = providers.systemPropertiesPrefixedBy("angelica.vulkan.").get()

val rigTests = mutableListOf<TaskProvider<Test>>()
val checkScheduled = objects.property<Boolean>()
gradle.taskGraph.whenReady { checkScheduled.set(hasTask(tasks.check.get())) }

val glRig: Test.() -> Unit = {
    classpath = glsmLwjgl2Stubs.plus(testRuntime).plus(files(rootProject.file("src/main/resources")))
    javaAgent(glsmRedirectAgent)
    systemProperty("celeritas.lwjglService", "com.gtnewhorizons.angelica.vulkan.gl.VulkanLWJGLService")
}

fun registerRigTest(name: String, summary: String, tag: String, vararg overrides: Pair<String, String>) {
    val previous = rigTests.lastOrNull()
    rigTests += tasks.register<Test>(name) {
        description = summary
        group = "verification"
        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = testRuntime
        useJUnitPlatform {
            includeTags(tag)
        }
        systemProperty("angelica.vulkan.debug", "true")
        systemProperties(forwardedProperties)
        overrides.forEach { (key, value) -> systemProperty(key, value) }
        limitRunTime()
        outputs.cacheIf { false }
        outputs.upToDateWhen { false }
        testLogging {
            events("passed", "skipped", "failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
        mustRunAfter(tasks.test)
        previous?.let { mustRunAfter(it) }
        val results = reports.junitXml.outputLocation
        val underCheck = checkScheduled
        if (tag == vkRigTag || tag == vkStartTag) exclude(glRigClasses) else glRig()
        doLast {
            if (!underCheck.get() && results.get().asFile.listFiles().orEmpty().none { it.extension == "xml" }) {
                throw GradleException("$name: no test ran")
            }
        }
    }
}

val rigVariants = listOf(
    Triple("", "Runs the tests that need a Vulkan device", emptyList<Pair<String, String>>()),
    Triple("WithoutAll", "Reruns the Vulkan device tests with angelica.vulkan.disableExtension=all",
        listOf("angelica.vulkan.disableExtension" to "all")),
)

rigVariants.forEach { (suffix, summary, overrides) ->
    registerRigTest("vulkanRigTest$suffix", "$summary.", vkRigTag, *overrides.toTypedArray())
}

registerRigTest("vulkanStartTest", "Runs the start and the end of the Vulkan backend in a window.", vkStartTag)

rigVariants.forEach { (suffix, summary, overrides) ->
    registerRigTest("vulkanGlRigTest$suffix", "$summary, with GLSM on the backend.", vkGlRigTag, *overrides.toTypedArray())
}

val fallbackFeatures = listOf(
    "depthClipControl", "triangleFans", "indexTypeUint8", "primitiveTopologyListRestart",
    "multiDraw", "multiDrawIndirect", "wideLines", "bresenhamLines", "smoothLines", "maintenance5", "largePoints", "logicOp",
)
registerRigTest("vulkanGlRigTestFallbacks", "Reruns the draw tests of the GLSM rig with the optional features they use switched off.",
    "$vkGlRigTag & $vkGlRigFallbackTag | $vkGlRigTracyTag", "angelica.vulkan.disableExtension" to fallbackFeatures.joinToString(","), withTracy, "angelica.tracy.gpuZones" to "true")

registerRigTest("vulkanGlRigTestWindow", "Runs the tests that present through GLSM, in a window.", vkGlRigWindowTag, "angelica.vulkan.rig.window" to "true", withTracy)

registerRigTest("vulkanGlRigTestAccess", "Runs the tests that need a device made with a request, in their own JVM.", vkGlRigAccessTag)

val unpackLwjgl3Natives = registerLwjgl3NativesUnpack()
(rigTests + tasks.test).forEach { it.configure { loadLwjgl3NativesFrom(unpackLwjgl3Natives) } }

if (!providers.environmentVariable("CI").isPresent) {
    tasks.check { dependsOn(rigTests) }
}

tasks.named<JavaCompile>("compileJava") {
    val classesDir = destinationDirectory
    doLast { injectLwjgl3Aware(classesDir.get().asFile) }
}

tasks.named<Jar>("jar") {
    manifest {
        attributes(
            "Lwjgl3ify-Aware" to "true"
        )
    }
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            groupId = "com.gtnewhorizons.angelica"
            artifactId = "vulkan"
            version = rootProject.version.toString()
            from(components["java"])
        }
    }
    repositories {
        if (System.getenv("MAVEN_USER") != null) {
            maven {
                name = "GTNHMaven"
                url = uri(rootProject.findProperty("mavenPublishUrl")?.toString() ?: "https://nexus.gtnewhorizons.com/repository/releases/")
                credentials {
                    username = System.getenv("MAVEN_USER")
                    password = System.getenv("MAVEN_PASSWORD")
                }
            }
        }
    }
}
