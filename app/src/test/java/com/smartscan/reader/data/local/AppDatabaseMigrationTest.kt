package com.smartscan.reader.data.local

import com.smartscan.reader.domain.branding.AppIconOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDatabaseMigrationTest {

    @Test
    fun databaseVersionIsTwoWithCompleteMigration1To2Sql() {
        assertEquals(2, AppDatabase.SCHEMA_VERSION)
        val sql = AppDatabase.MIGRATION_1_2_SQL
        assertEquals(6, sql.size)
        assertTrue(sql.contains("ALTER TABLE pages ADD COLUMN qualityScore INTEGER NOT NULL DEFAULT -1"))
        assertTrue(sql.contains("ALTER TABLE pages ADD COLUMN qualityIssues TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql.contains("ALTER TABLE documents ADD COLUMN docCategory TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql.contains("ALTER TABLE documents ADD COLUMN aiSummary TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql.contains("ALTER TABLE documents ADD COLUMN cloudSyncStatus TEXT NOT NULL DEFAULT 'LOCAL_ONLY'"))
        assertTrue(sql.contains("ALTER TABLE documents ADD COLUMN cloudRemotePath TEXT NOT NULL DEFAULT ''"))
        assertEquals(1, AppDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, AppDatabase.MIGRATION_1_2.endVersion)
    }

    @Test
    fun appIconOptionsDefineUniqueLauncherAliasesAndSafeDefault() {
        val entries = AppIconOption.entries
        assertEquals(5, entries.size)
        assertEquals(AppIconOption.DEFAULT_MRC_STUDY, AppIconOption.fromName(null))
        assertEquals(AppIconOption.DEFAULT_MRC_STUDY, AppIconOption.fromName("unknown_icon"))
        assertEquals(AppIconOption.OBSIDIAN_CRIMSON, AppIconOption.fromName("obsidian_crimson"))
        assertEquals(AppIconOption.SAPPHIRE_SCARLET, AppIconOption.fromName("SAPPHIRE_SCARLET"))

        val aliases = entries.map { it.aliasRelativeClassName }.toSet()
        assertEquals(entries.size, aliases.size)
        entries.forEach { option ->
            assertTrue(option.aliasRelativeClassName.startsWith(".Launcher"))
        }
    }
}
