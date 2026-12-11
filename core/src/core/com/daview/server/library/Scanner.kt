package com.daview.server.library

import com.daview.server.db.ItemRecord
import com.daview.server.db.Repository
import com.daview.server.db.ScannedRow
import com.daview.server.media.ImageCache
import com.daview.server.storage.DavEntry
import com.daview.server.storage.DirectoryLister
import com.daview.shared.model.ItemKind
import com.daview.shared.model.LibraryDto
import com.daview.shared.model.MediaItemDto
import com.daview.shared.model.MediaStreamDto
import com.daview.shared.model.StreamType
import org.slf4j.LoggerFactory
import java.security.MessageDigest

private fun DavEntry.isLibraryVideo() = !isDirectory && NameParser.isVideoFile(name) && !NameParser.isJunkFile(name)
private fun DavEntry.isSubtitleFile() = !isDirectory && NameParser.isSubtitleFile(name)

// Require a full path component: a root named Show must not claim Show 2.
private fun DavEntry.containsPath(candidate: String) = candidate.startsWith(path) &&
    (candidate.length == path.length || candidate[path.length] == '/')

/**
 * Walks a WebDAV subtree and turns it into library items.
 *
 * The traversal is deliberately conservative: names are parsed, nothing is
 * written back to the share (the reference share is read-only anyway), and
 * anything that cannot be understood is skipped rather than guessed at.
 *
 * A scan goes one level at a time — see [Walk] — so what is new is found,
 * written and handed over for scraping before the folders that were already
 * known are checked for new episodes.
 */
class Scanner(
    private val dav: DirectoryLister,
    private val repository: Repository,
    private val checkFileDates: Boolean = false
) {
    private val log = LoggerFactory.getLogger(Scanner::class.java)

    /** Season zero is the specials folder, in this layout and in Emby's. */
    private val SPECIALS_SEASON = 0

    fun interface ProgressSink {
        fun report(phase: String, current: Int, total: Int, message: String)
    }

    /** What a walk changed, once it is over. */
    data class Result(
        /** Items in the library after the walk. */
        val itemCount: Int,
        /** Films and shows the library had never seen, wherever they turned up. */
        val newTitles: Int,
        /** Episodes that appeared under shows the library already had. */
        val newEpisodes: Int,
        val removed: Int,
        val warnings: List<String>,
        val modifiedFiles: Int,
        /** Startup probes only these paths' items; null keeps the usual unprobed backlog. */
        val probeIds: Set<String>?
    )

    /** What checking the folders the library already knew turned up. */
    data class Changes(
        /** Films and shows found inside folders that already existed — a new film in a collection, say. */
        val newTitleIds: List<String>,
        /** Shows with new (or, on startup, replaced) episode files. */
        val seriesToRefresh: Set<String>,
        /** Existing films whose files changed, not new titles. */
        val modifiedMovieIds: Set<String>
    )

    private data class FolderChanges(val added: List<ItemRecord> = emptyList(), val modified: List<ItemRecord> = emptyList())

    /** Lists the library's root and works out what is new, what is known and what is gone. */
    fun begin(library: LibraryDto, progress: ProgressSink): Walk = Walk(library, progress)

    /**
     * One pass over a library, taken in levels.
     *
     * Everything used to be read first and written once at the end, which put
     * a new show's poster minutes away: the whole share had to be walked and
     * every unmatched entry retried before the scraper got to it. Now the root
     * listing is split into folders the library has never seen and folders it
     * has. [scanNew] reads and writes the former one folder at a time, so the
     * caller can scrape them straight away; [scanExisting] then reads the
     * latter for new seasons and episodes; [finish] removes what is no longer
     * listed anywhere.
     *
     * Rows are compared per folder rather than library-wide, which is also
     * what stops one failed round trip from emptying a folder: a listing that
     * throws leaves the rows under it exactly as they were.
     */
    inner class Walk internal constructor(
        private val library: LibraryDto,
        private val progress: ProgressSink
    ) {
        private val startedAt = System.currentTimeMillis()
        private var lastStamp = 0L
        private val warnings = mutableListOf<String>()

        /** The root's folders and loose videos, in listing order. */
        private val roots: List<DavEntry>
        private val looseSubtitles: List<DavEntry>

        /** Rows the library already has, grouped by the root entry they sit under. */
        private val known: Map<String, List<ScannedRow>>

        /** Rows under nothing that is listed any more. */
        private val orphans: List<ScannedRow>

        /** Ids written or deliberately kept during this walk. */
        private val seen = HashSet<String>()

        /** New rows another device had already scraped; see [process]. */
        private val filled = HashSet<String>()
        private val probeIds = if (checkFileDates) LinkedHashSet<String>() else null
        private var newTitles = 0
        private var newEpisodes = 0
        private var modifiedFiles = 0
        private var removed = 0
        private var finished = false

        init {
            progress.report("listing", 0, 1, "读取 ${library.path}")
            val entries = dav.list(library.path)
            val folders = entries.filter {
                it.isDirectory &&
                    !NameParser.isExtrasFolder(it.name) &&
                    // A NAS puts @eaDir beside every folder and a #recycle at the
                    // share root; each was being read as a title and scraped.
                    !NameParser.isSystemFolder(it.name)
            }
            val looseVideos = entries.filter(DavEntry::isLibraryVideo)
            looseSubtitles = entries.filter(DavEntry::isSubtitleFile)
            roots = folders + looseVideos

            val rows = repository.scannedRows(library.id)
            val grouped = HashMap<String, MutableList<ScannedRow>>()
            val lost = ArrayList<ScannedRow>()
            rows.forEach { row ->
                val root = row.path?.let { path ->
                    roots.firstOrNull { it.containsPath(path) }
                }
                if (root == null) lost += row else grouped.getOrPut(root.path) { ArrayList() } += row
            }
            known = grouped
            orphans = lost
        }

        /**
         * Level one: folders and files the library has never seen. Each one is
         * written as soon as it has been read.
         *
         * @return ids of the films and shows found, for scraping.
         */
        fun scanNew(): List<String> {
            val fresh = roots.filter { it.path !in known }
            val ids = ArrayList<String>()
            fresh.forEachIndexed { index, root ->
                progress.report("scanning", index + 1, fresh.size, root.name)
                val titles = process(root, before = null).added.filter { it.dto.kind.isTitle }
                newTitles += titles.size
                titles.mapTo(ids) { it.dto.id }
            }
            return ids
        }

        /** Level two: folders the library already knew, read again for what changed inside them. */
        fun scanExisting(): Changes {
            val familiar = roots.filter { it.path in known }
            val titles = ArrayList<String>()
            val series = LinkedHashSet<String>()
            val modifiedMovies = LinkedHashSet<String>()
            familiar.forEachIndexed { index, root ->
                progress.report("checking", index + 1, familiar.size, root.name)
                val changes = process(root, known.getValue(root.path))
                changes.added.forEach { record ->
                    when {
                        record.dto.kind.isTitle -> {
                            newTitles++
                            titles += record.dto.id
                        }
                        record.dto.kind == ItemKind.EPISODE -> {
                            newEpisodes++
                            if (record.dto.id !in filled) record.dto.seriesId?.let { series += it }
                        }
                    }
                }
                modifiedFiles += changes.modified.size
                changes.modified.forEach { record ->
                    if (record.dto.id !in filled) {
                        if (record.dto.kind == ItemKind.MOVIE) modifiedMovies += record.dto.id
                        else record.dto.seriesId?.let { series += it }
                    }
                }
            }
            return Changes(titles, series, modifiedMovies)
        }

        /** Removes what is no longer listed, stamps the library and returns the tally. */
        fun finish(): Result {
            check(!finished) { "这次扫描已经结束" }
            finished = true
            if (roots.isEmpty() && orphans.isNotEmpty()) {
                // A share that answers with nothing is far more often a gateway
                // having a bad moment than a library that was really emptied.
                // Removing every item over it would also throw away the dates
                // they were added on, so they stay until a listing says otherwise.
                log.warn("库 {} 的根目录列出来是空的，保留现有条目", library.name)
                warnings += "根目录列出来是空的，已保留现有条目"
            } else if (orphans.isNotEmpty()) {
                repository.deleteItems(orphans.map { it.id })
                removed += orphans.size
            }
            repository.markScanned(library.id, startedAt)
            // Everything on the share has now been read, so a row still waiting
            // from before this walk began has nothing to wait for.
            if (roots.isNotEmpty() && warnings.isEmpty()) repository.pruneHeldMetadata(library.id, startedAt)

            // The catalogue may just have changed size by orders of magnitude.
            // Leaving the planner on the statistics it had before the scan is
            // what makes a freshly filled library feel slower than one that has
            // been reopened.
            repository.refreshStatistics()
            return Result(seen.size, newTitles, newEpisodes, removed, warnings, modifiedFiles, probeIds)
        }

        /**
         * Reads one root entry, writes what it holds and removes what was
         * under it before but is not any more.
         *
         * Directory timestamps do not cover descendants; even on startup a
         * complete listing is needed before deciding what to keep or remove.
         */
        private fun process(root: DavEntry, before: List<ScannedRow>?): FolderChanges {
            val records = try {
                recordsFor(root)
            } catch (t: Throwable) {
                log.warn("扫描 {} 失败", root.path, t)
                warnings += "${root.name}: ${t.message}"
                // Child listings must propagate failures here too. No part of
                // this root is written until its complete tree has been read;
                // an incomplete result cannot safely drive the deletion diff.
                before?.forEach { seen += it.id }
                return FolderChanges()
            }
            val previous = before.orEmpty().associateBy { it.id }
            val produced = records.mapTo(HashSet()) { it.dto.id }
            val added = ArrayList<ItemRecord>()
            val modified = ArrayList<ItemRecord>()
            val writes = ArrayList<ItemRecord>()
            for (record in records) {
                val old = previous[record.dto.id]
                if (old == null) {
                    added += record
                    writes += record
                    if (record.dto.isPlayable) probeIds?.add(record.dto.id)
                    continue
                }
                val replaced = record.dto.isPlayable && fileChanged(record, old)
                if (checkFileDates && replaced) {
                    modified += record
                    probeIds?.add(record.dto.id)
                }
                val prepared = if (replaced) record else keepFileInfo(record, old)
                if (!checkFileDates || !sameListing(prepared, old)) writes += prepared
            }
            if (writes.isNotEmpty()) {
                repository.upsertScannedItems(writes)
                // Another device may already have scraped a newly created row.
                filled += repository.applyHeldMetadata(writes.map { it.dto.id })
                // These writes used on-disk parentage, not the user's merges.
                repository.reapplyMerges()
            }

            seen += produced
            val stale = previous.keys - produced
            if (stale.isNotEmpty()) {
                repository.deleteItems(stale)
                removed += stale.size
            }
            return FolderChanges(added, modified)
        }

        private fun recordsFor(root: DavEntry): List<ItemRecord> {
            val now = stamp()
            return when {
                !root.isDirectory -> listOf(movieFromFile(library, root, looseSubtitles, parentId = null, now = now))
                library.kind.isSeriesLike -> scanSeriesFolder(library, root, now)
                else -> scanMovieFolder(library, root, now)
            }
        }

        /**
         * The `date_created` of everything one folder yields: when the walk
         * reached it, and strictly later than the folder before.
         *
         * One stamp for the whole walk left everything a scan found tied, and
         * 「最近添加」 then fell back on the id — a hash — to order a scan's
         * additions among themselves, and to pick which episode stood for a
         * show. Now what was found later comes first, and within a folder the
         * episode numbers decide.
         */
        private fun stamp(): Long {
            lastStamp = maxOf(System.currentTimeMillis(), lastStamp + 1)
            return lastStamp
        }

        /** Keep probe results and known DAV properties when a listing merely omits a value. */
        private fun keepFileInfo(record: ItemRecord, old: ScannedRow): ItemRecord {
            if (!record.dto.isPlayable) return record
            val tracks = if (old.probedAt == null) record.dto.mediaStreams
                else old.mediaStreams.filterNot { it.isExternal } + record.dto.mediaStreams
            return record.copy(
                dto = record.dto.copy(mediaStreams = tracks, sizeBytes = record.dto.sizeBytes ?: old.sizeBytes),
                probedAt = old.probedAt,
                etag = record.etag ?: old.etag,
                fileModifiedAt = record.fileModifiedAt ?: old.fileModifiedAt
            )
        }

        // Compare versions of this path, not the share's clock to the device's
        // last scan. Learning a missing property is not itself a replacement.
        private fun fileChanged(record: ItemRecord, old: ScannedRow): Boolean {
            fun differs(previous: Any?, current: Any?) = previous != null && current != null && previous != current
            return differs(old.fileModifiedAt, record.fileModifiedAt) || differs(old.etag, record.etag) ||
                differs(old.sizeBytes, record.dto.sizeBytes)
        }

        /** A sidecar or different parent still needs writing even when the video is unchanged. */
        private fun sameListing(record: ItemRecord, old: ScannedRow): Boolean = with(record.dto) {
            kind == old.kind && parentId == old.parentId && seriesId == old.seriesId &&
                indexNumber == old.indexNumber && parentIndexNumber == old.parentIndexNumber &&
                sizeBytes == old.sizeBytes && record.etag == old.etag && record.fileModifiedAt == old.fileModifiedAt &&
                mediaStreams == old.mediaStreams &&
                (old.scrapedAt != null || (name == old.name && posterUrl == old.posterUrl && backdropUrl == old.backdropUrl))
        }
    }

    private val ItemKind.isTitle: Boolean get() = this == ItemKind.MOVIE || this == ItemKind.SERIES

    // ------------------------------------------------------------ movies

    private fun scanMovieFolder(library: LibraryDto, folder: DavEntry, now: Long): List<ItemRecord> {
        val children = dav.list(folder.path)
        val videos = children.filter(DavEntry::isLibraryVideo)
        val subtitles = children.filter(DavEntry::isSubtitleFile)
        val nestedSubs = nestedSubtitles(children)
        val artwork = localArtwork(children)

        if (videos.isEmpty()) {
            // A folder of folders, e.g. a collection directory.
            return children
                .filter {
                    it.isDirectory &&
                        !NameParser.isExtrasFolder(it.name) &&
                        !NameParser.isSystemFolder(it.name)
                }
                .flatMap { scanMovieFolder(library, it, now) }
        }

        // Every film in the folder, not only the largest file. Keeping one
        // meant a category directory of loose films — `/电影/漫威系列/*.mkv` —
        // contributed exactly one entry and the rest did not exist anywhere in
        // the app, and a two-part film lost its second half.
        val info = NameParser.parseTitle(folder.name)
        val main = videos.maxBy { it.size ?: 0 }
        return videos.map { video ->
            movieFromFile(
                library,
                video,
                subtitlesFor(video, subtitles, nestedSubs, soleVideo = videos.size == 1),
                parentId = null,
                now = now,
                // Only the main feature takes the folder's title; the others
                // keep their own file names so two entries are tellable apart.
                override = info.takeIf { video.path == main.path },
                artwork = artwork
            )
        }
    }

    /** Poster and backdrop sitting next to the video, if whoever built the folder put them there. */
    private fun localArtwork(children: List<DavEntry>): LocalArtwork {
        val images = children.filter { !it.isDirectory }
        return LocalArtwork(
            poster = images.firstOrNull { NameParser.isPosterImage(it.name) }?.path,
            backdrop = images.firstOrNull { NameParser.isBackdropImage(it.name) }?.path
        )
    }

    /**
     * Artwork found on the share.
     *
     * Worth having because the scrapers need an API key the user has to go and
     * apply for, and without one every tile is a grey placeholder — while the
     * folder very often already holds the picture, put there by whatever built
     * the library before this one.
     */
    data class LocalArtwork(val poster: String? = null, val backdrop: String? = null)

    private fun movieFromFile(
        library: LibraryDto,
        video: DavEntry,
        subtitles: List<DavEntry>,
        parentId: String?,
        now: Long,
        override: NameParser.TitleInfo? = null,
        artwork: LocalArtwork = LocalArtwork()
    ): ItemRecord {
        val info = override ?: NameParser.parseTitle(video.name.substringBeforeLast('.'))
        val id = itemId(library.id, video.path)
        return ItemRecord(
            dto = MediaItemDto(
                id = id,
                libraryId = library.id,
                kind = ItemKind.MOVIE,
                parentId = parentId,
                name = info.title,
                sortName = NameParser.sortName(info.title),
                year = info.year,
                providerIds = info.providerIds,
                path = video.path,
                sizeBytes = video.size,
                // A poster the folder already carries. It is only ever a
                // starting point: a scrape overwrites it, and the upsert leaves
                // scraped rows alone.
                posterUrl = artwork.poster?.let { "${ImageCache.STORAGE_SCHEME}$it" },
                backdropUrl = artwork.backdrop?.let { "${ImageCache.STORAGE_SCHEME}$it" },
                mediaStreams = externalSubtitleStreams(subtitles)
            ),
            dateCreated = now,
            dateModified = now,
            etag = video.etag,
            fileModifiedAt = video.modifiedAtMillis
        )
    }

    // ------------------------------------------------------------ series

    private fun scanSeriesFolder(library: LibraryDto, folder: DavEntry, now: Long): List<ItemRecord> {
        val info = NameParser.parseTitle(folder.name)
        val seriesId = itemId(library.id, folder.path)
        val out = mutableListOf<ItemRecord>()
        // One listing serves both the artwork and the seasons; it used to be
        // asked for twice, which doubled the round trips of the whole walk.
        val children = dav.list(folder.path)
        val artwork = localArtwork(children)

        out += ItemRecord(
            dto = MediaItemDto(
                id = seriesId,
                libraryId = library.id,
                kind = ItemKind.SERIES,
                name = info.title,
                sortName = NameParser.sortName(info.title),
                year = info.year,
                providerIds = info.providerIds,
                path = folder.path,
                posterUrl = artwork.poster?.let { "${ImageCache.STORAGE_SCHEME}$it" },
                backdropUrl = artwork.backdrop?.let { "${ImageCache.STORAGE_SCHEME}$it" }
            ),
            dateCreated = now,
            dateModified = now,
            etag = folder.etag
        )

        val seasonFolders = children.filter { it.isDirectory && NameParser.parseSeasonFolder(it.name) != null }
        val otherFolders = children.filter {
            it.isDirectory && NameParser.parseSeasonFolder(it.name) == null && !NameParser.isExtrasFolder(it.name)
        }
        val looseVideos = children.filter(DavEntry::isLibraryVideo)
        val looseSubtitles = children.filter(DavEntry::isSubtitleFile)

        // Anything that is not the season's own episodes: a `SPs`, `Extras` or
        // `CDs` folder sitting inside it. Collected here rather than scanned in
        // place because they all belong to one specials season, not to the
        // season they happen to live under.
        val extraFolders = mutableListOf<DavEntry>()
        var specialsSeasonId: String? = null
        var specialsEpisodes = 0

        seasonFolders.forEach { seasonFolder ->
            val number = NameParser.parseSeasonFolder(seasonFolder.name) ?: 1
            val scanned = seasonWithEpisodes(library, seriesId, info.title, seasonFolder, number, now)
            out += scanned.records
            extraFolders += scanned.subFolders
            if (number == SPECIALS_SEASON) {
                // A real `Season 00` already is the specials season; the extras
                // join it instead of a second one appearing beside it.
                specialsSeasonId = itemId(library.id, seasonFolder.path)
                specialsEpisodes = scanned.records.count { it.dto.kind == ItemKind.EPISODE }
            }
        }

        if (looseVideos.isNotEmpty()) {
            out += episodesInPlace(
                library = library,
                seriesId = seriesId,
                seriesName = info.title,
                container = folder,
                videos = looseVideos,
                subtitles = looseSubtitles,
                now = now
            )
        }

        // At the series level these were filtered out of `otherFolders` as noise,
        // which is right for building seasons and wrong for finding specials.
        extraFolders += children.filter { it.isDirectory && NameParser.isExtrasFolder(it.name) }
        out += specialsFrom(
            library = library,
            seriesId = seriesId,
            seriesName = info.title,
            seriesFolder = folder,
            folders = extraFolders,
            existingSeasonId = specialsSeasonId,
            indexOffset = specialsEpisodes,
            now = now
        )

        // A nested `Title (Year)` folder inside a series usually holds a film
        // spin-off (`iPartment (2009)/iPartment The Movie (2018)`). Treat it as a
        // movie attached to the series rather than mangling it into a season.
        otherFolders.forEach { nested ->
            val nestedChildren = dav.list(nested.path)
            val nestedVideos = nestedChildren.filter(DavEntry::isLibraryVideo)
            val nestedSubs = nestedChildren.filter(DavEntry::isSubtitleFile)
            if (nestedVideos.isEmpty()) return@forEach

            val looksEpisodic = nestedVideos.any { NameParser.parseEpisode(it.name, null)?.season != null }
            if (looksEpisodic) {
                out += seasonWithEpisodes(library, seriesId, info.title, nested, 1, now).records
            } else {
                val main = nestedVideos.maxBy { it.size ?: 0 }
                out += movieFromFile(
                    library, main, nestedSubs, parentId = seriesId, now = now,
                    override = NameParser.parseTitle(nested.name)
                )
            }
        }

        return out
    }

    private fun seasonWithEpisodes(
        library: LibraryDto,
        seriesId: String,
        seriesName: String,
        folder: DavEntry,
        seasonNumber: Int,
        now: Long
    ): ScannedSeason {
        val seasonId = itemId(library.id, folder.path)
        val out = mutableListOf<ItemRecord>()
        out += ItemRecord(
            dto = MediaItemDto(
                id = seasonId,
                libraryId = library.id,
                kind = ItemKind.SEASON,
                parentId = seriesId,
                seriesId = seriesId,
                seriesName = seriesName,
                name = if (seasonNumber == 0) "特别篇" else "第 $seasonNumber 季",
                sortName = seasonNumber.toString().padStart(4, '0'),
                indexNumber = seasonNumber,
                path = folder.path
            ),
            dateCreated = now,
            dateModified = now,
            etag = folder.etag
        )

        val children = dav.list(folder.path)
        val videos = children.filter(DavEntry::isLibraryVideo)
        // Beside the episodes, and inside any Subs / 字幕 folder next to them:
        // a release that files its subtitles that way read as having none.
        val subtitles = children.filter(DavEntry::isSubtitleFile) +
            nestedSubtitles(children)

        out += videos.mapIndexed { position, video ->
            episodeRecord(library, seriesId, seriesName, seasonId, seasonNumber, video, subtitles, position, now)
        }
        return ScannedSeason(out, children.filter { it.isDirectory })
    }

    /**
     * What one season folder produced, plus the directories inside it.
     *
     * The caller needs those directories because what is in them — menus, PVs,
     * creditless openings, a soundtrack — is not part of the season's run, and
     * listing the folder a second time to find them would double the traversal
     * of a share where every listing is a network round trip.
     */
    private data class ScannedSeason(
        val records: List<ItemRecord>,
        val subFolders: List<DavEntry>
    )

    /**
     * Everything under a series that is not an episode of a season, gathered
     * into that series' specials season.
     *
     * They go to season zero rather than inline, so the run someone is actually
     * watching stays a clean list and the extras sit in their own tab. Nothing
     * filters by folder name: what is worth having is decided by the file, and
     * [NameParser.isVideoFile] already rejects the FLAC albums that make up most
     * of a `CDs` directory.
     */
    private fun specialsFrom(
        library: LibraryDto,
        seriesId: String,
        seriesName: String,
        seriesFolder: DavEntry,
        folders: List<DavEntry>,
        existingSeasonId: String?,
        indexOffset: Int,
        now: Long
    ): List<ItemRecord> {
        if (folders.isEmpty()) return emptyList()

        val found = mutableListOf<Pair<DavEntry, List<DavEntry>>>()
        folders.distinctBy { it.path }.forEach { folder ->
            val entries = dav.list(folder.path)
            val subtitles = entries.filter(DavEntry::isSubtitleFile)
            entries.filter(DavEntry::isLibraryVideo).forEach { found += it to subtitles }
        }
        if (found.isEmpty()) return emptyList()

        val out = mutableListOf<ItemRecord>()
        val seasonId = existingSeasonId ?: itemId(library.id, seriesFolder.path + "#specials")
        if (existingSeasonId == null) {
            out += ItemRecord(
                dto = MediaItemDto(
                    id = seasonId,
                    libraryId = library.id,
                    kind = ItemKind.SEASON,
                    parentId = seriesId,
                    seriesId = seriesId,
                    seriesName = seriesName,
                    name = "特别篇",
                    sortName = SPECIALS_SEASON.toString().padStart(4, '0'),
                    indexNumber = SPECIALS_SEASON,
                    path = seriesFolder.path
                ),
                dateCreated = now,
                dateModified = now
            )
        }
        out += found.mapIndexed { position, (video, subtitles) ->
            episodeRecord(
                library, seriesId, seriesName, seasonId, SPECIALS_SEASON,
                video, subtitles, indexOffset + position, now
            )
        }
        return out
    }

    /** Episodes that live directly in the series folder, with no season directory. */
    private fun episodesInPlace(
        library: LibraryDto,
        seriesId: String,
        seriesName: String,
        container: DavEntry,
        videos: List<DavEntry>,
        subtitles: List<DavEntry>,
        now: Long
    ): List<ItemRecord> {
        val seasonNumber = 1
        val seasonId = itemId(library.id, container.path + "#season$seasonNumber")
        val out = mutableListOf<ItemRecord>()
        out += ItemRecord(
            dto = MediaItemDto(
                id = seasonId,
                libraryId = library.id,
                kind = ItemKind.SEASON,
                parentId = seriesId,
                seriesId = seriesId,
                seriesName = seriesName,
                name = "第 $seasonNumber 季",
                sortName = seasonNumber.toString().padStart(4, '0'),
                indexNumber = seasonNumber,
                path = container.path
            ),
            dateCreated = now,
            dateModified = now
        )
        out += videos.mapIndexed { position, video ->
            episodeRecord(library, seriesId, seriesName, seasonId, seasonNumber, video, subtitles, position, now)
        }
        return out
    }

    private fun episodeRecord(
        library: LibraryDto,
        seriesId: String,
        seriesName: String,
        seasonId: String,
        seasonNumber: Int,
        video: DavEntry,
        subtitles: List<DavEntry>,
        fallbackIndex: Int,
        now: Long
    ): ItemRecord {
        val parsed = NameParser.parseEpisode(video.name, seasonNumber)
        val episodeNumber = parsed?.episode ?: (fallbackIndex + 1)
        // `S01E01-E02` is one file holding two episodes. The parser has always
        // read the second number; nothing read it back, so the list showed
        // 1, 3, 4 and looked as though a file had been missed.
        val endEpisode = parsed?.endEpisode?.takeIf { it > episodeNumber }
        val name = parsed?.title?.takeIf { it.isNotBlank() }
            ?: endEpisode?.let { "第 $episodeNumber-$it 集" }
            ?: "第 $episodeNumber 集"
        return ItemRecord(
            dto = MediaItemDto(
                id = itemId(library.id, video.path),
                libraryId = library.id,
                kind = ItemKind.EPISODE,
                parentId = seasonId,
                seriesId = seriesId,
                seriesName = seriesName,
                name = name,
                sortName = "%04d%04d".format(parsed?.season ?: seasonNumber, episodeNumber),
                indexNumber = episodeNumber,
                parentIndexNumber = parsed?.season ?: seasonNumber,
                path = video.path,
                sizeBytes = video.size,
                mediaStreams = externalSubtitleStreams(
                    subtitlesFor(video, subtitles, emptyList(), soleVideo = false)
                )
            ),
            dateCreated = now,
            dateModified = now,
            etag = video.etag,
            fileModifiedAt = video.modifiedAtMillis
        )
    }

    // ------------------------------------------------------------ subtitles

    /**
     * External subtitle files are matched by base name. Indices start at
     * [EXTERNAL_STREAM_BASE] so they can never clash with the track numbers that
     * [MkvProbe] reports for embedded streams, or the PIDs [TsProbe] does (which
     * numbers its streams itself in a file whose PIDs reach into this range).
     */
    /**
     * The subtitle files that belong to a video: the ones beside it, plus the
     * contents of any `Subs` / `字幕` folder in the same directory.
     *
     * Only files whose name matches the video are taken, except where the
     * directory holds exactly one video — then everything is fair game, which
     * is what rescues the very common case of a folder named after the release
     * group with subtitles whose names carry a language tag the parser has
     * never seen ("简日双语", "CHS&JPN").
     */
    private fun subtitlesFor(
        video: DavEntry,
        siblings: List<DavEntry>,
        nested: List<DavEntry>,
        soleVideo: Boolean
    ): List<DavEntry> {
        val base = video.name.substringBeforeLast('.')
        val all = siblings + nested
        val matched = all.filter { candidate ->
            NameParser.parseSubtitle(candidate.name)
                ?.videoBaseName?.equals(base, ignoreCase = true) == true
        }
        if (matched.isNotEmpty() || !soleVideo) return matched
        return all
    }

    /** Subtitle files inside a `Subs` / `字幕` folder next to the video. */
    private fun nestedSubtitles(children: List<DavEntry>): List<DavEntry> =
        children.filter { it.isDirectory && NameParser.isSubtitleFolder(it.name) }
            .flatMap { folder ->
                dav.list(folder.path)
                    .filter(DavEntry::isSubtitleFile)
            }

    private fun externalSubtitleStreams(candidates: List<DavEntry>): List<MediaStreamDto> {
        var next = EXTERNAL_STREAM_BASE
        return candidates.mapNotNull { candidate ->
            val parsed = NameParser.parseSubtitle(candidate.name) ?: return@mapNotNull null
            MediaStreamDto(
                index = next++,
                type = StreamType.SUBTITLE,
                codec = parsed.extension,
                language = parsed.language,
                title = parsed.title,
                isDefault = parsed.isDefault,
                isForced = parsed.isForced,
                isExternal = true,
                externalPath = candidate.path
            )
        }
    }

    companion object {
        const val EXTERNAL_STREAM_BASE = 1000

        /** Stable, collision-resistant id derived from the library and the path. */
        fun itemId(libraryId: String, path: String): String = digest("$libraryId|$path")

        /**
         * Derived from the path rather than drawn at random, because two devices
         * that scan the same share have to arrive at the same id on their own.
         * Item ids hang off the library id, so a random one would give every
         * device its own set of item ids and the watch state would never line up
         * — and the sync file would carry the same folder twice.
         */
        fun libraryId(path: String): String = digest("library|" + normalisePath(path))

        /** Trailing slashes and case are not part of what a folder *is*. */
        private fun normalisePath(path: String): String =
            "/" + path.trim().trim('/').lowercase()

        private fun digest(value: String): String =
            MessageDigest.getInstance("SHA-1")
                .digest(value.toByteArray(Charsets.UTF_8))
                .toHexString(0, 12)
    }
}
