package com.daview.server.media

import com.daview.server.config.AppConfig
import com.daview.server.config.ScraperConfig
import com.daview.server.db.Database
import com.daview.server.db.JdbcSqlDatabase
import com.daview.server.db.Repository
import com.daview.server.library.Scanner
import com.daview.server.scraper.MetadataScraper
import com.daview.server.scraper.MetadataService
import com.daview.server.scraper.SCRAPE_CACHE_MAX_AGE_MS
import com.daview.server.scraper.ScrapeCandidate
import com.daview.server.scraper.ScrapedEpisode
import com.daview.server.scraper.ScrapedMetadata
import com.daview.server.storage.DavEntry
import com.daview.server.storage.DirectoryLister
import com.daview.shared.model.ItemKind
import com.daview.shared.model.LibraryDto
import com.daview.shared.model.LibraryKind
import com.daview.shared.model.MetadataProvider
import com.daview.shared.model.ScanMode
import com.daview.shared.model.ScanProgressDto
import com.daview.shared.model.ScrapeStatus
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

private const val ORIGINAL_MTIME = "Wed, 21 Oct 2015 07:28:00 GMT"
private const val LATER_MTIME = "Wed, 21 Oct 2015 07:28:01 GMT"

/** Exercises scan ordering and startup change detection through the listing and metadata provider. */
class ScanServiceOrderTest {

    private val dir = createTempDirectory("daview-scan-order-test")
    private val database = Database(JdbcSqlDatabase(dir))
    private val repository = Repository(database)
    private val scraper = RecordingScraper()
    private val tree = MemoryTree()
    private val probePaths = ConcurrentLinkedQueue<String>()
    private val scans = newScans(repository)
    private val library = LibraryDto(
        id = "lib", name = "番剧", kind = LibraryKind.ANIME, path = "/Ani",
        providerOrder = listOf(MetadataProvider.TMDB)
    )

    @AfterTest
    fun tearDown() = database.close()

    /** Lists a tree held in memory. */
    private class MemoryTree : DirectoryLister {
        private val dirs = HashMap<String, MutableList<DavEntry>>()

        /** While set, every listing waits for it: a scan held part-way. */
        @Volatile var hold: CountDownLatch? = null
        @Volatile var waiting = false
        val listed = ConcurrentLinkedQueue<String>()

        fun file(path: String, lastModified: String? = null) {
            val parent = path.substringBeforeLast('/')
            dir(parent)
            val entries = dirs.getValue(parent)
            val index = entries.indexOfFirst { it.path == path }
            if (index >= 0) {
                entries[index] = entries[index].copy(lastModified = lastModified)
            } else {
                entries += DavEntry(
                    path.substringAfterLast('/'), path, isDirectory = false,
                    size = 1, lastModified = lastModified, etag = "stable"
                )
            }
        }

        private fun dir(path: String) {
            if (path in dirs) return
            dirs[path] = ArrayList()
            if (path.count { it == '/' } > 1) {
                val parent = path.substringBeforeLast('/')
                dir(parent)
                // On some shares editing or adding a child does not change the directory's date.
                dirs.getValue(parent) += DavEntry(
                    path.substringAfterLast('/'), path, isDirectory = true,
                    size = null, lastModified = ORIGINAL_MTIME, etag = null
                )
            }
        }

        override fun list(relativePath: String): List<DavEntry> {
            listed += relativePath
            hold?.let { latch ->
                waiting = true
                latch.await(10, TimeUnit.SECONDS)
                waiting = false
            }
            return dirs[relativePath]?.toList() ?: emptyList()
        }
    }

    /** Matches titles to themselves unless the test makes the provider return no candidates. */
    private class RecordingScraper : MetadataScraper {
        val calls = mutableListOf<String>()
        val unmatched = mutableSetOf<String>()
        override val provider = MetadataProvider.TMDB
        override fun isConfigured(config: ScraperConfig) = true

        override fun search(title: String, year: Int?, kind: ItemKind, config: ScraperConfig): List<ScrapeCandidate> {
            calls += "search:$title"
            if (title in unmatched) return emptyList()
            return listOf(ScrapeCandidate(providerId = title, title = title, originalTitle = null, year = year, overview = null, posterUrl = null))
        }

        override fun details(providerId: String, kind: ItemKind, config: ScraperConfig): ScrapedMetadata {
            calls += "details:$providerId"
            return ScrapedMetadata(
                provider = provider, providerId = providerId, name = providerId,
                overview = "关于 $providerId", posterUrl = "https://example/$providerId.jpg"
            )
        }

        override fun episodes(providerId: String, config: ScraperConfig, maxAgeMs: Long): List<ScrapedEpisode> {
            calls += "episodes:$providerId:$maxAgeMs"
            return (1..3).map { ScrapedEpisode(season = 1, episode = it, name = "$providerId 第 $it 话") }
        }
    }

    private fun newScans(repository: Repository) = ScanService(
        repository,
        MetadataService(repository, mapOf(MetadataProvider.TMDB to scraper)),
        StreamService({ null }, repository).apply { offlineFile = { path -> probePaths += path; null } },
        davProvider = { tree },
        configProvider = { AppConfig() }
    )

    private fun scan(mode: ScanMode = ScanMode.FULL, library: LibraryDto = this.library): ScanProgressDto {
        scans.submit(library, mode)
        return scans.awaitScan()
    }

    // Start with no in-memory scan history; only the catalogue survives between starts.
    private fun startup(): ScanProgressDto = Database(JdbcSqlDatabase(dir)).use { db ->
        val repo = Repository(db)
        val library = repo.libraries().single()
        val scans = newScans(repo)
        scans.submit(library, ScanMode.FULL, automatic = true)
        scans.awaitScan()
    }

    private fun ScanService.awaitScan(): ScanProgressDto {
        waitFor("the scan to finish") { !anyRunning() }
        val status = status().single()
        assertEquals("done", status.phase, status.error)
        return status
    }

    private fun id(path: String) = Scanner.itemId("lib", path)

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("timed out waiting for $what")
            Thread.sleep(20)
        }
    }

    @Test
    fun `a re-scrape asked for during a scan of the same library runs once that scan ends`() {
        repository.upsertLibrary(library)
        tree.file("/Ani/Show (2020)/Season 01/Show - S01E01.mkv")
        val hold = CountDownLatch(1)
        tree.hold = hold
        scans.submit(library, ScanMode.FULL)
        waitFor("the first scan to start walking") { tree.waiting }

        val answer = scans.submit(library, ScanMode.REFRESH, afterRunning = true)
        assertTrue(answer.running, "the running scan answers the request")

        tree.hold = null
        hold.countDown()
        waitFor("both scans to walk the library") { tree.listed.count { it == "/Ani" } >= 2 && !scans.anyRunning() }

        // The second run is the forced re-scrape: the show's details are fetched again.
        assertEquals(2, scraper.calls.count { it == "details:Show" }, scraper.calls.toString())
        assertEquals("done", scans.status().single().phase)
    }

    @Test
    fun `stopping a scan also drops the re-scrape queued behind it`() {
        repository.upsertLibrary(library)
        tree.file("/Ani/Show (2020)/Season 01/Show - S01E01.mkv")
        val hold = CountDownLatch(1)
        tree.hold = hold
        scans.submit(library, ScanMode.FULL)
        waitFor("the first scan to start walking") { tree.waiting }
        scans.submit(library, ScanMode.REFRESH, afterRunning = true)

        scans.cancel(library.id)
        tree.hold = null
        hold.countDown()
        waitFor("the scan to stop") { !scans.anyRunning() }
        Thread.sleep(200)

        assertEquals(false, scans.anyRunning())
        assertEquals(1, tree.listed.count { it == "/Ani" })
    }

    @Test
    fun `new folders are scraped before known ones are read, and grown shows are refreshed`() {
        tree.file("/Ani/Show (2020)/Season 01/Show - S01E01.mkv")
        val first = scan()
        assertEquals("Show 第 1 话", repository.item(id("/Ani/Show (2020)/Season 01/Show - S01E01.mkv"))?.name)
        assertEquals(1, first.newTitles)
        assertEquals(0, first.newEpisodes)
        assertEquals("完成：新增 1 部", first.message)
        scraper.calls.clear()

        tree.file("/Ani/Show (2020)/Season 01/Show - S01E02.mkv")
        tree.file("/Ani/Other (2021)/Season 01/Other - S01E01.mkv")
        val second = scan()

        assertEquals(
            listOf(
                "search:Other",
                "details:Other",
                "episodes:Other:$SCRAPE_CACHE_MAX_AGE_MS",
                "episodes:Show:0"
            ),
            scraper.calls,
            "the new show first, then the grown show's episodes, fetched fresh"
        )
        assertEquals("Show 第 2 话", repository.item(id("/Ani/Show (2020)/Season 01/Show - S01E02.mkv"))?.name)
        assertEquals(1, second.newTitles)
        assertEquals(1, second.newEpisodes)
        assertEquals("完成：新增 1 部，新增 1 集", second.message)
        scraper.calls.clear()

        val third = scan()
        assertEquals(emptyList(), scraper.calls, "nothing changed, nothing is asked")
        assertEquals("完成，没有变化", third.message)
        assertNull(third.error)
    }

    @Test
    fun `startup skips a manually indexed film until its file date changes even backwards`() {
        val films = library.copy(name = "电影", kind = LibraryKind.MOVIE, path = "/Films")
        repository.upsertLibrary(films)
        val film = "/Films/Film (2020)/Film.mkv"
        val other = "/Films/Other (2021).mkv"
        tree.file(film, LATER_MTIME)
        tree.file(other, LATER_MTIME)
        scan(library = films)
        assertEquals(ScrapeStatus.MATCHED, repository.item(id(film))?.scrapeStatus)
        assertEquals(ScrapeStatus.MATCHED, repository.item(id(other))?.scrapeStatus)
        scraper.calls.clear()
        probePaths.clear()

        startup()
        assertEquals(emptyList(), scraper.calls, "the manual scan already checked both files")
        assertTrue(probePaths.isEmpty(), "startup must not retry probes for unchanged files")

        // A restored copy can be older than both the scan and the previous copy.
        tree.file(film, ORIGINAL_MTIME)
        val changed = startup()
        assertEquals(listOf("details:Film"), scraper.calls)
        assertEquals(setOf(film), probePaths.toSet(), "only the replacement is probed")
        assertEquals(1, changed.modifiedFiles)
        assertEquals(0, changed.newTitles)
        scraper.calls.clear()

        startup()
        assertEquals(emptyList(), scraper.calls, "the earlier date is now the baseline")
    }

    @Test
    fun `startup skips a confirmed miss but manual FULL and MISSING still retry it`() {
        repository.upsertLibrary(library)
        val film = "/Ani/Unlisted (2020).mkv"
        scraper.unmatched += "Unlisted"
        tree.file(film, ORIGINAL_MTIME)
        startup()
        assertTrue("search:Unlisted" in scraper.calls)
        assertEquals(ScrapeStatus.UNMATCHED, repository.item(id(film))?.scrapeStatus)
        scraper.calls.clear()

        startup()
        assertEquals(emptyList(), scraper.calls, "an unchanged miss is not searched for on every start")
        assertEquals(ScrapeStatus.UNMATCHED, repository.item(id(film))?.scrapeStatus)

        scan()
        assertTrue("search:Unlisted" in scraper.calls, "manual FULL must retry")
        scraper.calls.clear()
        scraper.unmatched.clear()
        tree.listed.clear()
        scan(ScanMode.MISSING)
        assertTrue(tree.listed.isEmpty(), "MISSING must not walk WebDAV")
        assertTrue("details:Unlisted" in scraper.calls)
        assertEquals(ScrapeStatus.MATCHED, repository.item(id(film))?.scrapeStatus)
    }

    @Test
    fun `startup refreshes a changed episode but only counts a newly listed file`() {
        repository.upsertLibrary(library)
        val season = "/Ani/Show (2020)/Season 01"
        val first = "$season/Show - S01E01.mkv"
        val second = "$season/Show - S01E02.mkv"
        tree.file(first, ORIGINAL_MTIME)
        startup()
        assertEquals("Show 第 1 话", repository.item(id(first))?.name)
        scraper.calls.clear()

        tree.file(first, LATER_MTIME)
        val changed = startup()
        assertEquals(listOf("episodes:Show:0"), scraper.calls)
        assertEquals(1, changed.modifiedFiles)
        assertEquals(0, changed.newTitles)
        assertEquals(0, changed.newEpisodes)
        scraper.calls.clear()

        // The show and season still report exactly the same directory dates.
        tree.file(second, ORIGINAL_MTIME)
        val added = startup()
        assertEquals(listOf("episodes:Show:0"), scraper.calls)
        assertEquals("Show 第 2 话", repository.item(id(second))?.name)
        assertEquals(0, added.newTitles)
        assertEquals(1, added.newEpisodes)
        scraper.calls.clear()

        startup()
        assertEquals(emptyList(), scraper.calls, "neither episode changed again")
    }
}
