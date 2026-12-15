package io.github.jpbaking.smsgateway.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SemVerTest {
    @Test
    fun parsesReleaseAndPreReleaseTags() {
        val stable = SemVer.parseOrNull("v1.2.3")
        assertNotNull(stable)
        assertEquals(SemVer(1, 2, 3), stable)

        val alpha = SemVer.parseOrNull("v0.1.0-alpha.1")
        assertEquals(SemVer(0, 1, 0, listOf("alpha", "1")), alpha)

        val debug = SemVer.parseOrNull("0.1.0-dev-debug")
        assertEquals(SemVer(0, 1, 0, listOf("dev-debug")), debug)

        val withBuild = SemVer.parseOrNull("1.0.0+20261215")
        assertEquals(SemVer(1, 0, 0), withBuild)

        assertNull(SemVer.parseOrNull("not-a-version"))
        assertNull(SemVer.parseOrNull("1.0"))
        assertNull(SemVer.parseOrNull("1.0.0-alpha..1"))
    }

    @Test
    fun comparesCoreVersionsAndPreReleases() {
        assertTrue(SemVer.isNewer("v1.0.0", "0.9.9"))
        assertTrue(SemVer.isNewer("v1.2.0", "1.1.9"))
        assertTrue(SemVer.isNewer("v1.2.3", "1.2.2"))
        assertFalse(SemVer.isNewer("v1.2.3", "1.2.3"))
        assertFalse(SemVer.isNewer("v1.2.2", "1.2.3"))

        // Published release is newer than pre-release / dev / debug of the same core version.
        assertTrue(SemVer.isNewer("v0.1.0", "0.1.0-dev"))
        assertTrue(SemVer.isNewer("v0.1.0", "0.1.0-dev-debug"))
        assertTrue(SemVer.isNewer("v0.1.0", "0.1.0-alpha.1"))
        assertTrue(SemVer.isNewer("v0.1.0", "0.1.0-beta.2"))
        assertFalse(SemVer.isNewer("v0.1.0-alpha.1", "0.1.0"))

        // Pre-release ordering.
        assertTrue(SemVer.isNewer("0.1.0-alpha.2", "0.1.0-alpha.1"))
        assertTrue(SemVer.isNewer("0.1.0-alpha.10", "0.1.0-alpha.2"))
        assertTrue(SemVer.isNewer("0.1.0-beta.1", "0.1.0-alpha.9"))
    }

    @Test
    fun detectsMajorUpgradesConservatively() {
        // Same major version -> non-major (eligible for opt-in auto-update).
        assertFalse(SemVer.isMajorUpgrade("v0.1.0", "0.1.0-dev"))
        assertFalse(SemVer.isMajorUpgrade("v0.2.0", "0.1.0"))
        assertFalse(SemVer.isMajorUpgrade("v1.2.1", "1.2.0"))
        assertFalse(SemVer.isMajorUpgrade("v1.3.0", "1.2.9"))
        assertFalse(SemVer.isMajorUpgrade("v1.0.0", "1.0.0"))

        // Major version bump -> requires manual user trigger.
        assertTrue(SemVer.isMajorUpgrade("v1.0.0", "0.9.0"))
        assertTrue(SemVer.isMajorUpgrade("v2.0.0", "1.9.9"))
        assertTrue(SemVer.isMajorUpgrade("v3.1.0", "1.0.0"))

        // Unparseable versions conservatively treated as major.
        assertTrue(SemVer.isMajorUpgrade("custom", "1.0.0"))
        assertTrue(SemVer.isMajorUpgrade("v1.2.0", "custom"))
    }
}
