import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject

private const val ZIG_VERSION = "0.17.1"

// From https://ziglang.org/download/index.json. Update them together with ZIG_VERSION.
private val ZIG_SHA256 = mapOf(
    "zig-x86_64-linux" to "3581863e3cbcfd0fce0efc682ce7e9e93da96668a977791d356a26d2a7e9b17a",
    "zig-x86_64-windows" to "b03f477a1943673e02aca0f570e8030dffd536ce1f45cbc4d3326ec31159562e",
)

private val SHIMS = mapOf(
    "natives/vkrt/linux-x64/libangelica_vkrt.so" to
        listOf("-target", "x86_64-linux-gnu.2.17", "-fPIC", "-fvisibility=hidden", "-Wl,--build-id=none", "-lpthread"),
    "natives/vkrt/windows-x64/angelica_vkrt.dll" to
        listOf("-target", "x86_64-windows-gnu"),
)

@CacheableTask
abstract class BuildVkrtShims : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val source: RegularFileProperty

    @get:Input
    abstract val shims: MapProperty<String, List<String>>

    // Stands in for the archive, which differs per host while the shims don't
    @get:Input
    val zigVersion = ZIG_VERSION

    @get:Internal
    abstract val zigArchive: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val execs: ExecOperations

    @get:Inject
    abstract val files: FileSystemOperations

    @get:Inject
    abstract val archives: ArchiveOperations

    @TaskAction
    fun build() {
        files.delete { delete(temporaryDir, outputDir) }
        val zig = unpackZig()
        val work = temporaryDir.resolve("out")
        shims.get().forEach { (path, args) ->
            val built = work.resolve(path)
            built.parentFile.mkdirs()
            execs.exec {
                commandLine(listOf(zig.path, "cc", "-shared", "-O2", "-Wall", "-Wextra", "-s", "-o", built.path, source.get().asFile.path) + args)
                environment("ZIG_GLOBAL_CACHE_DIR", temporaryDir.resolve("cache").path)
                environment("ZIG_LOCAL_CACHE_DIR", temporaryDir.resolve("cache").path)
            }
            built.copyTo(outputDir.get().file(path).asFile)
        }
        files.delete { delete(temporaryDir) }
    }

    private fun unpackZig(): File {
        if (zigArchive.isEmpty) {
            throw GradleException("Building the Vulkan shim for all platforms needs a Linux or Windows x86_64 machine")
        }
        val archive = zigArchive.singleFile
        val module = ZIG_SHA256.keys.first { archive.name.startsWith(it) }
        val actual = sha256(archive)
        if (actual != ZIG_SHA256[module]) {
            throw GradleException("$archive has sha256 $actual, expected ${ZIG_SHA256[module]}")
        }
        val dir = temporaryDir.resolve("zig")
        dir.mkdirs()
        val home = dir.resolve("$module-$ZIG_VERSION")
        if (archive.extension == "zip") {
            files.copy { from(archives.zipTree(archive)); into(dir) }
            return home.resolve("zig.exe")
        }
        execs.exec { commandLine("tar", "-xf", archive.path, "-C", dir.path) } // Gradle can't read xz
        return home.resolve("zig")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

fun Project.registerVkrtShims(shimSource: File): TaskProvider<BuildVkrtShims> {
    val os = System.getProperty("os.name")
    val x64 = System.getProperty("os.arch") in listOf("amd64", "x86_64")
    val zig = configurations.create("zig") {
        isCanBeConsumed = false
        isCanBeResolved = true
    }
    if (x64 && os == "Linux") dependencies.add(zig.name, "org.ziglang:zig-x86_64-linux:$ZIG_VERSION@tar.xz")
    if (x64 && os.startsWith("Windows")) dependencies.add(zig.name, "org.ziglang:zig-x86_64-windows:$ZIG_VERSION@zip")
    repositories.exclusiveContent {
        forRepository {
            repositories.ivy {
                name = "Zig"
                setUrl("https://ziglang.org/download/")
                patternLayout { artifact("[revision]/[module]-[revision].[ext]") }
                metadataSources { artifact() }
            }
        }
        filter { includeGroup("org.ziglang") }
    }
    return tasks.register<BuildVkrtShims>("buildVkrtShims") {
        description = "Builds the native Vulkan shim used by ray tracing for Linux and Windows x86_64."
        source.set(shimSource)
        shims.set(SHIMS)
        zigArchive.from(zig)
        outputDir.set(layout.buildDirectory.dir("generated/vkrt-all"))
    }
}
