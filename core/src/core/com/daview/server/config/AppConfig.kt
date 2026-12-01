package com.daview.server.config

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.Path
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

@Serializable
data class StorageConfig(
    val url: String = "",
    val username: String = "",
    val password: String = ""
) {
    val configured: Boolean get() = url.isNotBlank()
}

@Serializable
data class ScraperConfig(
    val tmdbApiKey: String = "",
    val tvdbApiKey: String = "",
    val bangumiToken: String = "",
    val language: String = "zh-CN",
    val tmdbImageBase: String = "https://image.tmdb.org/t/p"
)

private const val DEFAULT_SYNC_PATH = "/daview-sync.json"

/**
 * Cross-device sync through the share itself: the watch state is written to one
 * file on the WebDAV target and read back by the other devices.
 */
@Serializable
data class SyncConfig(
    val enabled: Boolean = false,
    /** Path of the sync file relative to the WebDAV root. The app owns this file. */
    val remotePath: String = DEFAULT_SYNC_PATH,
    /** Floor on how often an automatic upload may run. */
    val minIntervalMinutes: Int = 10,
    val lastUploadAt: Long? = null,
    val lastPullAt: Long? = null,
    val lastError: String? = null,
    /** Whether scraped metadata is shared as well, through the logs beside the file. */
    val metadata: Boolean = true,
    /**
     * Names this device's scrape log. Blank until the first time it has
     * something to publish, and never copied to another device: two devices
     * writing the same log would overwrite each other's segments.
     */
    val deviceId: String = "",
    val lastMetadataAt: Long? = null,
    val metadataError: String? = null
) {
    internal val effectiveRemotePath: String get() = remotePath.ifBlank { DEFAULT_SYNC_PATH }
}

@Serializable
data class AppConfig(
    val serverName: String = "DAView",
    val storage: StorageConfig = StorageConfig(),
    val scraper: ScraperConfig = ScraperConfig(),
    /**
     * Read external players through the local pipe so playback position can be
     * derived from the byte offsets they request. Off hands them the storage
     * link instead, which is faster but reports no progress.
     */
    val trackExternalPlayers: Boolean = true,
    /**
     * Seconds without a byte request before an external session is considered
     * finished. Players buffer aggressively — PotPlayer can go a couple of
     * minutes between reads — so this has to be generous.
     */
    val externalSessionIdleTimeoutSec: Int = 300,
    val sync: SyncConfig = SyncConfig(),
    /**
     * Where downloads are written. Blank means `offline/` under the data
     * directory. Only the desktop offers to change it: on Android the app's
     * own storage is the one place that needs no permission and is cleared
     * with the app.
     */
    val offlineDirectory: String = ""
)

/**
 * Config lives in a single JSON file next to the database. Values may be
 * preloaded from environment variables at startup. Those effective settings
 * are persisted too, just as if they had been entered through the app.
 */
class ConfigStore internal constructor(
    val dataDir: Path,
    private val moveUnreadable: (Path, Path) -> Unit
) {
    constructor(dataDir: Path) : this(dataDir, { source, target -> Files.move(source, target); Unit })
    private val file: Path = dataDir.resolve("config.json")
    private val lock = ReentrantLock()
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private var unpreservedConfig: Throwable? = null

    @Volatile
    private var cached: AppConfig = load()

    val current: AppConfig get() = cached

    private fun load(): AppConfig {
        dataDir.createDirectories()
        val base = if (file.exists()) {
            runCatching { json.decodeFromString(AppConfig.serializer(), file.readText()) }
                .getOrElse { failure ->
                    setAside(failure)
                    AppConfig()
                }
        } else {
            AppConfig()
        }
        val withEnv = base.copy(
            storage = base.storage.copy(
                url = env("DAVIEW_WEBDAV_URL") ?: base.storage.url,
                username = env("DAVIEW_WEBDAV_USER") ?: base.storage.username,
                password = env("DAVIEW_WEBDAV_PASS") ?: base.storage.password
            ),
            scraper = base.scraper.copy(
                tmdbApiKey = env("DAVIEW_TMDB_KEY") ?: base.scraper.tmdbApiKey,
                tvdbApiKey = env("DAVIEW_TVDB_KEY") ?: base.scraper.tvdbApiKey,
                bangumiToken = env("DAVIEW_BANGUMI_TOKEN") ?: base.scraper.bangumiToken
            )
        )
        if (!file.exists()) persist(withEnv)
        return withEnv
    }

    fun update(transform: (AppConfig) -> AppConfig): AppConfig = lock.withLock {
        val next = transform(cached)
        persist(next)
        cached = next
        next
    }

    private fun persist(config: AppConfig) {
        unpreservedConfig?.let { failure ->
            setAside(failure)
            if (unpreservedConfig != null) {
                throw java.io.IOException("无法保留原配置文件，已取消保存；请检查文件权限或占用", failure)
            }
        }
        dataDir.createDirectories()
        val tmp = dataDir.resolve("config.json.tmp")
        tmp.writeText(json.encodeToString(AppConfig.serializer(), config))
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    /**
     * A config that will not parse is kept, not overwritten.
     *
     * Falling back to the defaults is right — the app has to start — but the
     * next save replaces `config.json`, and that file was the only copy of the
     * storage credentials and the API keys. A file cut short by a full disk or
     * a crash is usually still readable by eye, so it is moved aside under a
     * name that says what it is, and the log says where it went.
     */
    private fun setAside(failure: Throwable) {
        val kept = dataDir.resolve("config.json.unreadable-${System.currentTimeMillis()}-${System.nanoTime()}")
        val moved = runCatching { moveUnreadable(file, kept) }.isSuccess
        unpreservedConfig = if (moved) null else failure
        log.warn(
            "config.json could not be read ({}); starting from defaults{}",
            failure.message?.lineSequence()?.firstOrNull() ?: failure::class.simpleName,
            if (moved) ", the old file is kept as ${kept.fileName}" else ""
        )
    }

    private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

    companion object {
        private val log = org.slf4j.LoggerFactory.getLogger(ConfigStore::class.java)

        fun defaultDataDir(): Path {
            System.getenv("DAVIEW_DATA")?.takeIf { it.isNotBlank() }?.let { return Paths.get(it) }
            val local = System.getenv("LOCALAPPDATA")
            return if (local != null) Paths.get(local, "DAView") else Paths.get(System.getProperty("user.home"), ".daview")
        }
    }
}
