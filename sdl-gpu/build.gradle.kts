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

    // GL enum constants (compileOnly -- no runtime GL dependency)
    compileOnly(libs.lwjgl3.opengl)
    compileOnly(libs.lwjgl3.vulkan)

    // LWJGL3 core + SDL3 GPU + SPIRV-Cross + shaderc
    implementation(libs.bundles.lwjgl3.sdlgpu)
    libs.bundles.lwjgl3.sdlgpu.get().forEach {
        runtimeOnly(it) { artifact { classifier = lwjglNatives } }
    }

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
    testImplementation(libs.lwjgl3.vulkan)
    // GL.<clinit> loads liblwjgl_opengl.so. Test scope only: a root-level runtimeOnly collides with lwjgl3Bindings.
    testRuntimeOnly(libs.lwjgl3.opengl) { artifact { classifier = lwjglNatives } }
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.log4j.core)
    testRuntimeOnly(libs.fastutil)
    testRuntimeOnly(libs.joml)
    testRuntimeOnly(libs.commons.lang3)
    testRuntimeOnly(libs.guava)
    testImplementation(libs.asm.tree.test)
}

val glsmSdlTag = "glsm-sdl"
val sdlGpuDeviceTag = "sdl-gpu-device"
val sdlGpuWindowTag = "sdl-gpu-window"
val vkrtDeviceTag = "vkrt-device"

val glsmSdlStubs = sourceSets.create("glsmSdlStubs") {
    java.srcDir("src/glsmSdlStubs/java")
}

val glsmSdlAgent = sourceSets.create("glsmSdlAgent") {
    java.srcDir("src/glsmSdlAgent/java")
}

val mainThreadFakes = objects.sourceDirectorySet("mainThreadFakes", "the main thread as vulkan fakes it").apply {
    srcDir("../vulkan/src/test/java")
    include("com/gtnewhorizons/retrofuturabootstrap/**", "me/eigenraven/lwjgl3ify/client/**")
}
sourceSets["test"].java.source(mainThreadFakes)

val glsmLwjgl2Stubs: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    glsmLwjgl2Stubs(project(":glsm", "lwjgl2Stubs"))
    "glsmSdlAgentCompileOnly"(project(":glsm"))
    "glsmSdlAgentCompileOnly"(testFixtures(project(":glsm")))
    "glsmSdlAgentCompileOnly"(libs.asm.tree.test)
    testImplementation(glsmSdlAgent.output)
}

tasks.withType<Test>().configureEach {
    if (System.getProperty("os.name").startsWith("Mac")) {
        jvmArgs("-XstartOnFirstThread")
    }
}

tasks.test {
    useJUnitPlatform {
        excludeTags(glsmSdlTag, sdlGpuDeviceTag, sdlGpuWindowTag, vkrtDeviceTag)
    }
}

val sdlGpuDeviceTest by tasks.registering(Test::class) {
    description = "Runs the tests that need a real SDL GPU device."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags(sdlGpuDeviceTag)
    }
    mustRunAfter(tasks.test)
}

val vkrtDeviceTest by tasks.registering(Test::class) {
    description = "Runs the ray tracing self-test on the real GPU. Without ray query support it is skipped, or fails in CI."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags(vkrtDeviceTag)
    }
    systemProperty("angelica.vkrt", "true")
    systemProperty("angelica.vkrt.test.required", providers.environmentVariable("CI").isPresent)
    systemProperty("angelica.vkrt.dir", layout.buildDirectory.dir("vkrt-test").get().asFile.path)
    mustRunAfter(tasks.test)
}

val glsmSdlRedirectAgentJar by tasks.registering(Jar::class) {
    archiveClassifier = "glsm-sdl-redirect-agent"
    from(glsmSdlAgent.output)
    manifest {
        attributes("Premain-Class" to "com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlRedirectAgent")
    }
}

fun registerGlsmTest(name: String, summary: String, tag: String) = tasks.register<Test>(name) {
    description = summary
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = glsmSdlStubs.output.classesDirs.plus(glsmLwjgl2Stubs).plus(
        sourceSets["test"].runtimeClasspath.withoutLwjgl2()
    ).plus(files(rootProject.file("src/main/resources")))
    useJUnitPlatform {
        includeTags(tag)
    }
    dependsOn(tasks.named("glsmSdlStubsClasses"))
    javaAgent(files(glsmSdlRedirectAgentJar))
    jvmArgs(
        "-Dangelica.sdlgpu.enable=true",
        "-Dangelica.sdlgpu.disablePresenterThread=true",
        "-Dceleritas.lwjglService=com.gtnewhorizons.angelica.sdlgpu.SDLGPULWJGLService",
    )
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    mustRunAfter(tasks.test)
}

val glsmSdlTest = registerGlsmTest("glsmSdlTest", "Runs the headless GLSM-on-SDL FFP rig in its own JVM, with the SDL GPU gate engaged.", glsmSdlTag)
val sdlGpuWindowTest = registerGlsmTest("sdlGpuWindowTest", "Runs the tests that show textures in two extra windows.", sdlGpuWindowTag)

val deviceTests = listOf(glsmSdlTest, sdlGpuDeviceTest, sdlGpuWindowTest, vkrtDeviceTest)

deviceTests.forEach {
    it.configure {
        outputs.cacheIf { false }
        limitRunTime()
    }
}

val unpackLwjgl3Natives = registerLwjgl3NativesUnpack()
(deviceTests + tasks.test).forEach { it.configure { loadLwjgl3NativesFrom(unpackLwjgl3Natives) } }

if (!providers.environmentVariable("CI").isPresent) {
    tasks.check { dependsOn(deviceTests) }
}

val vkrtAllPlatforms = providers.gradleProperty("vkrtAllPlatforms").map { it.toBoolean() }
    .orElse(providers.environmentVariable("CI").map { true }).getOrElse(false)
val vkrtWindows = System.getProperty("os.name").startsWith("Windows")
val vkrtShimOut = layout.buildDirectory.dir("generated/vkrt")
val vkrtShimCompiler = providers.environmentVariable("CC").orElse(if (vkrtWindows) "gcc" else "cc")
val buildVkrtShim by tasks.registering(Exec::class) {
    description = "Builds the native Vulkan shim used by ray tracing (Linux and Windows x86_64)."
    val source = file("src/main/native/vkrt/vkrt_shim.c")
    val target = vkrtShimOut.get().file(if (vkrtWindows) "natives/vkrt/windows-x64/angelica_vkrt.dll" else "natives/vkrt/linux-x64/libangelica_vkrt.so").asFile
    val cc = vkrtShimCompiler.get()
    inputs.file(source)
    inputs.property("cc", cc)
    outputs.dir(vkrtShimOut)
    outputs.upToDateWhen { target.isFile }
    onlyIf("Linux and Windows x86_64 only") {
        System.getProperty("os.name").let { it == "Linux" || it.startsWith("Windows") } && System.getProperty("os.arch") in listOf("amd64", "x86_64")
    }
    isIgnoreExitValue = true
    doFirst {
        target.delete()
        target.parentFile.mkdirs()
    }
    // through a shell, so a missing compiler doesn't fail the build
    if (vkrtWindows) {
        commandLine("cmd", "/c", cc, "-shared", "-O2", "-Wall", "-Wextra", "-static-libgcc",
            "-Wl,--no-insert-timestamp", "-s", "-o", target.path, source.path)
    } else {
        commandLine("sh", "-c", "exec \"$@\"", "sh", cc, "-shared", "-fPIC", "-O2", "-Wall", "-Wextra", "-fvisibility=hidden",
            "-Wl,--build-id=none", "-s", "-o", target.path, source.path, "-lpthread")
    }
    doLast {
        if (executionResult.get().exitValue != 0) {
            logger.warn("Could not build the Vulkan shim with '$cc': ray tracing will be unavailable in this jar.")
        }
    }
}
val buildVkrtShims = registerVkrtShims(file("src/main/native/vkrt/vkrt_shim.c"))
sourceSets.main { resources.srcDir(if (vkrtAllPlatforms) buildVkrtShims else files(vkrtShimOut).builtBy(buildVkrtShim)) }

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
            artifactId = "sdl-gpu"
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
