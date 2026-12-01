package com.daview.server.scraper

import com.daview.server.config.ScraperConfig
import com.daview.server.db.ItemRecord
import com.daview.server.db.Repository
import com.daview.shared.model.ItemKind
import com.daview.shared.model.LibraryDto
import com.daview.shared.model.LibraryKind
import com.daview.shared.model.ManualField
import com.daview.shared.model.MediaItemDto
import com.daview.shared.model.MetadataProvider
import com.daview.shared.model.ScrapeStatus
import com.daview.server.library.NameParser
import org.slf4j.LoggerFactory
import kotlin.math.max

/**
 * Applies scraped metadata on top of what the scanner derived from file names.
 *
 * Provider order is per-library; the first provider that returns a confident
 * match wins, and later providers only fill in fields the winner left empty.
 */
class MetadataService(
    private val repository: Repository,
    /** Overridden in tests; production always uses the real three. */
    private val scrapers: Map<MetadataProvider, MetadataScraper> = mapOf(
        MetadataProvider.TMDB to TmdbScraper(repository),
        MetadataProvider.TVDB to TvdbScraper(repository),
        MetadataProvider.BANGUMI to BangumiScraper(repository)
    )
) {

    private val log = LoggerFactory.getLogger(MetadataService::class.java)

    fun availableProviders(config: ScraperConfig): List<MetadataProvider> =
        scrapers.filterValues { it.isConfigured(config) }.keys.toList()

    fun defaultOrder(kind: LibraryKind): List<MetadataProvider> = when (kind) {
        LibraryKind.ANIME -> listOf(MetadataProvider.BANGUMI, MetadataProvider.TMDB, MetadataProvider.TVDB)
        LibraryKind.MOVIE -> listOf(MetadataProvider.TMDB, MetadataProvider.TVDB)
        // bangumi.tv only indexes anime, so it is deliberately not a fallback
        // for live-action shows: it happily returns same-titled anime instead.
        LibraryKind.SERIES -> listOf(MetadataProvider.TMDB, MetadataProvider.TVDB)
        LibraryKind.OTHER -> listOf(MetadataProvider.TMDB)
    }

    fun interface ProgressSink {
        fun report(current: Int, total: Int, message: String)
    }

    fun enrichLibrary(
        library: LibraryDto,
        config: ScraperConfig,
        force: Boolean,
        progress: ProgressSink
    ): Int = enrichItems(library, config, repository.itemsNeedingScrape(library.id, force), progress)

    /** Scrapes exactly [items], in the order given, with the library's sources. */
    fun enrichItems(
        library: LibraryDto,
        config: ScraperConfig,
        items: List<MediaItemDto>,
        progress: ProgressSink
    ): Int {
        if (items.isEmpty()) return 0
        val order = configuredOrder(library, config)
        if (order.isEmpty()) {
            log.info("库 {} 没有可用的刮削源，跳过", library.name)
            return 0
        }

        var done = 0
        items.forEach { item ->
            done++
            progress.report(done, items.size, item.name)
            runCatching {
                enrichItem(
                    item,
                    order,
                    config.copy(language = library.language.ifBlank { config.language })
                )
            }
                .onFailure { log.warn("刮削 {} 失败: {}", item.name, it.message) }
        }
        return done
    }

    /**
     * Fetches a show's episode list again and lays it over its episodes.
     *
     * For a show that gained episodes on the share: the show itself was
     * scraped long ago, so the pass that scrapes what has no metadata never
     * reaches it, and the new files kept their file names. Asked for fresh,
     * past the response cache, because the provider's list may have grown
     * since the last time.
     *
     * @return false when there is nothing to fetch with — the show never
     *   matched, or no configured source has an id for it.
     */
    fun refreshEpisodes(series: MediaItemDto, library: LibraryDto, config: ScraperConfig): Boolean {
        if (series.kind != ItemKind.SERIES || series.scrapedAt == null || series.providerIds.isEmpty()) return false
        val order = configuredOrder(library, config)
        if (order.isEmpty()) return false
        val localised = config.copy(language = library.language.ifBlank { config.language })
        applyEpisodeMetadata(series, series.providerIds, order, localised, maxAgeMs = 0)
        // What gained episodes may be a whole new season.
        applySeasonMetadata(series, series.providerIds, order, localised, maxAgeMs = 0)
        return true
    }

    private fun configuredOrder(library: LibraryDto, config: ScraperConfig): List<MetadataProvider> =
        library.providerOrder.ifEmpty { defaultOrder(library.kind) }
            .filter { scrapers[it]?.isConfigured(config) == true }

    fun enrichItem(item: MediaItemDto, order: List<MetadataProvider>, config: ScraperConfig): Boolean {
        val kind = if (item.kind == ItemKind.MOVIE) ItemKind.MOVIE else ItemKind.SERIES
        var merged: ScrapedMetadata? = null
        val providerIds = item.providerIds.toMutableMap()

        // The provider the user pinned by hand goes first. The others still run,
        // but only with an id they already have (TMDB hands over a TVDB id, for
        // instance) — never with a search, since a search is exactly what
        // produced the wrong match the user is correcting.
        //
        // The pin table is consulted whenever the row itself carries none: sync
        // brings corrections over from other devices, and one can easily land
        // before this device has ever scanned the item it belongs to.
        val storedPin = if (item.lockedProvider == null) repository.pin(item.id) else null
        // A NONE row is a tombstone: the pin was taken off on purpose, and the
        // row stays so the sync file carries that decision to other devices.
        val pinnedProvider = storedPin?.let { row ->
            MetadataProvider.entries.firstOrNull { it.name == row.provider }
        }?.takeIf { it != MetadataProvider.NONE }
        if (pinnedProvider != null) {
            providerIds[pinnedProvider.name.lowercase()] = storedPin.providerId
        }
        val locked = item.lockedProvider ?: pinnedProvider
        val effectiveOrder =
            if (locked == null) order else listOf(locked) + order.filter { it != locked }

        var status = if (locked != null) ScrapeStatus.MANUAL else ScrapeStatus.MATCHED
        var attempted = false

        for (provider in effectiveOrder) {
            val scraper = scrapers[provider] ?: continue
            if (!scraper.isConfigured(config)) continue
            attempted = true

            val pinnedId = providerIds[provider.name.lowercase()]
            val candidateId = when {
                pinnedId != null -> pinnedId
                locked != null -> null
                // An id from another database beats searching by title:
                // it is an answer somebody already arrived at, and this
                // is what makes a library moved over from Emby keep the
                // matches it came with instead of being re-guessed.
                else -> scraper.fromExternalIds(providerIds, kind, config)
                    ?: bestMatch(item, scraper.search(item.name, item.year, kind, config))?.providerId
            } ?: continue

            val details = scraper.details(candidateId, kind, config) ?: continue
            providerIds[provider.name.lowercase()] = candidateId
            details.extraProviderIds.forEach { (key, value) -> providerIds.putIfAbsent(key, value) }
            merged = merged?.let { mergeInto(it, details) } ?: details

            if (merged.overview != null && merged.posterUrl != null && merged.name.isNotBlank()) break
        }

        // Nothing matched confidently. Rather than leave the item bare -- no
        // title, no artwork, indistinguishable from one that was never scraped
        // -- take the best any source will offer and say so, so the detail page
        // can flag it and the manual identify dialog can correct it.
        if (merged == null && locked == null) {
            for (provider in effectiveOrder) {
                val scraper = scrapers[provider] ?: continue
                if (!scraper.isConfigured(config)) continue
                val candidate = fallbackMatch(item, scraper.search(item.name, item.year, kind, config))
                    ?: continue
                val details = scraper.details(candidate.providerId, kind, config) ?: continue
                providerIds[provider.name.lowercase()] = candidate.providerId
                details.extraProviderIds.forEach { (key, value) -> providerIds.putIfAbsent(key, value) }
                merged = details
                status = ScrapeStatus.FALLBACK
                log.info("{} 没有可靠匹配，退而使用 {} 的《{}》", item.name, provider.name, details.name)
                break
            }
        }

        if (merged == null) {
            // Record that every source was asked and came back empty, so the UI
            // can distinguish this from an item nobody has scraped yet. The
            // scraped_at stamp stays null on purpose: a new API key or a
            // corrected folder name should get another chance on the next scan.
            if (attempted) markStatus(item, ScrapeStatus.UNMATCHED)
            return false
        }
        val metadata = merged
        val now = System.currentTimeMillis()
        val existing = repository.itemRecord(item.id) ?: return false

        // What somebody typed in by hand stays until they hand it back. A full
        // re-scrape used to write straight over it, while the edit dialog
        // promised it would not.
        val manual = item.manualFields.toSet()
        fun <T> keep(field: String, typed: T, scraped: T): T = if (field in manual) typed else scraped
        val name = keep(ManualField.NAME, item.name, metadata.name.ifBlank { item.name })

        val scraped = item.copy(
            name = name,
            originalName = keep(ManualField.ORIGINAL_NAME, item.originalName, metadata.originalName ?: item.originalName),
            sortName = NameParser.sortName(name),
            overview = keep(ManualField.OVERVIEW, item.overview, metadata.overview ?: item.overview),
            year = keep(ManualField.YEAR, item.year, metadata.year ?: item.year),
            premiereDate = metadata.premiereDate ?: item.premiereDate,
            runtimeMs = item.runtimeMs ?: metadata.runtimeMs,
            communityRating = metadata.communityRating ?: item.communityRating,
            officialRating = metadata.officialRating ?: item.officialRating,
            genres = keep(ManualField.GENRES, item.genres, metadata.genres.ifEmpty { item.genres }),
            studios = metadata.studios.ifEmpty { item.studios },
            people = metadata.people.ifEmpty { item.people },
            posterUrl = keep(ManualField.POSTER, item.posterUrl, metadata.posterUrl ?: item.posterUrl),
            backdropUrl = keep(ManualField.BACKDROP, item.backdropUrl, metadata.backdropUrl ?: item.backdropUrl),
            logoUrl = metadata.logoUrl ?: item.logoUrl,
            providerIds = providerIds,
            // A pin that arrived from another device has to land on the
            // row too, or the next scrape would search again and undo it.
            lockedProvider = locked,
            scrapeStatus = status
        )
        repository.upsertItem(
            existing.copy(
                dto = scraped,
                // The stamp says when this row last changed, and a change is
                // what the other devices are sent. Re-scraping a library that
                // came back the same used to re-date every row in it.
                scrapedAt = existing.scrapedAt.takeIf { scraped == existing.dto } ?: now
            )
        )
        if (metadata.communityRating != null) {
            repository.setRatingSource(item.id, metadata.ratingProvider ?: metadata.provider)
        }

        if (item.kind == ItemKind.SERIES) {
            applyEpisodeMetadata(item, providerIds, order, config)
            applySeasonMetadata(item, providerIds, order, config)
        }
        return true
    }

    /**
     * Least-bad candidate when [bestMatch] rejected everything: the provider's
     * own top hit, as long as the year does not contradict the folder. Wrong
     * often enough to be labelled, useful more often than an empty entry.
     */
    private fun fallbackMatch(item: MediaItemDto, candidates: List<ScrapeCandidate>): ScrapeCandidate? {
        val targetYear = item.year
        return candidates
            .filter { compatibleYear(targetYear, it.year) }
            .minByOrNull { it.rank }
    }

    private fun compatibleYear(target: Int?, candidate: Int?) =
        target == null || candidate == null || kotlin.math.abs(target - candidate) <= 1

    private fun markStatus(item: MediaItemDto, status: ScrapeStatus) {
        val record = repository.itemRecord(item.id) ?: return
        if (record.dto.scrapeStatus == status) return
        repository.upsertItem(record.copy(dto = record.dto.copy(scrapeStatus = status)))
    }

    // ------------------------------------------------------------ manual identify

    /**
     * Raw hits from one provider, for the dialog where the user picks the right
     * entry themselves. Deliberately unfiltered: [bestMatch] and its year rule
     * are what rejected the correct answer in the first place.
     */
    fun searchProvider(
        provider: MetadataProvider,
        query: String,
        year: Int?,
        kind: ItemKind,
        config: ScraperConfig
    ): List<ScrapeCandidate> {
        val scraper = scrapers[provider] ?: return emptyList()
        if (!scraper.isConfigured(config)) return emptyList()
        if (query.isBlank()) return emptyList()
        return scraper.searchManual(query.trim(), year, kind, config)
    }

    /**
     * Pins [providerId] on [item] and rebuilds its metadata around that source.
     * Returns the stored item, or null when the id does not resolve — a typo
     * must not wipe metadata that is already correct.
     */
    fun identify(
        item: MediaItemDto,
        provider: MetadataProvider,
        providerId: String,
        order: List<MetadataProvider>,
        config: ScraperConfig
    ): MediaItemDto? {
        val scraper = scrapers[provider] ?: return null
        if (!scraper.isConfigured(config)) return null
        val id = providerId.trim()
        if (id.isBlank()) return null
        val kind = if (item.kind == ItemKind.MOVIE) ItemKind.MOVIE else ItemKind.SERIES
        scraper.details(id, kind, config) ?: return null

        // Pointing an entry at a different work is a fresh start: fields typed
        // in by hand described the old one, so they go too.
        val base = stripScrapedFields(item).copy(
            providerIds = mapOf(provider.name.lowercase() to id),
            lockedProvider = provider,
            scrapeStatus = ScrapeStatus.MANUAL,
            manualFields = emptyList()
        )
        repository.clearManualFields(item.id)
        if (item.kind == ItemKind.SERIES) resetSeasonsAndEpisodes(item.id)
        val applied = enrichItem(base, listOf(provider) + order.filter { it != provider }, config)
        if (!applied) return null
        // Recorded outside the item as well, so it survives into the sync file
        // and the other devices stop re-matching this folder on their own.
        repository.savePin(item.id, provider.name, id)
        return repository.item(item.id)
    }

    /**
     * Takes a manual identify back off, so the next scrape matches on its own.
     *
     * The pin is not deleted but overwritten with a NONE row stamped now. Pins
     * travel in the sync file, newest wins, and a plain delete would lose to the
     * copy still sitting in that file — the pin would be back on the next pull.
     */
    fun unpin(item: MediaItemDto, order: List<MetadataProvider>, config: ScraperConfig) {
        repository.clearItemLock(item.id)
        repository.savePin(item.id, MetadataProvider.NONE.name, "")

        // Matching again has to start from the folder, not from the pick being
        // taken back: its ids would be looked up straight away and its title
        // searched for, and the same entry would come back. Only ids the
        // folder name itself carries survive, and fields typed in by hand.
        val folder = folderTitle(item)
        val manual = item.manualFields.toSet()
        fun <T> typed(field: String, value: T, otherwise: T): T = if (field in manual) value else otherwise
        val base = stripScrapedFields(item).copy(
            name = typed(ManualField.NAME, item.name, folder.title.ifBlank { item.name }),
            originalName = typed(ManualField.ORIGINAL_NAME, item.originalName, null),
            overview = typed(ManualField.OVERVIEW, item.overview, null),
            year = typed(ManualField.YEAR, item.year, folder.year ?: item.year),
            genres = typed(ManualField.GENRES, item.genres, emptyList()),
            posterUrl = typed(ManualField.POSTER, item.posterUrl, null),
            backdropUrl = typed(ManualField.BACKDROP, item.backdropUrl, null),
            providerIds = folder.providerIds,
            lockedProvider = null,
            scrapeStatus = ScrapeStatus.NONE
        )
        if (item.kind == ItemKind.SERIES) resetSeasonsAndEpisodes(item.id)
        if (enrichItem(base, order, config)) return

        // Nothing matched on its own: the item goes back to what the folder
        // says rather than keeping the details of the entry it was pinned to.
        val record = repository.itemRecord(item.id) ?: return
        repository.upsertItem(
            record.copy(
                dto = base.copy(
                    sortName = NameParser.sortName(base.name),
                    scrapeStatus = ScrapeStatus.UNMATCHED
                ),
                scrapedAt = null
            )
        )
    }

    /**
     * The title as the scanner read it off the folder. That is what the user
     * should be searching with, because the stored name may well be the title
     * of the wrong match.
     */
    fun folderTitle(item: MediaItemDto): NameParser.TitleInfo {
        val path = item.path?.trimEnd('/')?.takeIf { it.isNotBlank() }
            ?: return NameParser.parseTitle(item.name)
        val raw = when {
            item.kind == ItemKind.SERIES -> path.substringAfterLast('/')
            // A film nested inside a series folder was named after its file;
            // a top-level one after its own folder. Mirrors Scanner.
            item.parentId != null -> path.substringAfterLast('/').substringBeforeLast('.')
            else -> path.substringBeforeLast('/').substringAfterLast('/')
        }
        return NameParser.parseTitle(raw.ifBlank { item.name })
    }

    /** Everything a scraper wrote. What the files told us stays. */
    private fun stripScrapedFields(item: MediaItemDto) = item.copy(
        originalName = null,
        overview = null,
        premiereDate = null,
        communityRating = null,
        officialRating = null,
        genres = emptyList(),
        studios = emptyList(),
        people = emptyList(),
        posterUrl = null,
        backdropUrl = null,
        logoUrl = null
    )

    /**
     * Episodes the new series does not cover would otherwise keep the titles and
     * stills of the wrong one, so they go back to their file names first, and
     * its seasons drop the wrong one's synopses.
     *
     * Stamped rather than left without a stamp: the rows they replace are still
     * in somebody's scrape log, and only a newer row tells a device that has
     * those, or will read them, that they no longer stand.
     */
    private fun resetSeasonsAndEpisodes(seriesId: String) {
        val now = System.currentTimeMillis()
        val seasons = repository.children(seriesId)
            .filter { it.kind == ItemKind.SEASON && it.overview != null }
            .mapNotNull { season ->
                val record = repository.itemRecord(season.id) ?: return@mapNotNull null
                record.copy(dto = record.dto.copy(overview = null), scrapedAt = now)
            }
        val episodes = repository.episodesOfSeries(seriesId).mapNotNull { episode ->
            val record = repository.itemRecord(episode.id) ?: return@mapNotNull null
            val parsed = episode.path?.substringAfterLast('/')
                ?.let { NameParser.parseEpisode(it, episode.parentIndexNumber) }
            record.copy(
                dto = episode.copy(
                    name = parsed?.title?.takeIf { it.isNotBlank() }
                        ?: "第 ${episode.indexNumber ?: 1} 集",
                    overview = null,
                    premiereDate = null,
                    communityRating = null,
                    posterUrl = null
                ),
                scrapedAt = now
            )
        }
        repository.upsertItems(seasons + episodes)
    }

    private fun applyEpisodeMetadata(
        series: MediaItemDto,
        providerIds: Map<String, String>,
        order: List<MetadataProvider>,
        config: ScraperConfig,
        maxAgeMs: Long = SCRAPE_CACHE_MAX_AGE_MS
    ) {
        val episodes = repository.episodesOfSeries(series.id)
        if (episodes.isEmpty()) return

        val scraped = order.asSequence()
            .mapNotNull { provider ->
                val id = providerIds[provider.name.lowercase()] ?: return@mapNotNull null
                scrapers[provider]?.episodes(id, config, maxAgeMs)?.takeIf { it.isNotEmpty() }
            }
            .firstOrNull() ?: return

        val bySeasonEpisode = scraped.associateBy { it.season to it.episode }
        val firstSeason = scraped.first().season
        val singleSeason = scraped.all { it.season == firstSeason }
        val now = System.currentTimeMillis()

        val updates = episodes.mapNotNull { episode ->
            val season = episode.parentIndexNumber ?: 1
            val number = episode.indexNumber ?: return@mapNotNull null
            val match = bySeasonEpisode[season to number]
                // Providers that number a show as one season let us fall back on
                // the episode number alone — but not for specials, or every
                // special ends up wearing episode 1's title.
                ?: (if (singleSeason && season != 0) bySeasonEpisode[firstSeason to number] else null)
                ?: return@mapNotNull null
            val record = repository.itemRecord(episode.id) ?: return@mapNotNull null
            val scraped = episode.copy(
                name = match.name?.takeIf { it.isNotBlank() } ?: episode.name,
                overview = match.overview ?: episode.overview,
                premiereDate = match.airDate ?: episode.premiereDate,
                communityRating = match.rating ?: episode.communityRating,
                runtimeMs = episode.runtimeMs ?: match.runtimeMs,
                posterUrl = match.stillUrl ?: episode.posterUrl
            )
            // One new episode must not re-date the other thousand: every row
            // stamped here is a row the other devices are sent.
            if (record.scrapedAt != null && scraped == record.dto) return@mapNotNull null
            record.copy(dto = scraped, scrapedAt = now)
        }
        repository.upsertItems(updates)
    }

    /**
     * Gives each season of a show with more than one its own synopsis, which
     * the series page shows when that season is picked. A season no source can
     * place keeps what it had, and the page shows the show's synopsis for it.
     */
    private fun applySeasonMetadata(
        series: MediaItemDto,
        providerIds: Map<String, String>,
        order: List<MetadataProvider>,
        config: ScraperConfig,
        maxAgeMs: Long = SCRAPE_CACHE_MAX_AGE_MS
    ) {
        val seasons = repository.children(series.id).filter { it.kind == ItemKind.SEASON }
        // Specials are not a season of the run, and one season has nothing to tell apart.
        val numbers = seasons.mapNotNull { it.indexNumber }.filter { it > 0 }.distinct()
        if (numbers.size < 2) return

        // By the time this runs the show itself is scraped; a source that
        // trips over its seasons must not turn that into a failed scrape.
        val scraped = runCatching {
            order.asSequence()
                .mapNotNull { provider ->
                    val id = providerIds[provider.name.lowercase()] ?: return@mapNotNull null
                    scrapers[provider]?.seasons(id, numbers.max(), config, maxAgeMs)
                        ?.takeIf { found -> found.any { !it.overview.isNullOrBlank() } }
                }
                .firstOrNull()
        }
            .onFailure { log.warn("读取 {} 的分季简介失败: {}", series.name, it.message) }
            .getOrNull() ?: return

        val overviews = scraped
            .mapNotNull { season -> season.overview?.takeIf { it.isNotBlank() }?.let { season.season to it } }
            .toMap()
        val now = System.currentTimeMillis()
        val updates = seasons.mapNotNull { season ->
            val overview = season.indexNumber?.let { overviews[it] } ?: return@mapNotNull null
            val record = repository.itemRecord(season.id) ?: return@mapNotNull null
            if (record.scrapedAt != null && record.dto.overview == overview) return@mapNotNull null
            // Stamped, or the scanner's next pass writes its own empty synopsis back.
            record.copy(dto = record.dto.copy(overview = overview), scrapedAt = now)
        }
        repository.upsertItems(updates)
    }

    private fun mergeInto(base: ScrapedMetadata, extra: ScrapedMetadata) = base.copy(
        overview = base.overview ?: extra.overview,
        year = base.year ?: extra.year,
        premiereDate = base.premiereDate ?: extra.premiereDate,
        runtimeMs = base.runtimeMs ?: extra.runtimeMs,
        communityRating = base.communityRating ?: extra.communityRating,
        ratingProvider = when {
            base.communityRating != null -> base.ratingProvider ?: base.provider
            extra.communityRating != null -> extra.ratingProvider ?: extra.provider
            else -> null
        },
        genres = base.genres.ifEmpty { extra.genres },
        studios = base.studios.ifEmpty { extra.studios },
        people = base.people.ifEmpty { extra.people },
        posterUrl = base.posterUrl ?: extra.posterUrl,
        backdropUrl = base.backdropUrl ?: extra.backdropUrl,
        logoUrl = base.logoUrl ?: extra.logoUrl
    )

    /**
     * Picks the candidate that best matches the folder name. A matching year is
     * worth a lot; beyond that it is normalised edit-distance on the title.
     */
    fun bestMatch(item: MediaItemDto, candidates: List<ScrapeCandidate>): ScrapeCandidate? {
        if (candidates.isEmpty()) return null
        val target = normalise(item.name)
        val targetYear = item.year
        return candidates
            // A release year that is off by more than one is treated as a
            // different work: without this, "All Is Well (2019)" happily matches
            // an unrelated 2024 show whose title happens to be identical.
            .filter { compatibleYear(targetYear, it.year) }
            .mapNotNull { candidate ->
                val titleScore = max(
                    similarity(target, normalise(candidate.title)),
                    candidate.originalTitle?.let { similarity(target, normalise(it)) } ?: 0.0
                )
                val exactYear = targetYear != null && candidate.year == targetYear

                // Folder names here are English while bangumi.tv answers in
                // Japanese and Chinese, so string similarity alone would reject
                // almost every correct match. The provider's own search already
                // did that work, so a top-ranked hit whose year agrees is
                // trusted; anything further down has to look like the title.
                val acceptable = titleScore >= STRONG_TITLE_MATCH ||
                    (exactYear && candidate.rank < TRUSTED_RANK) ||
                    (titleScore >= WEAK_TITLE_MATCH && targetYear != null && candidate.year != null)
                if (!acceptable) return@mapNotNull null

                val score = titleScore + when {
                    exactYear -> 0.35
                    targetYear != null && candidate.year != null -> 0.10
                    else -> 0.0
                } - candidate.rank * 0.02
                candidate to score
            }
            .maxByOrNull { it.second }
            ?.first
    }

    private companion object {
        val TITLE_PUNCTUATION = Regex("""[\p{Punct}\s·・：:!?！？'"”“]""")

        /** Enough on its own, even without a matching year. */
        const val STRONG_TITLE_MATCH = 0.55

        /** Only accepted when the release year matches exactly. */
        const val WEAK_TITLE_MATCH = 0.40

        /** How far down a provider's ranking an exact-year match is still believed. */
        const val TRUSTED_RANK = 3
    }

    private fun normalise(value: String) = value.lowercase()
        .replace(TITLE_PUNCTUATION, "")
        .trim()

    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.contains(b) || b.contains(a)) return 0.85
        val distance = levenshtein(a, b)
        return 1.0 - distance.toDouble() / max(a.length, b.length)
    }

    private fun levenshtein(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val completed = current
            current = previous
            previous = completed
        }
        return previous[b.length]
    }
}
