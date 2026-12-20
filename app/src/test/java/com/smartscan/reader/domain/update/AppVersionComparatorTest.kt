package com.smartscan.reader.domain.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionComparatorTest {

    @Test
    fun parsesStandardAndPrefixedVersions() {
        assertEquals(SemanticVersion(1, 1, 0), AppVersionComparator.parse("v1.1.0"))
        assertEquals(SemanticVersion(2, 0, 5), AppVersionComparator.parse("V2.0.5"))
        assertEquals(SemanticVersion(1, 2, 0), AppVersionComparator.parse("1.2"))
        assertEquals(SemanticVersion(1, 2, 0, "beta.1"), AppVersionComparator.parse("v1.2.0-beta.1"))
        assertNull(AppVersionComparator.parse("invalid-tag"))
        assertNull(AppVersionComparator.parse(""))
    }

    @Test
    fun comparesSemanticVersionsAccurately() {
        assertTrue(AppVersionComparator.isNewer("v1.1.0", "1.0.0"))
        assertTrue(AppVersionComparator.isNewer("v1.10.0", "1.2.9"))
        assertTrue(AppVersionComparator.isNewer("v2.0.0", "1.99.99"))
        assertFalse(AppVersionComparator.isNewer("v1.1.0", "1.1.0"))
        assertFalse(AppVersionComparator.isNewer("v1.0.9", "1.1.0"))
    }

    @Test
    fun stableReleaseIsNewerThanPreReleaseOfSameVersion() {
        assertTrue(AppVersionComparator.isNewer("v1.2.0", "1.2.0-beta.2"))
        assertFalse(AppVersionComparator.isNewer("v1.2.0-beta.1", "1.2.0"))
        assertTrue(AppVersionComparator.compare("v1.2.0-beta.10", "v1.2.0-beta.2") > 0)
        assertEquals("1.1.0", AppVersionComparator.normalizeVersionLabel("v1.1.0"))
    }
}
