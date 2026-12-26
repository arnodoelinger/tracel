package support.chisel

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*

/**
 * Copies [sources] with every `//? if` settled for [minecraft].
 */
@CacheableTask
abstract class ChiselSources : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: DirectoryProperty

    @get:Input
    abstract val minecraft: Property<String>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun chisel() {
        val from = sources.get().asFile
        val to = output.get().asFile
        to.deleteRecursively()
        for (file in from.walk().filter { it.extension == "kt" || it.extension == "java" }) {
            val target = to.resolve(file.relativeTo(from))
            target.parentFile.mkdirs()
            target.writeText(chiselSource(file.readLines(), minecraft.get()))
        }
    }
}
