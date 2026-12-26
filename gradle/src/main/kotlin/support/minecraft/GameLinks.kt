package support.minecraft

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.*
import java.io.File
import java.lang.classfile.ClassFile
import java.lang.classfile.constantpool.FieldRefEntry
import java.lang.classfile.constantpool.MemberRefEntry
import java.lang.invoke.MethodType
import java.net.URLClassLoader
import java.util.zip.ZipFile

/**
 * Fails if [game], compiled once for the newest Minecraft, calls something this one
 * does not have.
 */
@CacheableTask
abstract class GameLinks : DefaultTask() {
    @get:InputFiles
    @get:Classpath
    abstract val game: ConfigurableFileCollection

    @get:InputFiles
    @get:Classpath
    abstract val minecraft: ConfigurableFileCollection

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val calls = game.files.flatMap(::callsOf).toSet()
        val urls = minecraft.files.map { it.toURI().toURL() }.toTypedArray()
        val missing = URLClassLoader(urls, ClassLoader.getPlatformClassLoader()).use { loader ->
            calls.filter { !it.existsIn(loader) }
        }
        if (calls.isEmpty()) throw GradleException("No calls into Minecraft found in ${game.files}.")
        if (missing.isNotEmpty()) throw GradleException(missing.joinToString("\n", "This Minecraft has no:\n") { "  $it, called in ${it.from}." })
        report.get().asFile.writeText("${calls.size} calls\n")
    }

    private fun callsOf(jar: File): List<Call> = ZipFile(jar).use { zip ->
        zip.entries().asSequence().filter { it.name.endsWith(".class") }.flatMap { entry ->
            ClassFile.of().parse(zip.getInputStream(entry).readAllBytes()).constantPool()
                .filterIsInstance<MemberRefEntry>()
                .filter { it.owner().asInternalName().startsWith("net/minecraft/") }
                .map {
                    Call(
                        owner = it.owner().asInternalName().replace('/', '.'),
                        member = it.name().stringValue(),
                        type = it.type().stringValue(),
                        isField = it is FieldRefEntry,
                        from = entry.name.removeSuffix(".class"),
                    )
                }
        }.toList()
    }

    private data class Call(val owner: String, val member: String, val type: String, val isField: Boolean, val from: String) {
        fun existsIn(loader: ClassLoader): Boolean = try {
            Class.forName(owner, false, loader).family().any { it.declares() }
        } catch (_: ClassNotFoundException) {
            false
        }

        private fun Class<*>.declares(): Boolean = when {
            isField -> declaredFields.any { it.name == member && it.type.descriptorString() == type }
            member == "<init>" -> declaredConstructors.any { descriptor(Void.TYPE, it.parameterTypes) == type }
            else -> declaredMethods.any { it.name == member && descriptor(it.returnType, it.parameterTypes) == type }
        }

        private fun descriptor(result: Class<*>, parameters: Array<Class<*>>) =
            MethodType.methodType(result, parameters).descriptorString()

        private fun Class<*>.family(): Sequence<Class<*>> =
            sequenceOf(this) + (if (member == "<init>") emptySequence() else (listOfNotNull(superclass) + interfaces).asSequence().flatMap { it.family() })

        override fun toString(): String = "$owner.$member$type"
    }
}
