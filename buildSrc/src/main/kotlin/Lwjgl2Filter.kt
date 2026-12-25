import org.gradle.api.file.FileCollection

fun FileCollection.withoutLwjgl2(): FileCollection = filter { file ->
    !file.name.startsWith("lwjgl-2.") && !file.name.startsWith("lwjgl_util-") && !file.name.startsWith("lwjgl-platform-")
}
