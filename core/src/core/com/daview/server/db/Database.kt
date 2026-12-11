package com.daview.server.db

/**
 * The scraped catalogue lives in a single SQLite file so that it can be backed
 * up, inspected and moved with the rest of the server data directory.
 *
 * The connection itself comes from a [SqlDatabase], which is where the platform
 * difference lives: JDBC on the desktop and server, bundled SQLite on the
 * phone. Everything above this line — schema, queries, row mapping — is shared.
 */
class Database(private val sql: SqlDatabase) : AutoCloseable {

    init {
        migrate()
        refreshStatistics()
    }

    fun <T> read(block: (SqlConnection) -> T): T = sql.read(block)

    fun <T> transaction(block: (SqlConnection) -> T): T = sql.transaction(block)

    private fun migrate() = sql.transaction { connection ->
        connection.statement(
            "CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL)"
        ).use { it.executeUpdate() }

        val current = connection.statement("SELECT version FROM schema_version LIMIT 1")
            .useQuery { if (it.next()) it.getIntAt(1) else -1 }
        if (current < 0) {
            connection.statement("INSERT INTO schema_version(version) VALUES (0)").use { it.executeUpdate() }
        }

        // Every table and column in the list, applied before the numbered
        // steps and regardless of what the version says.
        //
        // The version records how many steps have run, not which ones, so it
        // only means anything while the list is append-only — and this one has
        // twice had a step inserted into the middle instead. Each time, every
        // database made before that release started replaying the wrong steps:
        // some it already had (which threw, on a duplicate column, and stopped
        // the app from opening its library at all) and some it had skipped
        // forever, because their new index was below a version it had already
        // passed. A version number cannot be repaired after the fact; the
        // schema can, because every statement that defines it is safe to run
        // against a database that already has the thing it defines.
        MIGRATIONS.flatten().filter { it.definesSchema() }.forEach { apply(connection, it) }

        // The rest are changes to data, which are not safe to repeat — the one
        // below rewrites a library's language, and repeating it would keep
        // undoing anyone who set that language back by hand. Those stay gated
        // on the version, which is what it can still be trusted to do.
        var version = maxOf(current, 0)
        while (version < MIGRATIONS.size) {
            MIGRATIONS[version].filterNot { it.definesSchema() }.forEach { apply(connection, it) }
            version++
            connection.statement("UPDATE schema_version SET version = $version").use { it.executeUpdate() }
        }
    }

    /** `CREATE TABLE IF NOT EXISTS`, `CREATE INDEX IF NOT EXISTS`, `ALTER TABLE`. */
    private fun String.definesSchema(): Boolean =
        trimStart().startsWith("CREATE", ignoreCase = true) ||
            trimStart().startsWith("ALTER", ignoreCase = true)

    private fun apply(connection: SqlConnection, sqlText: String) {
        try {
            connection.statement(sqlText).use { it.executeUpdate() }
        } catch (e: Exception) {
            // Every CREATE here is `IF NOT EXISTS`, so the only statement that
            // cannot survive being run twice is ADD COLUMN — and running it
            // twice means the column is there, which is what the step wanted.
            // Anything else still throws: a migration that fails for a real
            // reason must not be passed over.
            if (!isAlreadyApplied(e)) throw e
        }
    }

    /**
     * Whether the failure is SQLite saying the change is already in place.
     *
     * Matched on the message because that is all there is: JDBC and Android
     * SQLite raise different exception types and different vendor codes for it,
     * and neither is reachable from this shared file.
     */
    private fun isAlreadyApplied(e: Exception): Boolean =
        generateSequence(e as Throwable) { it.cause }.any {
            it.message?.contains("duplicate column name", ignoreCase = true) == true
        }

    /**
     * Hands the query planner the table statistics it otherwise has to guess.
     *
     * Without them SQLite treats every index as equally selective, and the
     * per-row subqueries in `Repository.SELECT_ITEM` walk the whole episode
     * table through `idx_items_kind` rather than the series or parent index.
     * On a three thousand item catalogue that is the difference between the
     * home screen taking ten seconds and taking one: `ANALYZE` costs single
     * digit milliseconds and takes `nextUp` from 6.3 s to 30 ms.
     *
     * Deliberately not a migration step. Statistics go stale as the catalogue
     * grows, so this runs on every start and again at the end of a scan, which
     * is the one moment the row counts change by orders of magnitude. `optimize`
     * re-analyses only what has changed enough to matter, and `analysis_limit`
     * bounds how much of each index it walks so the cost stays flat as the
     * library gets larger.
     *
     * Runs outside a transaction on purpose — `PRAGMA optimize` manages its
     * own, which is why this goes through [read] rather than [transaction].
     */
    fun refreshStatistics() = sql.read { connection ->
        connection.statement("PRAGMA analysis_limit=400").useQuery { }
        connection.statement("PRAGMA optimize").useQuery { }
    }

    override fun close() = sql.close()

    companion object {
        private fun syncRevisionTriggers(table: String, columns: List<String>): List<String> = listOf(
            "CREATE TRIGGER IF NOT EXISTS sync_${table}_insert AFTER INSERT ON $table " +
                "BEGIN UPDATE sync_revision SET revision = revision + 1 WHERE id = 1; END",
            "CREATE TRIGGER IF NOT EXISTS sync_${table}_delete AFTER DELETE ON $table " +
                "BEGIN UPDATE sync_revision SET revision = revision + 1 WHERE id = 1; END",
            "CREATE TRIGGER IF NOT EXISTS sync_${table}_update AFTER UPDATE OF ${columns.joinToString()} ON $table " +
                "WHEN ${columns.joinToString(" OR ") { "NEW.$it IS NOT OLD.$it" }} " +
                "BEGIN UPDATE sync_revision SET revision = revision + 1 WHERE id = 1; END"
        )

        private val MIGRATIONS: List<List<String>> = listOf(
            listOf(
                """
                CREATE TABLE IF NOT EXISTS libraries (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    path TEXT NOT NULL,
                    provider_order TEXT NOT NULL DEFAULT '[]',
                    language TEXT NOT NULL DEFAULT 'zh-CN',
                    last_scan_at INTEGER,
                    image_url TEXT,
                    created_at INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
                """
                CREATE TABLE IF NOT EXISTS items (
                    id TEXT PRIMARY KEY,
                    library_id TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    parent_id TEXT,
                    series_id TEXT,
                    name TEXT NOT NULL,
                    original_name TEXT,
                    sort_name TEXT NOT NULL DEFAULT '',
                    overview TEXT,
                    year INTEGER,
                    premiere_date TEXT,
                    runtime_ms INTEGER,
                    community_rating REAL,
                    official_rating TEXT,
                    genres TEXT NOT NULL DEFAULT '[]',
                    studios TEXT NOT NULL DEFAULT '[]',
                    people TEXT NOT NULL DEFAULT '[]',
                    index_number INTEGER,
                    parent_index_number INTEGER,
                    poster_url TEXT,
                    backdrop_url TEXT,
                    logo_url TEXT,
                    provider_ids TEXT NOT NULL DEFAULT '{}',
                    path TEXT,
                    size_bytes INTEGER,
                    media_streams TEXT NOT NULL DEFAULT '[]',
                    date_created INTEGER NOT NULL DEFAULT 0,
                    date_modified INTEGER NOT NULL DEFAULT 0,
                    etag TEXT,
                    scraped_at INTEGER,
                    probed_at INTEGER
                )
                """.trimIndent(),
                """
                CREATE TABLE IF NOT EXISTS user_data (
                    item_id TEXT PRIMARY KEY,
                    position_ms INTEGER NOT NULL DEFAULT 0,
                    played INTEGER NOT NULL DEFAULT 0,
                    play_count INTEGER NOT NULL DEFAULT 0,
                    favorite INTEGER NOT NULL DEFAULT 0,
                    last_played_at INTEGER,
                    audio_stream_index INTEGER,
                    subtitle_stream_index INTEGER,
                    updated_at INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
                "CREATE INDEX IF NOT EXISTS idx_items_library ON items(library_id)",
                "CREATE INDEX IF NOT EXISTS idx_items_parent ON items(parent_id)",
                "CREATE INDEX IF NOT EXISTS idx_items_series ON items(series_id)",
                "CREATE INDEX IF NOT EXISTS idx_items_kind ON items(kind)",
                "CREATE INDEX IF NOT EXISTS idx_items_sort ON items(sort_name)",
                "CREATE INDEX IF NOT EXISTS idx_items_path ON items(path)",
                "CREATE INDEX IF NOT EXISTS idx_userdata_played ON user_data(last_played_at)"
            ),
            listOf(
                """
                CREATE TABLE IF NOT EXISTS scrape_cache (
                    key TEXT PRIMARY KEY,
                    payload TEXT NOT NULL,
                    fetched_at INTEGER NOT NULL
                )
                """.trimIndent()
            ),
            listOf(
                // Holds the provider the user pinned by hand for this item.
                "ALTER TABLE items ADD COLUMN locked_provider TEXT"
            ),
            listOf(
                // "Stop offering me this one" — distinct from having watched it.
                // Without it the only way off the continue-watching shelf was to
                // claim the thing had been finished, which also threw away the
                // position it had reached.
                "ALTER TABLE user_data ADD COLUMN hidden_from_resume INTEGER NOT NULL DEFAULT 0"
            ),
            listOf(
                // Libraries this device has deliberately removed. Without it a
                // delete lasted until the next pull: the sync file still held
                // the library, applyBackup upserted it straight back, and the
                // user was left with an empty library they had already deleted
                // and whose scraped rows were genuinely gone.
                """
                CREATE TABLE IF NOT EXISTS deleted_libraries (
                    id TEXT PRIMARY KEY,
                    deleted_at INTEGER NOT NULL
                )
                """.trimIndent()
            ),
            listOf(
                // Every library was created with a hardcoded "zh-CN", which is
                // why the metadata language in settings had no effect: the
                // library's own value overrode it on every scrape. Blank now
                // means "inherit", and existing libraries are moved to it.
                "UPDATE libraries SET language = '' WHERE language = 'zh-CN'"
            ),
            listOf(
                // Files kept on this device. Deliberately outside the sync
                // payload: what one phone has room for says nothing about what
                // another one wants, and the bytes are not portable anyway.
                """
                CREATE TABLE IF NOT EXISTS downloads (
                    item_id TEXT PRIMARY KEY,
                    media_path TEXT NOT NULL,
                    file TEXT NOT NULL,
                    name TEXT NOT NULL,
                    state TEXT NOT NULL,
                    total_bytes INTEGER NOT NULL DEFAULT 0,
                    downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                    error TEXT,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
                "CREATE INDEX IF NOT EXISTS idx_downloads_path ON downloads(media_path)"
            ),
            listOf(
                // How the metadata was arrived at: matched, fell back to a
                // secondary source, was pinned by hand, or found nothing.
                "ALTER TABLE items ADD COLUMN scrape_status TEXT"
            ),
            listOf(
                // Set on a duplicate series that has been folded into another
                // one. The row stays so the merge can be undone without a
                // rescan, and so the scanner can re-apply it after one.
                "ALTER TABLE items ADD COLUMN merged_into TEXT",
                "CREATE INDEX IF NOT EXISTS idx_items_merged ON items(merged_into)"
            ),
            listOf(
                // The entry the user chose by hand, kept outside `items` on
                // purpose: it has to survive a device that has not scanned yet.
                // Sync carries these rows, so a correction made on one device
                // lands here before the item it belongs to even exists, and is
                // waiting when the scan creates it.
                """
                CREATE TABLE IF NOT EXISTS scrape_pins (
                    item_id TEXT PRIMARY KEY,
                    provider TEXT NOT NULL,
                    provider_id TEXT NOT NULL,
                    updated_at INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            ),
            listOf(
                // Which fields a person corrected by hand, as a JSON list. The
                // scraper leaves those alone until they are handed back, so a
                // correction survives a full re-scrape and not only a rescan.
                "ALTER TABLE items ADD COLUMN manual_fields TEXT"
            ),
            listOf(
                // Whose score community_rating is, so the page can say so.
                "ALTER TABLE items ADD COLUMN rating_source TEXT"
            ),
            listOf(
                // The container's chapters, as JSON. Null until someone plays
                // the file and they are read; an empty list means "read, none".
                "ALTER TABLE items ADD COLUMN chapters TEXT"
            ),
            listOf(
                // The cast's names alone, one per line, for search. Matching
                // the people JSON itself found every film with an "Actor" in it.
                "ALTER TABLE items ADD COLUMN people_names TEXT"
            ),
            listOf(
                // One row per file a download is made of: the video, and every
                // external subtitle beside it on the share. `downloads` stays
                // the per-item summary the interface lists; this is what the
                // byte reader consults, so a subtitle is found on disk as soon
                // as it is there, whether or not the video has finished.
                """
                CREATE TABLE IF NOT EXISTS download_files (
                    item_id TEXT NOT NULL,
                    media_path TEXT NOT NULL,
                    file TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    state TEXT NOT NULL,
                    total_bytes INTEGER NOT NULL DEFAULT 0,
                    downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                    error TEXT,
                    PRIMARY KEY (item_id, media_path)
                )
                """.trimIndent(),
                "CREATE INDEX IF NOT EXISTS idx_download_files_path ON download_files(media_path)",
                // What a finished download still has to say — a subtitle that
                // could not be fetched, what a queued one is waiting for.
                "ALTER TABLE downloads ADD COLUMN note TEXT",
                // Downloads made before this table existed know only their
                // video. Carried over as that one file, so they keep playing
                // from disk; their subtitles are fetched on the next start.
                """
                INSERT OR IGNORE INTO download_files(item_id, media_path, file, kind, state, total_bytes, downloaded_bytes)
                SELECT item_id, media_path, file, 'video', state, total_bytes, downloaded_bytes FROM downloads
                """.trimIndent()
            ),
            listOf(
                // Transport streams — .ts, and the .m2ts a Blu-ray keeps its
                // streams in — used to be stamped as probed with nothing found,
                // and a stamped file is never probed again. Now that they can
                // be read, those stamps are taken off, so the next scan, or the
                // next time one is opened, reads its tracks and its runtime.
                """
                UPDATE items SET probed_at = NULL
                WHERE kind IN ('MOVIE', 'EPISODE')
                  AND probed_at IS NOT NULL
                  AND (lower(path) LIKE '%.ts' OR lower(path) LIKE '%.m2ts' OR lower(path) LIKE '%.mts' OR lower(path) LIKE '%.m2t')
                  AND (media_streams IS NULL OR media_streams NOT LIKE '%"isExternal":false%')
                """.trimIndent()
            ),
            listOf(
                // When a person last changed a library's definition. The sync
                // file carried the definitions with nothing to say which side
                // was newer, so every pull laid the file's copy over this
                // device's: a rename, a new scraping order or a language was
                // undone within minutes of being made, by this device's own
                // earlier upload as readily as by another device's.
                "ALTER TABLE libraries ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0"
            ),
            listOf(
                // MAX(updated_at) + COUNT misses edits to a non-maximum row
                // and same-millisecond writes. A local transaction revision
                // also detects an edit followed by an undo during upload.
                "CREATE TABLE IF NOT EXISTS sync_revision (id INTEGER PRIMARY KEY CHECK (id = 1), revision INTEGER NOT NULL)",
                "INSERT OR IGNORE INTO sync_revision(id, revision) VALUES (1, 0)"
            ) + syncRevisionTriggers("user_data", listOf(
                "item_id", "position_ms", "played", "play_count", "favorite", "last_played_at",
                "audio_stream_index", "subtitle_stream_index", "updated_at"
            )) + syncRevisionTriggers("libraries", listOf(
                "id", "name", "kind", "path", "provider_order", "language", "updated_at"
            )) + syncRevisionTriggers("scrape_pins", listOf("item_id", "provider", "provider_id", "updated_at")),
            listOf(
                // The stamp of this row's scraped columns that is known to be
                // on the share, and whose log it is in. A row whose scraped_at
                // differs has changed here and is what the next segment holds,
                // so a publish costs what changed rather than the catalogue.
                "ALTER TABLE items ADD COLUMN published_at INTEGER",
                "ALTER TABLE items ADD COLUMN metadata_origin TEXT",
                // Only the rows waiting to go out, which is usually none: asked
                // for on a timer, and the two columns sit past the cast list.
                "CREATE INDEX IF NOT EXISTS idx_items_unpublished ON items(id) " +
                    "WHERE scraped_at IS NOT NULL AND scraped_at IS NOT published_at",
                // Every device's log: what the sync file says of it, how far
                // this device has read it, and for its own log what is left to
                // tidy up. The last three columns are this device's business.
                """
                CREATE TABLE IF NOT EXISTS metadata_log (
                    writer TEXT PRIMARY KEY,
                    seq INTEGER NOT NULL DEFAULT 0,
                    base_seq INTEGER NOT NULL DEFAULT 0,
                    first_seq INTEGER NOT NULL DEFAULT 1,
                    flat INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL DEFAULT 0,
                    applied_seq INTEGER NOT NULL DEFAULT 0,
                    trimmed_seq INTEGER NOT NULL DEFAULT 0,
                    retired_base INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
                // Rows for items this device has not scanned yet, the way a pin
                // can arrive first. The scan that creates the item finds its
                // metadata here and has nothing left to ask a provider.
                """
                CREATE TABLE IF NOT EXISTS metadata_held (
                    item_id TEXT PRIMARY KEY,
                    library_id TEXT NOT NULL,
                    origin TEXT NOT NULL,
                    scraped_at INTEGER NOT NULL,
                    payload TEXT NOT NULL
                )
                """.trimIndent(),
                "CREATE INDEX IF NOT EXISTS idx_metadata_held_library ON metadata_held(library_id)",
                // Hand edits were never shared, so each device's sit under
                // whatever stamp the row had, and a later automatic scrape on
                // another device would beat them at the first merge. Moved to
                // now so what somebody typed wins that once; after this they
                // travel as they are made.
                "UPDATE items SET scraped_at = CAST(strftime('%s', 'now') AS INTEGER) * 1000 " +
                    "WHERE scraped_at IS NOT NULL AND manual_fields IS NOT NULL AND manual_fields NOT IN ('', '[]')"
            ) + syncRevisionTriggers("metadata_log", listOf(
                "writer", "seq", "base_seq", "first_seq", "flat", "updated_at"
            )),
            listOf(
                // date_modified is scan time, not the file's modification time on the share.
                "ALTER TABLE items ADD COLUMN file_modified_at INTEGER"
            )
        )
    }
}
