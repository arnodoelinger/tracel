package com.tracel.platform.common.util.text

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.mojang.brigadier.LiteralMessage
import com.mojang.brigadier.Message
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.translation.MiniMessageTranslationStore
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.translation.GlobalTranslator
import java.io.File
import java.io.InputStream
import java.util.*
import java.util.logging.Logger

/**
 * `Tracel`'s texts.
 */
public object Messages {
    private var store: MiniMessageTranslationStore? = null

    public val LOCALES: List<Locale> = listOf(
        Locale.ENGLISH,
        Locale.of("ru"),
        Locale.SIMPLIFIED_CHINESE,
    )

    public const val PREFIX: String = "tracel."

    @Volatile
    public var tooltip: (Component) -> Message = { LiteralMessage(it.plainEnglish()) }

    /**
     * Turns text into plain words. A platform sets its own when `Adventure` does not know
     * the names of the game there.
     */
    @Volatile
    public var words: PlainTextComponentSerializer = PlainTextComponentSerializer.plainText()

    /**
     * Loads or reloads every language: the files in the jar, and over them
     * the ones edited in [folder].
     */
    public fun load(folder: File, logger: Logger) {
        install(LOCALES.associateWith { locale ->
            val name = "lang/${locale.language}.json"
            merged(Messages::class.java.classLoader.getResourceAsStream(name), folder.resolve(name), logger::severe)
        })
    }

    /**
     * Replaces whatever was loaded with [tables]: prefixed keys to
     * `MiniMessage`, by language.
     */
    public fun install(tables: Map<Locale, Map<String, String>>) {
        val fresh = MiniMessageTranslationStore.create(Key.key("tracel", "messages"))
        fresh.defaultLocale(Locale.ENGLISH)
        tables.forEach(fresh::registerAll)
        unload()
        GlobalTranslator.translator().addSource(fresh)
        GlobalTranslator.translator().addSource(LowerCase)
        store = fresh
    }

    /**
     * Unloads the language store.
     */
    public fun unload() {
        store?.let(GlobalTranslator.translator()::removeSource)
        GlobalTranslator.translator().removeSource(LowerCase)
        store = null
    }

    /**
     * Merges the bundled and edited language files.
     */
    public fun merged(bundled: InputStream?, edited: File, complain: (String) -> Unit): Map<String, String> {
        val out = HashMap<String, String>()
        bundled?.use { out += read(it) }
        if (edited.isFile) {
            runCatching { edited.inputStream().use(::read) }
                .onSuccess { out += it }
                .onFailure { complain("${edited.path} is broken (${it.message}). Using the built-in texts.") }
        }
        return out.mapKeys { PREFIX + it.key }
    }

    /**
     * Reads a language file.
     */
    public fun read(input: InputStream): Map<String, String> =
        input.reader(Charsets.UTF_8).use { flatten(JsonParser.parseReader(it), "") }

    private fun flatten(json: JsonElement, path: String): Map<String, String> = when {
        json.isJsonObject -> json.asJsonObject.entrySet()
            .flatMap { (key, value) -> flatten(value, if (path.isEmpty()) key else "$path.$key").entries }
            .associate { it.key to it.value }

        json.isJsonPrimitive -> mapOf(path to json.asString)
        else -> error("$path: expected text or an object.")
    }
}
