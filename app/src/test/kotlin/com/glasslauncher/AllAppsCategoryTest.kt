package com.glasslauncher

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class AllAppsCategoryTest {
    @Test fun classifiesStreamingMusicAndGamesWithoutMatchingSystemTvSettings() {
        assertEquals("Streaming", AllAppsView.classifyCategory("Google TV", "com.google.android.videos"))
        assertEquals("Music & Audio", AllAppsView.classifyCategory("Spotify", "com.spotify.tv.android"))
        assertEquals("Games", AllAppsView.classifyCategory("Example", "com.example.game", ApplicationInfo.CATEGORY_GAME))
        assertEquals("Utilities", AllAppsView.classifyCategory("Settings", "com.android.tv.settings"))
    }
}
