package com.asmahood.sous.data

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.recipe.RecipePhotos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
class BackupRulesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private data class Rule(val section: String, val tag: String, val domain: String, val path: String)

    /** Reads every include/exclude, tagged with its enclosing section (or the root tag). */
    private fun rules(xmlRes: Int): List<Rule> {
        val parser = context.resources.getXml(xmlRes)
        val rules = mutableListOf<Rule>()
        var section = ""
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "include", "exclude" -> rules += Rule(
                    section = section,
                    tag = parser.name,
                    domain = parser.getAttributeValue(null, "domain"),
                    path = parser.getAttributeValue(null, "path"),
                )
                else -> section = parser.name
            }
        }
        return rules
    }

    /** What both rule files must back up, derived from the real file names. */
    private val expectedIncludes: Set<Pair<String, String>> by lazy {
        val settingsFile = context.preferencesDataStoreFile("settings")
        val settingsPath = settingsFile.relativeTo(context.filesDir).invariantSeparatorsPath
        setOf(
            "database" to SousDatabase.NAME,
            "database" to "${SousDatabase.NAME}-wal",
            "file" to settingsPath,
        )
    }

    private fun assertBacksUpDataButNotPhotos(rules: List<Rule>) {
        val includes = rules.filter { it.tag == "include" }.map { it.domain to it.path }.toSet()
        assertEquals(expectedIncludes, includes)
        // Photos live under files/photos/; no include may cover that directory.
        val photos = "${RecipePhotos.DIRECTORY}/recipe.jpg"
        assertFalse(
            rules.any { it.tag == "include" && it.domain == "file" && covers(it.path, photos) },
        )
    }

    private fun covers(includePath: String, file: String): Boolean {
        val dir = includePath.trimEnd('/')
        return dir == "." || dir.isEmpty() || file == dir || file.startsWith("$dir/")
    }

    @Test
    fun `data extraction rules back up database and settings in both sections`() {
        val rules = rules(R.xml.data_extraction_rules)
        val sections = rules.groupBy { it.section }
        assertEquals(setOf("cloud-backup", "device-transfer"), sections.keys)
        sections.values.forEach(::assertBacksUpDataButNotPhotos)
    }

    @Test
    fun `legacy backup rules back up database and settings`() {
        val rules = rules(R.xml.backup_rules)
        assertTrue(rules.all { it.section == "full-backup-content" })
        assertBacksUpDataButNotPhotos(rules)
    }

    @Test
    fun `backup is allowed in the manifest`() {
        assertTrue(context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
    }
}
