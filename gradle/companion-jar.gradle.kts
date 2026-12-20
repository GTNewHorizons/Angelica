import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication

val companionName = extra["companionName"] as String
val companionVersion = extra["companionVersion"] as String
val companionCorePlugin = extra["companionCorePlugin"] as String

version = rootProject.version

configure<JavaPluginExtension> {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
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

repositories {
    maven {
        name = "Forge"
        url = uri("https://maven.minecraftforge.net/")
    }
    maven {
        name = "Forge artifact-only"
        url = uri("https://maven.minecraftforge.net/")
        metadataSources { artifact() }
        content { includeModule("net.minecraftforge", "forge") }
    }
    mavenCentral()
}

dependencies {
    add("compileOnly", "net.minecraftforge:forge:1.7.10-10.13.4.1614-1.7.10:universal") { isTransitive = false }
}

val mainOutput = the<JavaPluginExtension>().sourceSets["main"].output

val distJar = tasks.register<Jar>("distJar") {
    archiveBaseName.set("angelica-$companionName")
    archiveVersion.set(companionVersion)
    from(mainOutput)
    manifest {
        attributes("FMLCorePlugin" to companionCorePlugin)
    }
}

configure<PublishingExtension> {
    publications {
        create<MavenPublication>("mavenJava") {
            groupId = "com.gtnewhorizons.angelica"
            artifactId = "angelica-$companionName"
            version = companionVersion
            artifact(distJar)
        }
    }
    repositories {
        if (hasProperty("publishCompanion")) {
            if (System.getenv("MAVEN_USER") == null) {
                throw GradleException("publishCompanion needs MAVEN_USER and MAVEN_PASSWORD")
            }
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
