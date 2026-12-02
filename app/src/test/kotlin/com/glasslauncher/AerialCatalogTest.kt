package com.glasslauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AerialCatalogTest {
    @Test fun modernFeedChooses1080H264BeforeHEVC() {
        val entries = AerialCatalog.parseFeed(
            """{"assets":[{"id":"modern-1","accessibilityLabel":"Coast","url-1080-H264":"https://sylvan.apple.com/Videos/coast_2K_AVC.mov","url-1080-SDR":"https://sylvan.apple.com/Aerials/2x/Videos/coast_2K_HEVC.mov","url-4K-SDR":"https://sylvan.apple.com/Aerials/2x/Videos/coast_4K_HEVC.mov"}]}""",
            "Apple TV Aerial",
        )
        assertEquals(1, entries.size)
        assertEquals("Coast", entries.single().title)
        assertEquals("https://sylvan.apple.com/Videos/coast_2K_AVC.mov", entries.single().videoUrl)
    }

    @Test fun classicFeedFlattensAutumnResourcesGroupsAndKeepsAppleHttpVideos() {
        val entries = AerialCatalog.parseFeed(
            """[{"id":"group","assets":[{"id":"classic-1","url":"http://a1.phobos.apple.com/us/r1000/classic.mov","accessibilityLabel":"Greenland","timeOfDay":"day","type":"video"}]}]""",
            "Classic Apple TV Aerial",
        )
        assertEquals(1, entries.size)
        assertEquals("apple_aerial_classic-1", entries.single().id)
        assertEquals("Greenland", entries.single().title)
        assertEquals("http://a1.phobos.apple.com/us/r1000/classic.mov", entries.single().videoUrl)
        assertTrue(entries.single().subtitle.contains("H.264"))
    }

    @Test fun videoUrlsAreRestrictedToTheTwoAppleFeedHosts() {
        assertTrue(AerialCatalog.isAllowedAppleUrl("http://a1.phobos.apple.com/video.mov"))
        assertTrue(AerialCatalog.isAllowedAppleUrl("https://sylvan.apple.com/video.mov"))
        assertFalse(AerialCatalog.isAllowedAppleUrl("http://example.com/video.mov"))
        assertFalse(AerialCatalog.isAllowedAppleUrl("https://sylvan.apple.com.example.com/video.mov"))
    }
}
