package me.weishu.claudsu.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The rules that turn a GitHub release into something the update card can compare.
 *
 * Kept away from JSON and the network on purpose: these are the decisions that were wrong in every
 * fork of this check, and they can all be settled with a string.
 */
class UpdateApiTest {

    @Test
    fun tagCarriesTheVersionCode() {
        assertEquals(1000031, versionCodeOfTag("v1.0.31-test"))
        assertEquals(1000031, versionCodeOfTag("1.0.31"))
        assertEquals(1000031, versionCodeOfTag("v1.0.31-test-2026"))
        assertEquals(1000100, versionCodeOfTag("v1.0.100"))
        assertEquals(1000000, versionCodeOfTag("v1.0"))
        assertEquals(1000031, versionCodeOfTag("LumiSU-1.0.31"))
    }

    @Test
    fun aTagWithoutUsableNumbersCannotBeCompared() {
        assertEquals(0, versionCodeOfTag(""))
        assertEquals(0, versionCodeOfTag("latest"))
        assertEquals(0, versionCodeOfTag("v1.0.1000"))
        // A date before the version is read as three 4-digit groups, so it is refused
        // rather than compared as a build from the year 2026.
        assertEquals(0, versionCodeOfTag("nightly-2026-12-08-1.0.31"))
    }

    @Test
    fun bodyLinesAreReadOnceAndLooseLy() {
        val body = listOf(
            "Update notes",
            "",
            "- version_code: 1000031",
            "* sha256: ABCDEF",
            "size: 30613040",
            "mandatory: true",
        ).joinToString("\n")
        assertEquals("1000031", metaValue(body, "version_code"))
        assertEquals("ABCDEF", metaValue(body, "sha256"))
        assertEquals("30613040", metaValue(body, "size"))
        assertEquals("true", metaValue(body, "mandatory"))
        assertEquals("", metaValue(body, "download_url"))
        assertEquals("", metaValue("version_code without a colon", "version_code"))
    }

    @Test
    fun theBodyOverridesTheTagOnlyWhenItSaysSomethingUsable() {
        assertEquals(1000031, versionCodeOfGitHubRelease("v1.0.31-test", ""))
        assertEquals(1000031, versionCodeOfGitHubRelease("v1.0.31-test", "version_code: 0"))
        assertEquals(1000100, versionCodeOfGitHubRelease("v1.0.31-test", "version_code: 1000100"))
        assertEquals(0, versionCodeOfGitHubRelease("nightly", ""))
    }
}
