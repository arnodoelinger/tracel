package support.minecraft

import groovy.json.JsonSlurper
import java.io.File

/**
 * What `versions.json` says about one `Minecraft`.
 */
class MinecraftVersion(val name: String, private val properties: Map<String, String>) {
    fun get(property: String): String = properties[property] ?: error("versions.json has no \"$property\" for $name.")
}

/**
 * Every `Minecraft` a mod is built for. The code is written for the [newest],
 * the others are chiselled out of it.
 */
class MinecraftVersions private constructor(val newest: String, private val versions: Map<String, Map<String, String>>) {
    fun version(name: String): MinecraftVersion =
        MinecraftVersion(name, versions[name] ?: error("No Minecraft $name in versions.json, only ${versions.keys}."))

    /**
     * The version [project] is built for: the one its name ends in, else the one that was [asked] for.
     */
    fun of(project: String, asked: String?): MinecraftVersion =
        version(project.substringAfterLast('-').takeIf { it in versions } ?: asked ?: newest)

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun load(file: File): MinecraftVersions {
            val root = JsonSlurper().parse(file) as Map<String, Any>
            return MinecraftVersions(root["newest"] as String, root["versions"] as Map<String, Map<String, String>>)
        }
    }
}
