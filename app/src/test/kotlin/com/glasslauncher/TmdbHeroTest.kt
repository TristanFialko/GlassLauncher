package com.glasslauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TmdbHeroTest {
    @Test fun appleFeedReadsLargeArtworkAndOnlyTheM4vEnclosure() {
        val json = """{"feed":{"entry":[{"im:name":{"label":"Glass Test"},"im:image":[{"label":"https://is1-ssl.mzstatic.com/image/thumb/Video/test/115x170bb.png"}],"im:artist":{"label":"A Director"},"category":{"attributes":{"label":"Drama"}},"link":[{"attributes":{"rel":"alternate","type":"text/html","href":"https://itunes.apple.com/us/movie/1"}},{"attributes":{"rel":"enclosure","type":"video/x-m4v","href":"https://video-ssl.itunes.apple.com/trailer.m4v"}}]}]}}"""

        val movie = TmdbHero.parseAppleFeed(json).single()
        assertEquals("Glass Test", movie.title)
        assertEquals("Drama · A Director", movie.subtitle)
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/Video/test/600x900bb.png", movie.artworkUrl)
        assertEquals("https://video-ssl.itunes.apple.com/trailer.m4v", movie.trailerUrl)
    }

    @Test fun nonVideoLinksNeverBecomeTrailerPreviews() {
        val json = """{"feed":{"entry":[{"im:name":{"label":"Glass Test"},"im:image":[{"label":"https://is1-ssl.mzstatic.com/image/thumb/Video/test/115x170bb.png"}],"link":[{"attributes":{"rel":"enclosure","type":"text/html","href":"https://itunes.apple.com/us/movie/1"}}]}]}}"""

        assertNull(TmdbHero.parseAppleFeed(json).single().trailerUrl)
    }
}
