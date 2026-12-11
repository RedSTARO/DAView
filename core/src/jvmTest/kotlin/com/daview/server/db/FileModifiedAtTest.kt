package com.daview.server.db

import com.daview.server.ServerContext
import com.daview.server.api.BackupOptions
import com.daview.server.api.applyBackup
import com.daview.server.api.backupChunks
import com.daview.shared.api.DaViewJson
import com.daview.shared.model.BackupFileDto
import com.daview.shared.model.ItemKind
import com.daview.shared.model.MediaItemDto
import com.daview.shared.model.ScrapeStatus
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FileModifiedAtTest {
    private val dir = createTempDirectory("daview-file-time-test")
    private val movie = MediaItemDto(id = "film", libraryId = "lib", kind = ItemKind.MOVIE, name = "Film")
    private val fileTime = 1_720_000_000_123L
    private val scanTime = 1_730_000_000_456L

    @AfterTest
    fun tearDown() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `upgrading from schema 19 leaves file time unknown until a new scan`() {
        Database(JdbcSqlDatabase(dir)).use { old ->
            old.transaction { connection ->
                connection.statement("ALTER TABLE items DROP COLUMN file_modified_at").use { it.executeUpdate() }
                connection.statement("UPDATE schema_version SET version = 19").use { it.executeUpdate() }
                connection.statement(
                    "INSERT INTO items(id, library_id, kind, name, date_modified, scrape_status) " +
                        "VALUES ('film', 'lib', 'MOVIE', 'Film', ?, 'UNMATCHED')"
                ).use { it.setLong(1, scanTime); it.executeUpdate() }
            }
        }
        Database(JdbcSqlDatabase(dir)).use { upgraded ->
            val repository = Repository(upgraded)
            val old = assertNotNull(repository.itemRecord(movie.id))
            assertNull(old.fileModifiedAt)
            assertNull(repository.scannedRows("lib").single().fileModifiedAt)
            assertEquals(scanTime, old.dateModified)

            repository.upsertScannedItems(listOf(ItemRecord(movie, dateModified = scanTime + 1, fileModifiedAt = fileTime)))
        }
        Database(JdbcSqlDatabase(dir)).use { reopened ->
            val repository = Repository(reopened)
            val scanned = assertNotNull(repository.itemRecord(movie.id))
            assertEquals(fileTime, scanned.fileModifiedAt)
            assertEquals(fileTime, repository.scannedRows("lib").single().fileModifiedAt)
            assertEquals(scanTime + 1, scanned.dateModified)
            assertEquals(ScrapeStatus.UNMATCHED, scanned.dto.scrapeStatus)
        }
    }

    @Test
    fun `a full backup restores file time and an older backup restores unknown`() {
        val backupText = ServerContext(dir.resolve("source")).use { source ->
            source.repository.upsertScannedItems(listOf(ItemRecord(movie, dateModified = scanTime, fileModifiedAt = fileTime)))
            backupChunks(source, BackupOptions()).joinToString("")
        }
        ServerContext(dir.resolve("target")).use { target ->
            val backup = DaViewJson.decodeFromString(BackupFileDto.serializer(), backupText)
            assertEquals(fileTime, backup.items.single().fileModifiedAt)
            target.repository.upsertItem(ItemRecord(movie, fileModifiedAt = fileTime - 1))
            applyBackup(target, backup)
            val restored = assertNotNull(target.repository.itemRecord(movie.id))
            assertEquals(fileTime, restored.fileModifiedAt)
            assertEquals(scanTime, restored.dateModified)

            val legacy = DaViewJson.decodeFromString(BackupFileDto.serializer(), """
                {"format":"daview-backup","version":1,"items":[
                  {"item":{"id":"film","libraryId":"lib","kind":"movie","name":"Film"},"dateModified":123}
                ]}
            """.trimIndent())
            assertNull(legacy.items.single().fileModifiedAt)
            applyBackup(target, legacy)
            val fromLegacy = assertNotNull(target.repository.itemRecord(movie.id))
            assertNull(fromLegacy.fileModifiedAt)
            assertEquals(123L, fromLegacy.dateModified)
        }
    }
}
