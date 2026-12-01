package com.daview.server.api

import com.daview.server.ServerContext
import com.daview.server.config.StorageConfig
import com.daview.server.db.Repository
import com.daview.server.library.Scanner
import com.daview.server.media.ImageCache.Companion.FILE_SCHEME
import com.daview.server.scraper.HttpScraper
import com.daview.server.storage.DavEntry
import com.daview.server.storage.WebDavClient
import com.daview.shared.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Everything the app can ask of its library, in one place.
 *
 * This is the seam the HTTP layer used to be. Routes had grown real decisions
 * inside them — which episode "play" lands on, which audio track starts
 * selected, what marking a season watched means — and none of those are about
 * HTTP, so an app holding the core in its own process had no way to reach them
 * except by talking to itself over a socket.
 *
 * The HTTP server that was the other front end has been removed; the desktop
 * and Android apps are what call this now. Anything that belongs to only one
 * of them is a platform concern and lives there, not here.
 */
class MediaFacade(private val context: ServerContext) {

    /** What went wrong, in terms both a route and a UI can act on. */
    enum class Failure { NOT_FOUND, INVALID, UPSTREAM }

    class FacadeException(
        val failure: Failure,
        override val message: String,
        val detail: String? = null
    ) : Exception(message)

    private fun notFound(message: String, detail: String? = null): Nothing =
        throw FacadeException(Failure.NOT_FOUND, message, detail)

    private fun invalid(message: String, detail: String? = null): Nothing =
        throw FacadeException(Failure.INVALID, message, detail)

    /**
     * Runs [block] off whatever thread called in.
     *
     * Every public method below goes through this. The catalogue lives in
     * SQLite on the caller's own disk, and the caller is a Compose UI: a read
     * that takes 200 ms is 200 ms the window does not repaint. Putting the
     * boundary here rather than at each call site means a screen cannot forget
     * it, and it keeps the state assignments that follow a call on the thread
     * the caller was already on.
     *
     * Nesting is deliberate — an inner `io { }` inside a wrapped body is a
     * `withContext` to the dispatcher it is already on, which costs nothing.
     */
    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    // ------------------------------------------------------------ server info

    suspend fun info(): ServerInfoDto = io {
        ServerInfoDto(
            name = context.config.serverName,
            version = context.appVersion,
            storageConfigured = context.webdav() != null,
            libraryCount = context.repository.libraries().size,
            itemCount = context.repository.totalItemCount()
        )
    }

    suspend fun settings(): ServerSettingsDto = io { context.config.toSettingsDto(context.appVersion) }

    suspend fun updateSettings(incoming: ServerSettingsDto): ServerSettingsDto = io {
        val updated = context.updateConfig { current ->
            current.copy(
                serverName = incoming.serverName.ifBlank { current.serverName },
                storage = current.storage.copy(
                    url = incoming.storage.url.ifBlank { current.storage.url },
                    username = incoming.storage.username.ifBlank { current.storage.username },
                    // An empty password means "keep the stored one"; forgetting
                    // it has to be asked for in so many words.
                    password = when {
                        incoming.storage.clearPassword -> ""
                        else -> incoming.storage.password.ifBlank { current.storage.password }
                    }
                ),
                scraper = current.scraper.copy(
                    tmdbApiKey = if (incoming.scraper.clearTmdbApiKey) "" else
                        incoming.scraper.tmdbApiKey.ifBlank { current.scraper.tmdbApiKey },
                    tvdbApiKey = if (incoming.scraper.clearTvdbApiKey) "" else
                        incoming.scraper.tvdbApiKey.ifBlank { current.scraper.tvdbApiKey },
                    bangumiToken = if (incoming.scraper.clearBangumiToken) "" else
                        incoming.scraper.bangumiToken.ifBlank { current.scraper.bangumiToken },
                    language = incoming.scraper.language.ifBlank { current.scraper.language }
                )
            )
        }
        updated.toSettingsDto(context.appVersion)
    }

    /**
     * The stored credentials, for the person sitting at this device to read
     * back. They were write-only, so a key pasted wrong could only be
     * discovered by a scrape that failed.
     */
    suspend fun storedSecrets(): Map<String, String> = io {
        mapOf(
            "password" to context.config.storage.password,
            "tmdb" to context.config.scraper.tmdbApiKey,
            "tvdb" to context.config.scraper.tvdbApiKey,
            "bangumi" to context.config.scraper.bangumiToken
        )
    }

    // ------------------------------------------------------------ storage

    suspend fun testStorage(incoming: StorageSettingsDto): List<WebDavEntryDto> = io {
        val effective = StorageConfig(
            url = incoming.url.ifBlank { context.config.storage.url },
            username = incoming.username.ifBlank { context.config.storage.username },
            password = incoming.password.ifBlank { context.config.storage.password }
        )
        if (!effective.configured) invalid("缺少 WebDAV 地址")
        WebDavClient(effective).probe().map { it.toDto() }
    }

    suspend fun browseStorage(path: String): List<WebDavEntryDto> = io {
        val dav = context.webdav() ?: invalid("WebDAV 未配置")
        dav.list(path).map { it.toDto() }
    }

    // ------------------------------------------------------------ libraries

    suspend fun libraries(): List<LibraryDto> = io { context.repository.libraries() }

    suspend fun createLibrary(incoming: LibraryDto): LibraryDto = io {
        // Adding it back by hand is the clearest possible statement that the
        // earlier delete no longer stands.
        context.repository.forgetDeletedLibrary(
            incoming.id.ifBlank { Scanner.libraryId(incoming.path) }
        )
        val library = incoming.copy(
            // Derived from the path, not random: another device pointed at the
            // same folder has to reach the same id by itself, or the item ids
            // built on top of it — and every watch record keyed by them — will
            // not line up across the sync file.
            id = incoming.id.ifBlank { Scanner.libraryId(incoming.path) },
            name = incoming.name.ifBlank { incoming.path.trim('/').substringAfterLast('/') },
            providerOrder = incoming.providerOrder.ifEmpty { context.metadata.defaultOrder(incoming.kind) },
            // A person defined this, now: the stamp the sync merge goes by.
            updatedAt = System.currentTimeMillis()
        )
        context.repository.upsertLibrary(library)
        context.repository.library(library.id) ?: library
    }

    suspend fun updateLibrary(id: String, incoming: LibraryDto): LibraryDto = io {
        context.repository.library(id) ?: notFound("媒体库不存在")
        // Stamped, or the next sync pull puts back whatever the sync file
        // still says; see applyBackup.
        context.repository.upsertLibrary(incoming.copy(id = id, updatedAt = System.currentTimeMillis()))
        context.repository.library(id) ?: notFound("媒体库不存在")
    }

    suspend fun deleteLibrary(id: String) = io { context.repository.deleteLibrary(id) }

    suspend fun scan(libraryId: String, mode: ScanMode, afterRunning: Boolean = false): ScanProgressDto = io {
        val library = context.repository.library(libraryId) ?: notFound("媒体库不存在")
        context.scans.submit(library, mode, afterRunning = afterRunning)
    }

    /**
     * Queues the everyday scan of every library, as the app does when it
     * starts. Marked automatic, so the interface only speaks up if a scan
     * found something. Nothing is queued without a share to read.
     */
    suspend fun scanAll(automatic: Boolean = true): List<ScanProgressDto> = io {
        if (context.webdav() == null) emptyList()
        else context.repository.libraries().map { context.scans.submit(it, ScanMode.FULL, automatic) }
    }

    /**
     * Scrapes one item again.
     *
     * A fallback match writes scraped_at, and the "只刮削未刮削的" pass keys off
     * exactly that — so an entry that landed on the wrong title could only be
     * revisited by re-scraping the whole library, which is minutes to hours of
     * round trips for one wrong poster.
     */
    suspend fun refreshItem(id: String, links: AssetLinks): MediaItemDto = io {
        val item = context.repository.item(id) ?: notFound("条目不存在")
        context.metadata.enrichItem(item, context.providerOrderFor(item), context.scraperConfigFor(item))
        (context.repository.item(id) ?: item).withAssetUrls(links)
    }

    suspend fun scanStatus(): List<ScanProgressDto> = io { context.scans.status() }

    suspend fun cancelScan(libraryId: String) = io { context.scans.cancel(libraryId) }

    // ------------------------------------------------------------ items

    suspend fun items(
        links: AssetLinks,
        libraryId: String? = null,
        parentId: String? = null,
        topLevelOnly: Boolean = false,
        kind: ItemKind? = null,
        search: String? = null,
        favorite: Boolean? = null,
        played: Boolean? = null,
        inProgress: Boolean = false,
        genre: String? = null,
        yearFrom: Int? = null,
        yearTo: Int? = null,
        searchPeople: Boolean = false,
        sort: String = "sortName",
        descending: Boolean = false,
        limit: Int = 100,
        offset: Int = 0
    ): ItemPage = io {
        val (items, total) = context.repository.query(
            Repository.Query(
                libraryId = libraryId,
                parentId = parentId,
                topLevelOnly = topLevelOnly,
                kind = kind,
                search = search,
                favorite = favorite,
                played = played,
                inProgress = inProgress,
                genre = genre,
                yearFrom = yearFrom,
                yearTo = yearTo,
                searchPeople = searchPeople,
                sort = sort,
                descending = descending,
                limit = limit.coerceIn(1, 500),
                offset = offset.coerceAtLeast(0)
            )
        )
        ItemPage(items.map { it.withAssetUrls(links) }, total, offset)
    }

    /**
     * Where the first top-level entry of a library whose sort name reaches
     * [boundary] sits, under the same filters the page shows — the target of a
     * jump to a letter. Only meaningful for the sort-name order.
     */
    suspend fun libraryPosition(
        libraryId: String,
        boundary: String,
        search: String? = null,
        favorite: Boolean? = null,
        played: Boolean? = null,
        inProgress: Boolean = false,
        genre: String? = null,
        yearFrom: Int? = null,
        yearTo: Int? = null,
        descending: Boolean = false
    ): Int = io {
        context.repository.positionOf(
            Repository.Query(
                libraryId = libraryId,
                topLevelOnly = true,
                search = search,
                favorite = favorite,
                played = played,
                inProgress = inProgress,
                genre = genre,
                yearFrom = yearFrom,
                yearTo = yearTo,
                descending = descending
            ),
            boundary
        )
    }

    suspend fun libraryGenres(libraryId: String): List<String> = io { context.repository.libraryGenres(libraryId) }

    suspend fun libraryYears(libraryId: String): List<Int> = io { context.repository.libraryYears(libraryId) }

    /**
     * Probes the container on first open. Track lists are what the detail page
     * and the player both need, and reading them costs a couple of range
     * requests, so it happens once per item rather than during the scan.
     */
    suspend fun item(id: String, links: AssetLinks): MediaItemDto = io {
        val item = context.repository.item(id) ?: notFound("条目不存在")
        val enriched = if (item.isPlayable && item.mediaStreams.none { !it.isExternal }) {
            io { runCatching { context.streams.probeItem(item) }.getOrDefault(item) }
        } else item
        enriched.withAssetUrls(links)
    }

    suspend fun children(id: String, links: AssetLinks): List<MediaItemDto> =
        io { context.repository.children(id).map { it.withAssetUrls(links) } }

    /** Takes an item off the continue-watching shelf, keeping its position. */
    suspend fun setHiddenFromResume(id: String, hidden: Boolean) = io {
        context.repository.setHiddenFromResume(id, hidden)
    }

    /**
     * Corrects an entry by hand.
     *
     * There was no way to change a single field. A title scraped onto the wrong
     * remake, or a folder no source has ever heard of and whose name is
     * therefore "XXX.2019.1080p.WEB-DL", could only be fixed by pointing the
     * whole entry at a different provider id — or not at all. Only the fields
     * given are written; the rest keep whatever they had.
     */
    suspend fun updateItem(
        id: String,
        links: AssetLinks,
        name: String? = null,
        originalName: String? = null,
        overview: String? = null,
        year: Int? = null,
        genres: List<String>? = null
    ): MediaItemDto = io {
        context.repository.item(id) ?: notFound("条目不存在")
        context.repository.updateItemFields(id, name, originalName, overview, year, genres)
        (context.repository.item(id) ?: notFound("条目不存在")).withAssetUrls(links)
    }

    suspend fun setFavorite(id: String, value: Boolean): UserDataDto =
        io { context.repository.setFavorite(id, value) }

    /**
     * The episode "play" lands on for a series or a season — the same answer
     * [startPlayback] arrives at, so a page can name it before it is pressed.
     */
    suspend fun nextEpisode(id: String, links: AssetLinks): MediaItemDto? =
        io { context.repository.nextEpisodeUnder(id)?.withAssetUrls(links) }

    /** Remembers an audio or subtitle choice made before pressing play. */
    suspend fun setTrackSelection(id: String, audio: Int?, subtitle: Int?) =
        io { context.repository.setTrackSelection(id, audio, subtitle) }

    suspend fun clearTrackSelection(id: String, audio: Boolean, subtitle: Boolean) =
        io { context.repository.clearTrackSelection(id, audio, subtitle) }

    /** Hands every hand-typed field back to the scraper and scrapes again. */
    suspend fun revertManualEdits(id: String, links: AssetLinks): MediaItemDto = io {
        context.repository.item(id) ?: notFound("条目不存在")
        context.repository.clearManualFields(id)
        refreshItem(id, links)
    }

    /** Takes a manual identify off and lets the item match on its own again. */
    suspend fun unpin(id: String, links: AssetLinks): MediaItemDto = io {
        val item = identifiable(id)
        context.metadata.unpin(item, context.providerOrderFor(item), context.scraperConfigFor(item))
        (context.repository.item(id) ?: item).withAssetUrls(links)
    }

    /**
     * Uses an image the user picked as the poster or the backdrop. It is copied
     * under the data directory, because the file it came from may be a phone's
     * content URI or a download folder that gets tidied.
     */
    suspend fun setArtwork(id: String, type: String, bytes: ByteArray, extension: String, links: AssetLinks): MediaItemDto = io {
        context.repository.item(id) ?: notFound("条目不存在")
        if (bytes.isEmpty()) invalid("图片是空的")
        val kind = if (type == "backdrop") "backdrop" else "primary"
        val ext = extension.lowercase().takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
        val dir = context.configStore.dataDir.resolve("artwork")
        java.nio.file.Files.createDirectories(dir)
        // A new name per upload, so the image loader's cache (keyed by address)
        // shows the new picture instead of the one it already has.
        val file = dir.resolve("$id-$kind-${System.currentTimeMillis()}.$ext")
        java.nio.file.Files.write(file, bytes)
        context.repository.setArtwork(id, if (kind == "backdrop") "backdrop" else "poster", "$FILE_SCHEME$file")
        (context.repository.item(id) ?: notFound("条目不存在")).withAssetUrls(links)
    }

    private fun episodeIdsOrSelf(id: String) = context.repository.episodeIdsUnder(id).ifEmpty { listOf(id) }

    /**
     * The watch state of [id] — or of every episode under it — as it stands,
     * so a change made in one tap can be taken back in one tap.
     */
    suspend fun watchStateSnapshot(id: String): Map<String, UserDataDto> = io {
        val ids = episodeIdsOrSelf(id)
        ids.associateWith { context.repository.userData(it) }
    }

    /** Puts a snapshot from [watchStateSnapshot] back. */
    suspend fun restoreWatchState(snapshot: Map<String, UserDataDto>) = io {
        snapshot.forEach { (itemId, data) -> context.repository.restoreUserData(itemId, data) }
    }

    /**
     * Every episode under a series or a season, for downloading a run at once.
     * Queued in running order, so the first episode is watchable first.
     * Returns how many were not already here.
     */
    suspend fun downloadAll(id: String): Int = io {
        val ids = episodeIdsOrSelf(id)
        val pending = ids.filterNot { context.offline.isComplete(it) }
        pending.forEach { context.offline.start(it) }
        pending.size
    }

    /**
     * What downloading everything under [id] amounts to, before it is asked
     * for: two dozen episodes are tens of gigabytes, and a tap should not
     * commit to that without saying so.
     */
    suspend fun downloadEstimate(id: String): DownloadEstimateDto = io {
        val episodes = context.repository.episodeSizesUnder(id).ifEmpty {
            context.repository.item(id)?.takeIf { it.isPlayable }?.let { listOf(it.id to it.sizeBytes) } ?: emptyList()
        }
        val pending = episodes.filterNot { (episodeId, _) -> context.offline.isComplete(episodeId) }
        DownloadEstimateDto(
            episodes = episodes.size,
            alreadyDone = episodes.size - pending.size,
            bytes = pending.sumOf { (_, size) -> size ?: 0L },
            unknownSizes = pending.count { (_, size) -> size == null }
        )
    }

    /** Stops every queued or running download under [id], or [id] itself. */
    suspend fun cancelDownloadsUnder(id: String): Int = io {
        val ids = episodeIdsOrSelf(id)
        val active = ids.filter { context.repository.download(it)?.active == true }
        active.forEach { context.offline.cancel(it) }
        active.size
    }

    /** Deletes every copy under [id], or of [id] itself. */
    suspend fun removeDownloadsUnder(id: String): Int = io {
        val ids = episodeIdsOrSelf(id)
        val kept = ids.filter { context.repository.download(it) != null }
        kept.forEach { context.offline.remove(it) }
        kept.size
    }

    /**
     * A series or a season has no bytes of its own, so marking one watched
     * means marking the episodes under it; its own row would just be a second
     * answer to the same question, free to drift from the episodes.
     */
    suspend fun setPlayed(id: String, value: Boolean): UserDataDto = io {
        val episodes = context.repository.episodeIdsUnder(id)
        if (episodes.isEmpty()) return@io context.repository.setPlayed(id, value)
        episodes.forEach { context.repository.setPlayed(it, value) }
        context.repository.userData(id)
    }

    // ------------------------------------------------------------ home rows

    suspend fun resume(limit: Int, links: AssetLinks) =
        io { context.repository.resume(limit).map { it.withAssetUrls(links) } }

    suspend fun nextUp(limit: Int, links: AssetLinks) =
        io { context.repository.nextUp(limit).map { it.withAssetUrls(links) } }

    suspend fun latest(libraryId: String?, limit: Int, links: AssetLinks) =
        io { context.repository.latest(libraryId, limit).map { it.withAssetUrls(links) } }

    suspend fun unwatched(libraryId: String?, limit: Int, links: AssetLinks) =
        io { context.repository.unwatched(libraryId, limit).map { it.withAssetUrls(links) } }

    // ------------------------------------------------------------ merging duplicates

    suspend fun mergedSources(id: String, links: AssetLinks) =
        io { context.repository.mergedSources(id).map { it.withAssetUrls(links) } }

    suspend fun merge(targetId: String, sourceIds: List<String>, links: AssetLinks): MediaItemDto = io {
        val target = context.repository.item(targetId) ?: notFound("条目不存在")
        val sources = sourceIds.filter { it != target.id }.mapNotNull { context.repository.item(it) }
        if (sources.isEmpty()) invalid("没有可合并的条目")
        sources.firstOrNull { it.kind != target.kind }?.let {
            invalid("只能合并同类条目", "${it.name} 是 ${it.kind}，目标是 ${target.kind}")
        }
        context.repository.mergeItems(target.id, sources.map { it.id })
        context.repository.item(target.id)!!.withAssetUrls(links)
    }

    suspend fun unmerge(id: String, links: AssetLinks): MediaItemDto = io {
        val source = context.repository.item(id)
        if (source?.mergedInto == null) invalid("这个条目没有被合并")
        context.repository.unmergeItem(id)
        context.repository.item(id)!!.withAssetUrls(links)
    }

    // ------------------------------------------------------------ manual identify

    /** Only whole films and series carry scraped metadata of their own. */
    private fun identifiable(id: String): MediaItemDto {
        val item = context.repository.item(id) ?: notFound("条目不存在")
        if (item.kind != ItemKind.MOVIE && item.kind != ItemKind.SERIES) {
            invalid("只有电影和剧集可以手动指定")
        }
        return item
    }

    suspend fun identifyContext(id: String): IdentifyContextDto = io {
        val item = identifiable(id)
        val parsed = context.metadata.folderTitle(item)
        IdentifyContextDto(
            itemId = item.id,
            kind = item.kind,
            defaultQuery = parsed.title,
            defaultYear = parsed.year ?: item.year,
            providers = context.metadata.availableProviders(context.config.scraper),
            providerIds = item.providerIds,
            lockedProvider = item.lockedProvider
        )
    }

    suspend fun identifySearch(
        id: String,
        provider: MetadataProvider?,
        query: String?,
        year: Int?
    ): List<ScrapeCandidateDto> = io {
        val item = identifiable(id)
        if (provider == null || provider == MetadataProvider.NONE) invalid("未知的刮削源")
        val effectiveQuery = query?.takeIf { it.isNotBlank() } ?: context.metadata.folderTitle(item).title
        val kind = if (item.kind == ItemKind.MOVIE) ItemKind.MOVIE else ItemKind.SERIES
        val (found, failure) = HttpScraper.withFailures {
            context.metadata.searchProvider(provider, effectiveQuery, year, kind, context.scraperConfigFor(item))
        }
        if (found.isEmpty() && failure != null) {
            throw FacadeException(Failure.UPSTREAM, "${provider.displayName} 搜索失败", failure)
        }
        found.map {
            ScrapeCandidateDto(
                provider = provider,
                providerId = it.providerId,
                title = it.title,
                originalTitle = it.originalTitle,
                year = it.year,
                overview = it.overview?.take(400),
                posterUrl = it.posterUrl
            )
        }
    }

    suspend fun identify(id: String, request: IdentifyRequest, links: AssetLinks): MediaItemDto = io {
        val item = identifiable(id)
        if (request.provider == MetadataProvider.NONE || request.providerId.isBlank()) {
            invalid("需要刮削源与条目 id")
        }
        val updated = context.metadata.identify(
            item = item,
            provider = request.provider,
            providerId = request.providerId,
            order = context.providerOrderFor(item),
            config = context.scraperConfigFor(item)
        ) ?: throw FacadeException(
            Failure.UPSTREAM,
            "刮削失败",
            "${request.provider.displayName} 上没有 id ${request.providerId.trim()}，或该源未配置密钥"
        )
        updated.withAssetUrls(links)
    }

    // ------------------------------------------------------------ playback

    /**
     * Turns "play this" into a session plus an address the player can fetch.
     *
     * Pressing play on a series or a season has to land on an episode: their
     * own path is a directory, and asking the storage to stream a directory is
     * how this used to fail — a 502 with nothing in the player to say why.
     */
    suspend fun startPlayback(request: PlaybackStartRequest, links: AssetLinks): PlaybackInfoDto = io {
        // Played in the first seconds after launch, the stored position can
        // be one another device has since moved on from, and the first report
        // would stamp it as the newest and send it back to every device. The
        // startup pull is bounded and returns at once when it is already done
        // or sync is off.
        context.sync.pullOnStartup()
        val requested = context.repository.item(request.itemId)
        val stored = when {
            requested == null -> null
            requested.isPlayable -> requested
            else -> context.repository.nextEpisodeUnder(requested.id)
        }
        val storedPath = stored?.path
        if (stored == null || storedPath == null) {
            notFound("没有可播放的内容", requested?.let { "${it.name} 下没有分集" })
        }

        val probed = runCatching { context.streams.probeItem(stored) }.getOrDefault(stored)
        // Chapters travel with the session, for the chapter list and for a
        // "skip opening" button where the release marks one.
        val item = probed.copy(
            chapters = runCatching { context.streams.chapters(probed) }.getOrDefault(probed.chapters)
        )
        val mediaPath = item.path ?: storedPath
        val userData = item.userData
        // The episode watched before this one in the same series, whose track
        // choice this one should start on.
        val previousChoice = item.seriesId
            ?.takeIf { item.kind == ItemKind.EPISODE }
            ?.let { context.repository.lastTrackChoiceInSeries(it, item.id) }
        val audio = TrackChoice.audio(item, previousChoice, request.preferredAudioLanguage)
        val subtitle = TrackChoice.subtitle(item, previousChoice, request.preferredSubtitleLanguage)

        // Where the viewer asked to start — the beginning, for "play from the
        // start" — or else where they stopped. The player is told the same
        // place the session starts from; it used to be told the stored one
        // whatever was asked for, so "from the start" resumed anyway.
        val startAt = request.startPositionMs ?: userData.positionMs
        val session = context.playback.start(
            item = item,
            player = request.player,
            deviceName = request.deviceName,
            startPositionMs = startAt,
            audioStreamIndex = audio,
            subtitleStreamIndex = subtitle
        )

        // The storage link is handed over for anything that can use it, but the
        // in-app player is not one of them: ExoPlayer following the storage's
        // 302 gets a 502 from the CDN, while the very same link fetched from
        // here returns 206 a second later. So it reads through the pipe, which
        // can also re-resolve the link when it expires mid-film.
        val direct = if (request.player == PlayerKind.INTERNAL) {
            context.streams.directUrl(mediaPath)
        } else null
        val proxy = request.trackThroughProxy && context.config.trackExternalPlayers

        // Only episodes have a successor; a film has nothing to follow it.
        val next = if (item.kind == ItemKind.EPISODE) {
            context.repository.episodeAfter(item.id)
        } else null
        val previous = if (item.kind == ItemKind.EPISODE) {
            context.repository.episodeBefore(item.id)
        } else null

        PlaybackInfoDto(
            sessionId = session.id,
            item = item.withAssetUrls(links),
            streamUrl = links.stream(item.id, mediaPath.substringAfterLast('/'), session.id, proxy),
            directUrl = direct,
            startPositionMs = startAt,
            audioStreamIndex = audio,
            subtitleStreamIndex = subtitle,
            // A subtitle is a few kilobytes the player fetches once, and the
            // storage hands out links for it as readily as for the video, so it
            // goes straight there. Falling back only when it will not.
            subtitleUrls = item.mediaStreams
                .filter { it.isExternal && it.externalPath != null }
                .associate { stream ->
                    val subtitleDirect = context.streams.directUrl(stream.externalPath!!)
                    stream.index to (subtitleDirect ?: links.subtitle(item.id, stream.index, session.id))
                },
            container = mediaPath.substringAfterLast('.'),
            runtimeMs = item.runtimeMs,
            // Carried with the session so a player that reaches the end can go
            // straight on. Only for episodes: a film has nothing to follow it.
            nextItemId = next?.id,
            nextItemName = next?.let { it.episodeLabel?.plus(" ")?.plus(it.name) ?: it.name },
            previousItemId = previous?.id
        )
    }

    suspend fun reportProgress(request: PlaybackProgressRequest): Boolean = io {
        context.playback.report(
            request.sessionId, request.positionMs, request.paused,
            request.audioStreamIndex, request.subtitleStreamIndex
        ) != null
    }

    suspend fun stopPlayback(request: PlaybackStopRequest): Unit = io {
        context.playback.stop(request.sessionId, request.positionMs.takeIf { it >= 0 })
        // Stopping already tells the pipe, and so does an idle timeout. This is
        // here for the session the tracker no longer holds — it has been retired
        // under us — and is harmless for one that never used a pipe.
        context.pipe.release(request.sessionId)
    }

    /**
     * Pushes the watch state up as soon as something stops playing.
     *
     * The upload was otherwise left entirely to a timer inside this process:
     * every sixty seconds, and only if ten minutes had passed since the last
     * one. Swiping the app away after an episode — which is what phones invite
     * you to do — meant the other device saw a position up to ten minutes
     * stale, on the one feature the whole design exists for.
     */
    suspend fun syncAfterPlayback() = io {
        if (context.config.sync.enabled) runCatching { context.sync.upload(automatic = true) }
        Unit
    }

    suspend fun sessions(): List<SessionStateDto> = io { context.playback.activeSessions() }

    /** Keeps a session from being retired while its player is merely paused. */
    suspend fun keepSessionAlive(sessionId: String) = io { context.playback.keepAlive(sessionId) }

    /** Whether anything is playing, so a window knows not to close silently. */
    suspend fun hasActiveSessions(): Boolean = io { context.playback.activeSessions().isNotEmpty() }

    // ------------------------------------------------------------ sync

    suspend fun syncSettings(result: SyncResultDto? = null) = io {
        SyncSettingsDto(
            enabled = context.config.sync.enabled,
            remotePath = context.config.sync.remotePath,
            minIntervalMinutes = context.config.sync.minIntervalMinutes,
            lastUploadAt = context.config.sync.lastUploadAt,
            lastPullAt = context.config.sync.lastPullAt,
            lastError = result?.takeIf { !it.ok }?.message ?: context.config.sync.lastError,
            writable = context.sync.storageWritable,
            metadata = context.config.sync.metadata,
            lastMetadataAt = context.config.sync.lastMetadataAt,
            metadataError = context.config.sync.metadataError
        )
    }

    /**
     * Turning it on has to prove the storage takes writes, so it runs a real
     * upload; turning it off is unconditional.
     */
    suspend fun updateSyncSettings(incoming: SyncSettingsDto): SyncSettingsDto = io {
        val previousPath = context.config.sync.remotePath
        context.updateConfig { current ->
            current.copy(
                sync = current.sync.copy(
                    remotePath = incoming.remotePath.ifBlank { current.sync.remotePath },
                    minIntervalMinutes = incoming.minIntervalMinutes.coerceIn(1, 24 * 60),
                    metadata = incoming.metadata,
                    // A log that is switched off has nothing left to complain about.
                    metadataError = current.sync.metadataError.takeIf { incoming.metadata }
                )
            )
        }
        if (context.config.sync.remotePath != previousPath) context.sync.metadata.restart()
        val result = when {
            incoming.enabled && !context.config.sync.enabled -> context.sync.enable()
            !incoming.enabled -> {
                context.sync.disable()
                null
            }

            else -> null
        }
        context.sync.metadata.schedule()
        syncSettings(result)
    }

    suspend fun syncUpload(): SyncResultDto = io { withMetadata(context.sync.upload()) }

    suspend fun syncPull(): SyncResultDto = io { withMetadata(context.sync.pull()) }

    /** Pressed by hand, so the scraped rows move now rather than on the timer. */
    private fun withMetadata(result: SyncResultDto): SyncResultDto {
        if (!result.ok) return result
        val moved = runCatching { context.sync.metadata.cycle(force = true) }.getOrElse { return result }
        if (moved.sent == 0 && moved.received == 0) return result
        return result.copy(
            message = "${result.message}；刮削数据发出 ${moved.sent} 条、收到 ${moved.received} 条",
            metadata = moved.received
        )
    }

    /** The listener runs on a background thread each time rows from another device land. */
    suspend fun onMetadataChanged(listener: () -> Unit) = io {
        context.sync.metadata.onChanged = listener
    }

    /** Launch in the app's background scope; refresh visible data when it completes. */
    suspend fun syncOnStartup(): SyncResultDto? = io { context.sync.pullOnStartup() }

    // ------------------------------------------------------------ backup

    /**
     * The one method that does not move itself off the caller's thread: the
     * sequence is lazy, so the reads happen wherever it is consumed. Consume it
     * on [Dispatchers.IO].
     */
    fun backupChunks(options: BackupOptions): Sequence<String> = backupChunks(context, options)

    suspend fun importBackup(backup: BackupFileDto): BackupSummaryDto =
        io { runCatching { applyBackup(context, backup) }.getOrElse { invalid("导入失败", it.message) } }

    /** Where the artwork for an item is cached, downloading it the first time. */
    suspend fun imageFile(itemId: String, type: String): java.nio.file.Path? = io {
        val item = context.repository.item(itemId) ?: return@io null
        val remote = when (type) {
            "primary" -> item.posterUrl
            "backdrop" -> item.backdropUrl
            "logo" -> item.logoUrl
            else -> null
        } ?: return@io null
        context.images.get(remote)?.file
    }

    /**
     * A provider's image — a search candidate's poster — fetched into the same
     * cache as everything else, so the picker can show what it is offering.
     */
    suspend fun remoteImage(url: String): java.nio.file.Path? = io { context.images.get(url)?.file }

    /** How much disk the artwork cache is holding. */
    suspend fun imageCacheBytes(): Long = io { context.images.sizeBytes() }

    /**
     * Empties the artwork cache. Nothing is lost — every image is re-fetched on
     * demand — and until now the directory only ever grew, with no way to see
     * its size or clear it; on Android it sits under `filesDir`, out of reach
     * of the system's own "clear cache".
     */
    suspend fun clearImageCache() = io { context.images.clear() }

    // ------------------------------------------------------------ offline

    /**
     * Keeps a copy of an item on this device.
     *
     * Everything else in the app is a window onto the share, so away from the
     * network there was nothing to watch at all. Once a copy is here, every
     * reader finds it — both players and the local pipe go through the same
     * byte source — so playback, seeking and progress work exactly as before,
     * without a request leaving the device.
     */
    suspend fun downloadItem(id: String) = io {
        context.repository.item(id) ?: notFound("条目不存在")
        context.offline.start(id)
    }

    /** Stops a download in flight and drops what arrived. */
    suspend fun cancelDownload(id: String) = io { context.offline.cancel(id) }

    /** Stops everything queued or in flight. Returns how many that was. */
    suspend fun cancelAllDownloads(): Int = io { context.offline.cancelAll() }

    /** Forgets a copy and deletes its bytes. */
    suspend fun removeDownload(id: String) = io { context.offline.remove(id) }

    /**
     * Puts back on the queue whatever a previous run of this process left
     * there. The queue lives in memory; the rows do not, so without this a
     * download interrupted by the app closing showed as running forever and
     * never moved again. Returns how many were resumed.
     */
    suspend fun resumeDownloads(): Int = io { context.offline.resumePending() }

    suspend fun downloads(): List<DownloadDto> = io { context.offline.all() }

    suspend fun downloadedBytes(): Long = io { context.offline.usedBytes() }

    suspend fun offlineSettings(): OfflineSettingsDto = io { offlineSettingsNow() }

    /**
     * Moves future downloads to [path], or back to the default for null. The
     * directory is written to before it is accepted. Copies already made stay
     * where they are — every row remembers its own file — so nothing has to
     * be moved and nothing stops playing.
     */
    suspend fun setOfflineDirectory(path: String?): OfflineSettingsDto = io {
        val chosen = path?.trim().orEmpty()
        if (chosen.isNotEmpty()) {
            runCatching { context.offline.checkWritable(java.nio.file.Paths.get(chosen)) }
                .getOrElse { invalid("这个目录不能写入", it.message) }
        }
        context.updateConfig { it.copy(offlineDirectory = chosen) }
        offlineSettingsNow()
    }

    private fun offlineSettingsNow() = OfflineSettingsDto(
        directory = context.config.offlineDirectory,
        defaultDirectory = context.offline.defaultDirectory().toString(),
        effectiveDirectory = context.offline.directory().toString(),
        usedBytes = context.offline.usedBytes(),
        freeBytes = context.offline.freeBytes()
    )

    // ------------------------------------------------------------ artwork

    /** Rewrites the provider's artwork URL to an address the caller can fetch. */
    private fun MediaItemDto.withAssetUrls(links: AssetLinks): MediaItemDto = copy(
        posterUrl = posterUrl?.let { links.image(id, "primary", it) },
        backdropUrl = backdropUrl?.let { links.image(id, "backdrop", it) },
        logoUrl = logoUrl?.let { links.image(id, "logo", it) }
    )
}

/** Which subtitle starts on when the user has not chosen one for this item. */
internal fun pickDefaultSubtitle(item: MediaItemDto): Int? {
    val subtitles = item.mediaStreams.filter { it.type == StreamType.SUBTITLE }
    if (subtitles.isEmpty()) return null
    return subtitles.firstOrNull { it.isDefault }?.index
        ?: subtitles.firstOrNull { it.language?.startsWith("zh") == true }?.index
        ?: subtitles.first().index
}

/** Scraper credentials, with the language of the library the item belongs to. */
internal fun ServerContext.scraperConfigFor(item: MediaItemDto) =
    config.scraper.copy(
        language = repository.library(item.libraryId)?.language?.ifBlank { null }
            ?: config.scraper.language
    )

internal fun ServerContext.providerOrderFor(item: MediaItemDto): List<MetadataProvider> {
    val library = repository.library(item.libraryId) ?: return emptyList()
    return library.providerOrder.ifEmpty { metadata.defaultOrder(library.kind) }
}

internal fun DavEntry.toDto() = WebDavEntryDto(
    name = name,
    path = path,
    isDirectory = isDirectory,
    sizeBytes = size,
    lastModified = lastModified
)

internal fun com.daview.server.config.AppConfig.toSettingsDto(version: String) = ServerSettingsDto(
    storage = StorageSettingsDto(
        url = storage.url,
        username = storage.username,
        password = "",
        passwordSet = storage.password.isNotBlank()
    ),
    scraper = ScraperSettingsDto(
        tmdbApiKey = "",
        tmdbApiKeySet = scraper.tmdbApiKey.isNotBlank(),
        tvdbApiKey = "",
        tvdbApiKeySet = scraper.tvdbApiKey.isNotBlank(),
        bangumiToken = "",
        bangumiTokenSet = scraper.bangumiToken.isNotBlank(),
        language = scraper.language,
        tmdbImageBase = scraper.tmdbImageBase
    ),
    serverName = serverName,
    version = version
)
