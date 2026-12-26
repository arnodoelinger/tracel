package com.tracel.platform.common.maintenance

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.tracel.platform.common.util.version.Version
import com.tracel.platform.common.util.version.isDevelopment
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.*

private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
private val EVERY = 12.hours

private const val FEED = "https://api.github.com/repos/arnodoelinger/Tracel/releases?per_page=20"
private const val MODRINTH = "https://modrinth.com/plugin/tracel"

/**
 * A published `Tracel` release.
 *
 * @param page the release page on Modrinth, with the changes
 * @param download where the .jar is taken from, which is [page] too: Modrinth has the download button there
 */
public data class Release(val version: Version, val page: String, val download: String)

/**
 * The releases `GitHub` lists for `Tracel`.
 */
internal object ReleaseFeed {
    /**
     * The newest release that is newer than [current], if there is one.
     *
     * @throws [IOException] if `GitHub` cannot be asked
     */
    suspend fun newerThan(current: Version): Release? = withContext(Dispatchers.IO) {
        val request = HttpRequest.newBuilder(URI.create(FEED))
            .timeout(Duration.ofSeconds(15))
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Tracel")
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) throw IOException("GitHub answered ${response.statusCode()}")
        newest(response.body(), current)
    }

    /**
     * Picks the newest release in [body] (the feed's JSON) that beats [current].
     *
     * A pre-release is only offered to someone already on one: a stable server is not nagged about an alpha.
     */
    fun newest(body: String, current: Version): Release? {
        val releases = runCatching { JsonParser.parseString(body).asJsonArray }.getOrNull() ?: return null
        return releases.asSequence()
            .mapNotNull { it.asJsonObject.takeIf { json -> !json.flag("draft") } }
            .mapNotNull { json ->
                val version = json["tag_name"]?.asString?.removePrefix("v")?.let { Version.parse(it) }
                    ?: return@mapNotNull null
                if (version.isPreRelease && !current.isPreRelease) return@mapNotNull null
                val page = "$MODRINTH/version/$version"
                Release(version, page, page)
            }
            .filter { it.version > current }
            .maxByOrNull { it.version }
    }

    private fun JsonObject.flag(name: String): Boolean = this[name]?.let(JsonElement::getAsBoolean) == true
}

/**
 * Looks for a newer `Tracel` now and then, and remembers the newest it found.
 */
public class UpdateChecker(
    public val running: String,
    private val logger: Logger,
    private val scope: CoroutineScope,
) {
    /**
     * The release to tell operators about, or `null` if this one is the newest known.
     */
    @Volatile
    public var available: Release? = null; private set

    /**
     * Starts the periodic check. A server whose version cannot be read has nothing to compare, so it does not start.
     */
    public fun start() {
        val current = Version.parse(running) ?: return
        if (current.isDevelopment()) return
        scope.launch {
            while (isActive) {
                try {
                    val found = ReleaseFeed.newerThan(current)
                    if (found != null && found.version != available?.version) {
                        logger.info(
                            "Update available: $running -> ${found.version}. Download: ${found.page}"
                        )
                    }
                    available = found
                } catch (failure: Exception) {
                    logger.log(Level.FINE, "Could not check for updates ($failure).")
                }
                delay(EVERY)
            }
        }
    }
}
