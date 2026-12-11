package com.daview.shared.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What kind of content a user-defined library holds. Drives scanner + scraper choice. */
@Serializable
enum class LibraryKind {
    @SerialName("movie") MOVIE,
    @SerialName("series") SERIES,
    @SerialName("anime") ANIME,
    @SerialName("other") OTHER;

    val isSeriesLike: Boolean get() = this == SERIES || this == ANIME
}

@Serializable
enum class ItemKind {
    @SerialName("movie") MOVIE,
    @SerialName("series") SERIES,
    @SerialName("season") SEASON,
    @SerialName("episode") EPISODE
}

@Serializable
enum class StreamType {
    @SerialName("video") VIDEO,
    @SerialName("audio") AUDIO,
    @SerialName("subtitle") SUBTITLE
}

/** Metadata source. [NONE] means "do not scrape, use folder names only". */
@Serializable
enum class MetadataProvider {
    @SerialName("tmdb") TMDB,
    @SerialName("tvdb") TVDB,
    @SerialName("bangumi") BANGUMI,
    @SerialName("none") NONE;

    val displayName: String
        get() = when (this) {
            TMDB -> "TMDB"
            TVDB -> "TheTVDB"
            BANGUMI -> "bangumi.tv"
            NONE -> "不刮削"
        }

    /** Where the numeric id sits in that site's own URLs, shown next to the input. */
    val idHint: String
        get() = when (this) {
            TMDB -> "themoviedb.org/movie/<id> 或 /tv/<id>"
            TVDB -> "thetvdb.com 条目的数字 id"
            BANGUMI -> "bgm.tv/subject/<id>"
            NONE -> ""
        }
}

@Serializable
data class LibraryDto(
    val id: String,
    val name: String,
    val kind: LibraryKind,
    /** WebDAV path relative to the configured root, e.g. `/Ani`. */
    val path: String,
    val providerOrder: List<MetadataProvider> = emptyList(),
    val language: String = "zh-CN",
    val itemCount: Int = 0,
    val lastScanAt: Long? = null,
    val imageUrl: String? = null,
    /**
     * When a person last changed this definition, on whichever device. Zero
     * for one nobody has edited since this was recorded. It is what lets two
     * devices tell whose copy is the newer one when they meet in the sync
     * file; a scan does not move it.
     */
    val updatedAt: Long = 0
)

@Serializable
data class PersonDto(
    val name: String,
    val role: String? = null,
    val type: String = "Actor",
    val imageUrl: String? = null
)

@Serializable
data class MediaStreamDto(
    val index: Int,
    val type: StreamType,
    val codec: String? = null,
    val language: String? = null,
    val title: String? = null,
    val isDefault: Boolean = false,
    val isForced: Boolean = false,
    val isExternal: Boolean = false,
    /** WebDAV path for external subtitle files. */
    val externalPath: String? = null,
    val channels: Int? = null,
    val width: Int? = null,
    val height: Int? = null
) {
    val displayTitle: String
        get() = buildString {
            append(languageDisplayName(language))
            title?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
            codec?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it.uppercase()) }
            if (isExternal) append(" · 外挂")
            if (isForced) append(" · 强制")
        }
}

@Serializable
data class UserDataDto(
    val positionMs: Long = 0,
    val playedPercentage: Double = 0.0,
    val played: Boolean = false,
    val playCount: Int = 0,
    val favorite: Boolean = false,
    val lastPlayedAt: Long? = null,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null
)

@Serializable
data class MediaItemDto(
    val id: String,
    val libraryId: String,
    val kind: ItemKind,
    val parentId: String? = null,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val name: String,
    val originalName: String? = null,
    val sortName: String = "",
    val overview: String? = null,
    val year: Int? = null,
    val premiereDate: String? = null,
    val runtimeMs: Long? = null,
    val communityRating: Double? = null,
    /** Which provider the rating came from, so the page can say whose score it is. */
    val communityRatingSource: MetadataProvider? = null,
    val officialRating: String? = null,
    val genres: List<String> = emptyList(),
    val studios: List<String> = emptyList(),
    val people: List<PersonDto> = emptyList(),
    val indexNumber: Int? = null,
    val parentIndexNumber: Int? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val logoUrl: String? = null,
    val providerIds: Map<String, String> = emptyMap(),
    /**
     * Set when the user pinned an id by hand. Scraping then reuses that id and
     * never searches again, so a rescan cannot undo the correction.
     */
    val lockedProvider: MetadataProvider? = null,
    /** How the metadata was obtained. Written by the server; ignored on input. */
    val scrapeStatus: ScrapeStatus = ScrapeStatus.NONE,
    /** Set on a duplicate that has been folded into another item, which hides it. */
    val mergedInto: String? = null,
    /** When it was last scraped, or null when it never was. */
    val scrapedAt: Long? = null,
    val childCount: Int? = null,
    /** Episodes under this item: within a season, across a whole series. */
    val episodeCount: Int? = null,
    /** How many of those are marked watched. */
    val playedEpisodeCount: Int? = null,
    val path: String? = null,
    val sizeBytes: Long? = null,
    val mediaStreams: List<MediaStreamDto> = emptyList(),
    val userData: UserDataDto = UserDataDto(),
    /**
     * Fields a person typed in by hand (see [ManualField]). Scraping leaves
     * them alone until they are handed back, so a correction survives both a
     * rescan and a re-scrape.
     */
    val manualFields: List<String> = emptyList(),
    /** The file's chapters, read from the container when it is first played. */
    val chapters: List<ChapterDto> = emptyList()
) {
    val isPlayable: Boolean get() = kind == ItemKind.MOVIE || kind == ItemKind.EPISODE

    /**
     * Watched state for any kind of item. A film or episode carries its own
     * flag; a series or season is read from its episodes, which keeps the two
     * from disagreeing after a scan adds or removes files.
     */
    val playedState: PlayedState
        get() = when {
            isPlayable -> when {
                userData.played -> PlayedState.PLAYED
                userData.positionMs > 0 -> PlayedState.PARTIAL
                else -> PlayedState.NONE
            }
            (episodeCount ?: 0) == 0 -> PlayedState.NONE
            playedEpisodeCount == episodeCount -> PlayedState.PLAYED
            (playedEpisodeCount ?: 0) > 0 -> PlayedState.PARTIAL
            else -> PlayedState.NONE
        }

    /** `S01E03` style label, or null for non-episodes. */
    val episodeLabel: String?
        get() = if (kind != ItemKind.EPISODE) null else buildString {
            parentIndexNumber?.let { append("S").append(it.toString().padStart(2, '0')) }
            indexNumber?.let { append("E").append(it.toString().padStart(2, '0')) }
        }.takeIf { it.isNotEmpty() }
}

enum class PlayedState { NONE, PARTIAL, PLAYED }

/** One chapter of a file: where it starts and what the file calls it. */
@Serializable
data class ChapterDto(val startMs: Long, val title: String = "") {
    /**
     * Whether this chapter is an opening or an ending sequence, by the names
     * release groups give them. That is what a "skip" button can act on.
     */
    val isIntro: Boolean get() = matchesName(CHAPTER_INTRO_NAMES)
    val isOutro: Boolean get() = matchesName(CHAPTER_OUTRO_NAMES)

    private fun matchesName(names: List<String>): Boolean {
        val normalized = title.trim().lowercase()
        return names.any { normalized == it || normalized.startsWith("$it ") }
    }
}

private val CHAPTER_INTRO_NAMES = listOf("op", "opening", "intro", "片头", "片頭", "オープニング")
private val CHAPTER_OUTRO_NAMES = listOf("ed", "ending", "outro", "credits", "片尾", "エンディング")

/** Names stored in [MediaItemDto.manualFields]. */
object ManualField {
    const val NAME = "name"
    const val ORIGINAL_NAME = "originalName"
    const val OVERVIEW = "overview"
    const val YEAR = "year"
    const val GENRES = "genres"
    const val POSTER = "poster"
    const val BACKDROP = "backdrop"
}

/**
 * A subtitle choice of "none at all". A null index already means "nothing was
 * chosen", which is what let the choice to switch subtitles off be forgotten:
 * the next play fell back to the default track. This is the choice itself.
 */
const val SUBTITLE_OFF = -1

/** How an item's metadata was arrived at, so the detail page can say so. */
@Serializable
enum class ScrapeStatus {
    /** Never attempted — a fresh item, or no provider was configured. */
    @SerialName("none") NONE,

    /** A provider's entry matched on title and year. */
    @SerialName("matched") MATCHED,

    /**
     * No provider matched confidently, so the best candidate a later source
     * offered was taken rather than leaving the item bare. Worth checking.
     */
    @SerialName("fallback") FALLBACK,

    /** The user pinned the entry by hand. */
    @SerialName("manual") MANUAL,

    /** Every configured provider was asked and none had anything usable. */
    @SerialName("unmatched") UNMATCHED
}

@Serializable
data class ItemPage(
    val items: List<MediaItemDto>,
    val total: Int,
    val offset: Int
)

// ---------------------------------------------------------------- manual identify

/** One search hit from a metadata provider, shown as-is for the user to choose. */
@Serializable
data class ScrapeCandidateDto(
    val provider: MetadataProvider,
    val providerId: String,
    val title: String,
    val originalTitle: String? = null,
    val year: Int? = null,
    val overview: String? = null,
    val posterUrl: String? = null
)

/** What the client needs to open the identify dialog for one item. */
@Serializable
data class IdentifyContextDto(
    val itemId: String,
    val kind: ItemKind,
    /** Title parsed from the folder name, i.e. before any scraper renamed it. */
    val defaultQuery: String,
    val defaultYear: Int? = null,
    /** Providers with usable credentials on this server. */
    val providers: List<MetadataProvider> = emptyList(),
    val providerIds: Map<String, String> = emptyMap(),
    val lockedProvider: MetadataProvider? = null
)

/** Folds [sourceIds] into the item the request is addressed to. */
@Serializable
data class MergeRequest(val sourceIds: List<String>)

@Serializable
data class IdentifyRequest(
    val provider: MetadataProvider,
    val providerId: String
)

// ---------------------------------------------------------------- playback

@Serializable
enum class PlayerKind {
    @SerialName("internal") INTERNAL,
    @SerialName("potplayer") POTPLAYER,
    @SerialName("vlc") VLC,
    @SerialName("mpv") MPV,
    @SerialName("external") EXTERNAL
}

/** Where a local copy has got to. */
@Serializable
enum class DownloadState { QUEUED, RUNNING, DONE, FAILED }

/**
 * One item kept on this device: the video and every external subtitle that
 * sits beside it on the share.
 *
 * Downloads are per device on purpose and never travel in the sync file: what
 * one phone has room for says nothing about what another one wants.
 */
@Serializable
data class DownloadDto(
    val itemId: String,
    val name: String,
    val state: DownloadState,
    /** Bytes of every file in the download, as far as their sizes are known. */
    val totalBytes: Long = 0,
    val downloadedBytes: Long = 0,
    val error: String? = null,
    /**
     * Something worth knowing that did not stop the download: a subtitle that
     * could not be fetched, or what a queued item is waiting for.
     */
    val note: String? = null,
    /** How many subtitle files travel with the video, and how many of those failed. */
    val subtitleCount: Int = 0,
    val failedSubtitles: Int = 0,
    /** Where the video is on this device once it has arrived. */
    val file: String? = null,
    /** The show and the season this belongs to, so a run of episodes reads as one. */
    val seriesId: String? = null,
    val seriesName: String? = null,
    val seasonId: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val queuedAt: Long = 0
) {
    val fraction: Float
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f

    /** Queued or in flight — something the interface should keep watching. */
    val active: Boolean get() = state == DownloadState.QUEUED || state == DownloadState.RUNNING
}

/**
 * What downloading everything under a series or a season would amount to,
 * so the question can be asked with a number in it.
 */
@Serializable
data class DownloadEstimateDto(
    val episodes: Int,
    /** Episodes already on this device, which will not be fetched again. */
    val alreadyDone: Int,
    /** Bytes still to fetch. Short by whatever [unknownSizes] episodes weigh. */
    val bytes: Long,
    /** Episodes whose size the scan never recorded. */
    val unknownSizes: Int = 0
) {
    val pending: Int get() = episodes - alreadyDone
}

/** Where downloads go on this device, and how much room there is. */
@Serializable
data class OfflineSettingsDto(
    /** The directory the user chose, or blank for the default. */
    val directory: String = "",
    val defaultDirectory: String = "",
    /** Where downloads are actually written right now. */
    val effectiveDirectory: String = "",
    val usedBytes: Long = 0,
    val freeBytes: Long? = null
)

@Serializable
data class PlaybackStartRequest(
    val itemId: String,
    val player: PlayerKind = PlayerKind.INTERNAL,
    val deviceName: String = "unknown",
    /** Ask the server to stream bytes itself so external players can be tracked. */
    val trackThroughProxy: Boolean = false,
    /**
     * Where to start, overriding the stored resume point. Null means "carry on
     * from wherever this was left", which is what every call did before — there
     * was no way to ask for the beginning short of marking the thing unwatched,
     * and that threw the resume point away.
     */
    val startPositionMs: Long? = null,
    /**
     * The viewer's standing preferences, used only for an item nobody has
     * chosen tracks on yet — and only after the choice made on the episode
     * before it in the same series. Codes are [languageGroup] keys; an empty
     * string means "no preference", and [SUBTITLE_PREF_OFF] turns subtitles
     * off by default.
     */
    val preferredAudioLanguage: String = "",
    val preferredSubtitleLanguage: String = ""
)

/** The subtitle preference that means "start with subtitles off". */
const val SUBTITLE_PREF_OFF = "off"

@Serializable
data class PlaybackInfoDto(
    val sessionId: String,
    val item: MediaItemDto,
    /** Stable URL served by DAView. Safe to hand to an external player. */
    val streamUrl: String,
    /** Short-lived direct CDN URL, when the storage backend exposes one. */
    val directUrl: String? = null,
    val startPositionMs: Long,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
    /** Absolute URLs for external subtitle files, keyed by stream index. */
    val subtitleUrls: Map<Int, String> = emptyMap(),
    val container: String? = null,
    val runtimeMs: Long? = null,
    /**
     * The episode that follows this one in its run, if there is one. It travels
     * with the session so a player reaching the end can go straight on instead
     * of dropping the viewer back on a detail page to find it by hand.
     */
    val nextItemId: String? = null,
    val nextItemName: String? = null,
    /** The episode before this one, for a "previous episode" control. */
    val previousItemId: String? = null
)

@Serializable
data class PlaybackProgressRequest(
    val sessionId: String,
    val positionMs: Long,
    val paused: Boolean = false,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null
)

@Serializable
data class PlaybackStopRequest(
    val sessionId: String,
    val positionMs: Long
)

@Serializable
data class SessionStateDto(
    val sessionId: String,
    val itemId: String,
    val itemName: String,
    val player: PlayerKind,
    val deviceName: String,
    val positionMs: Long,
    val runtimeMs: Long? = null,
    val paused: Boolean = false,
    val startedAt: Long,
    val updatedAt: Long,
    /** How the position was derived; external players are estimated. */
    val positionSource: String = "client"
)

// ---------------------------------------------------------------- setup / admin

@Serializable
data class WebDavEntryDto(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long? = null,
    val lastModified: String? = null
)

@Serializable
data class StorageSettingsDto(
    val url: String = "",
    val username: String = "",
    /** Write-only. Reads always return an empty string. */
    val password: String = "",
    val passwordSet: Boolean = false,
    /** Set to forget the stored password; an empty [password] means "keep it". */
    val clearPassword: Boolean = false
)

@Serializable
data class ScraperSettingsDto(
    val tmdbApiKey: String = "",
    val tmdbApiKeySet: Boolean = false,
    val tvdbApiKey: String = "",
    val tvdbApiKeySet: Boolean = false,
    val bangumiToken: String = "",
    val bangumiTokenSet: Boolean = false,
    val language: String = "zh-CN",
    val tmdbImageBase: String = "https://image.tmdb.org/t/p",
    /** Keys to forget. An empty key field on its own means "keep the stored one". */
    val clearTmdbApiKey: Boolean = false,
    val clearTvdbApiKey: Boolean = false,
    val clearBangumiToken: Boolean = false
)

@Serializable
data class ServerSettingsDto(
    val storage: StorageSettingsDto = StorageSettingsDto(),
    val scraper: ScraperSettingsDto = ScraperSettingsDto(),
    val serverName: String = "DAView",
    val version: String = "1.0.0"
)

/** What a scan should actually do. */
@Serializable
enum class ScanMode {
    /**
     * The everyday scan, one level at a time: folders the library has never
     * seen are read and scraped first, then the ones it knows are checked for
     * new seasons and episodes, then whatever is no longer listed is removed.
     */
    @SerialName("full") FULL,

    /**
     * Skip the file walk and the container probing entirely; only scrape items
     * nothing has ever matched. Cheap, and the one to reach for after adding an
     * API key.
     */
    @SerialName("missing") MISSING,

    /** Walk the files and scrape everything again from scratch. */
    @SerialName("refresh") REFRESH
}

@Serializable
data class ScanProgressDto(
    val libraryId: String,
    val libraryName: String,
    val phase: String,
    val current: Int,
    val total: Int,
    val message: String = "",
    val running: Boolean = true,
    val finishedAt: Long? = null,
    val error: String? = null,
    /** Started by the app on its own, not by a person; the interface stays quiet unless it found something. */
    val automatic: Boolean = false,
    /** Films and shows that were not there before, once the scan is done. */
    val newTitles: Int = 0,
    /** Episodes added under shows that were already there. */
    val newEpisodes: Int = 0,
    val removed: Int = 0,
    /** Previously indexed video files whose version changed during a startup check. */
    val modifiedFiles: Int = 0
)

@Serializable
data class ServerInfoDto(
    val name: String,
    val version: String,
    val storageConfigured: Boolean,
    val libraryCount: Int,
    val itemCount: Int
)

// ---------------------------------------------------------------- backup

const val BACKUP_FORMAT = "daview-backup"
const val BACKUP_VERSION = 1

/**
 * Server configuration as it travels between installations. Secrets are only
 * filled in when the export explicitly asked for them; an empty string means
 * "keep whatever the importing server already has".
 */
@Serializable
data class BackupSettingsDto(
    val serverName: String = "DAView",
    val storage: StorageSettingsDto = StorageSettingsDto(),
    val scraper: ScraperSettingsDto = ScraperSettingsDto(),
    val trackExternalPlayers: Boolean = true,
    val externalSessionIdleTimeoutSec: Int = 300
)

/** One catalogue row plus the bookkeeping the API normally hides. */
@Serializable
data class BackupItemDto(
    val item: MediaItemDto,
    val dateCreated: Long = 0,
    val dateModified: Long = 0,
    val etag: String? = null,
    val scrapedAt: Long? = null,
    val probedAt: Long? = null,
    val fileModifiedAt: Long? = null
)

/** Watch state, keyed by item id. Item ids are derived from library id + path,
 *  so they line up again on the other machine as long as the libraries match. */
@Serializable
data class BackupUserDataDto(
    val itemId: String,
    val data: UserDataDto,
    /** When this row last changed. Sync keeps the newer side; a restore ignores it. */
    val updatedAt: Long = 0
)

/**
 * A scrape entry the user chose by hand, keyed by item id like the watch state.
 *
 * It travels separately from the catalogue because it is the one piece of
 * scrape data that is a decision rather than a derivation: every device can
 * rebuild titles and artwork by scraping, but none of them can rediscover that
 * this folder is *that* entry — that is exactly the judgement automatic
 * matching got wrong. A few dozen bytes each, against 4 MB for the catalogue.
 */
@Serializable
data class BackupPinDto(
    val itemId: String,
    val provider: MetadataProvider,
    val providerId: String,
    val updatedAt: Long = 0
)

/**
 * How far one device's scrape log reaches, as the sync file announces it.
 *
 * The rows themselves live in that device's own files beside the sync file;
 * this entry is what lets every other device tell, from the one file it reads
 * anyway, whether there is anything new to fetch and exactly which segments
 * hold it. Positions only ever grow, so two copies of an entry merge by taking
 * the one that reaches further.
 */
@Serializable
data class MetadataLogDto(
    /** The device that writes this log. Nobody else ever writes to it. */
    val writer: String,
    /** The last segment published. */
    val seq: Long = 0,
    /** The position the compacted base file covers; zero when there is none yet. */
    val baseSeq: Long = 0,
    /** The oldest segment still on the share. */
    val firstSeq: Long = 1,
    /** The share refused a folder, so the files sit beside the sync file instead. */
    val flat: Boolean = false,
    val updatedAt: Long = 0
)

@Serializable
data class BackupFileDto(
    val format: String = BACKUP_FORMAT,
    val version: Int = BACKUP_VERSION,
    val createdAt: Long = 0,
    val serverVersion: String = "",
    /** True when credentials are inside; the file is then as sensitive as they are. */
    val containsSecrets: Boolean = false,
    val settings: BackupSettingsDto? = null,
    val libraries: List<LibraryDto> = emptyList(),
    val userData: List<BackupUserDataDto> = emptyList(),
    val pins: List<BackupPinDto> = emptyList(),
    val items: List<BackupItemDto> = emptyList(),
    /** Sync only: where each device's scrape log stands. A backup leaves it out. */
    val metadataLogs: List<MetadataLogDto> = emptyList()
)

@Serializable
data class BackupSummaryDto(
    val settingsApplied: Boolean = false,
    val libraries: Int = 0,
    val items: Int = 0,
    val userData: Int = 0,
    val pins: Int = 0,
    val containsSecrets: Boolean = false,
    val createdAt: Long = 0
)

// ---------------------------------------------------------------- sync

@Serializable
data class SyncSettingsDto(
    val enabled: Boolean = false,
    val remotePath: String = "/daview-sync.json",
    val minIntervalMinutes: Int = 10,
    val lastUploadAt: Long? = null,
    val lastPullAt: Long? = null,
    val lastError: String? = null,
    /** Whether the storage accepts writes. Null until something has tried. */
    val writable: Boolean? = null,
    /** Whether scraped metadata travels too, on top of the sync file. */
    val metadata: Boolean = true,
    /** When rows last went out or came in. */
    val lastMetadataAt: Long? = null,
    val metadataError: String? = null
)

@Serializable
data class SyncResultDto(
    val ok: Boolean,
    val message: String,
    val at: Long = 0,
    val bytes: Int? = null,
    val libraries: Int? = null,
    val userData: Int? = null,
    /** Scraping corrections taken from the file; with the two above, what a pull changed here. */
    val pins: Int? = null,
    /** Scraped rows taken from other devices' logs. */
    val metadata: Int? = null,
    /** Set when the storage itself refused the write, as opposed to a network error. */
    val readOnlyStorage: Boolean = false
)

@Serializable
data class ApiError(val error: String, val detail: String? = null)

/**
 * The language a stream is in, reduced to one key per language (and per script
 * for Chinese), so a preference of "日语" matches `ja`, `jpn` and `jp` alike.
 * Null when the code is missing or means nothing.
 */
fun languageGroup(code: String?): String? {
    val value = code?.trim()?.lowercase()?.replace('_', '-') ?: return null
    if (value.isEmpty()) return null
    return when (value) {
        "zh-hans", "zhs", "chs", "zh-cn", "zh-sg", "zh-hans-cn", "sc", "gb", "简体", "简中" -> "zh-Hans"
        "zh-hant", "zht", "cht", "zh-tw", "zh-hk", "zh-mo", "zh-hant-tw", "zh-hant-hk", "tc", "big5", "繁体", "繁中" -> "zh-Hant"
        "zh", "chi", "zho", "cmn", "yue", "chinese" -> "zh"
        "ja", "jpn", "jp", "japanese" -> "ja"
        "en", "eng", "english" -> "en"
        "ko", "kor", "korean" -> "ko"
        "und", "unknown", "mis", "zxx" -> null
        else -> value.substringBefore('-').takeIf { it.isNotBlank() }
    }
}

/** The choices a preference can be set to, with how the settings page names them. */
val PREFERRED_LANGUAGES: List<Pair<String, String>> = listOf(
    "zh-Hans" to "简体中文",
    "zh-Hant" to "繁体中文",
    "ja" to "日语",
    "en" to "英语",
    "ko" to "韩语"
)

/** ISO-639 (and a few BCP-47) codes seen in real media libraries. */
fun languageDisplayName(code: String?): String {
    if (code.isNullOrBlank()) return "未知"
    return when (code.lowercase()) {
        "zh", "chi", "zho", "cmn" -> "中文"
        "zh-hans", "zhs", "chs", "zh-cn", "zh-hans-cn" -> "简体中文"
        "zh-hant", "zht", "cht", "zh-tw", "zh-hk", "zh-hant-tw" -> "繁体中文"
        "ja", "jpn", "jp" -> "日语"
        "en", "eng" -> "英语"
        "ko", "kor" -> "韩语"
        "fr", "fra", "fre" -> "法语"
        "de", "deu", "ger" -> "德语"
        "ru", "rus" -> "俄语"
        "es", "spa" -> "西班牙语"
        "it", "ita" -> "意大利语"
        "pt", "por" -> "葡萄牙语"
        "th", "tha" -> "泰语"
        "vi", "vie" -> "越南语"
        "ar", "ara" -> "阿拉伯语"
        "und", "unknown" -> "未知"
        else -> code
    }
}
