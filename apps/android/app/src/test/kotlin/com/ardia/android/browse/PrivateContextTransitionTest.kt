package com.ardia.android.browse

import com.ardia.android.ui.SearchWarmKey
import com.ardia.android.ui.needsLocalSuggest
import com.ardia.browser.NightShadeMode
import com.ardia.browser.PageDownload
import com.ardia.mobile.Tab
import com.ardia.mobile.TabOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateContextTransitionTest {
    private class MemoryDarkSites : AdaptiveDarkSites {
        override fun globalMode() = NightShadeMode.Disabled
        override fun choice(url: String) = SiteDarkChoice.Default
        override fun toggle(url: String) = false
        override fun reset(site: String) = false
    }

    private fun privateTab(id: String, lastActiveMs: Long) = Tab(
        id = id,
        url = "https://$id.example/",
        title = id,
        createdMs = 1L,
        lastActiveMs = lastActiveMs,
        archivedAtMs = null,
        position = 0.0,
        isPrivate = true,
        spaceId = null,
        faviconUrl = null,
        themeColor = null,
        snapshotFile = null,
        origin = TabOrigin.TYPED,
        receivedKey = null,
        receivedFromDevice = null,
        pinnedKey = null,
    )

    @Test
    fun closingLastPrivateTabClearsNightShadeOverrideAndPendingPrivateDownloads() {
        var privatesOpen = true
        val shade = NightShadeController(MemoryDarkSites()) { privatesOpen }
        val downloads = PendingDownloads()
        var blockingEnded = false
        var readingEnded = false

        shade.setSite(true, "secret.example", isPrivate = true)
        downloads.offer(PageDownload("https://secret.example/a.pdf", "a.pdf", "application/pdf", 10L, null, null, null, isPrivate = true))
        downloads.offer(PageDownload("https://public.example/b.pdf", "b.pdf", "application/pdf", 10L, null, null, null, isPrivate = false))

        assertFalse(PrivateSessionRules.endsAfterClosingTab(closedWasPrivate = true, remainingPrivateCount = 1))
        assertFalse(PrivateSessionRules.endsAfterClosingTab(closedWasPrivate = false, remainingPrivateCount = 0))
        assertTrue(PrivateSessionRules.endsAfterClosingTab(closedWasPrivate = true, remainingPrivateCount = 0))

        PrivateSessionRules.clearAll(
            endBlocking = { blockingEnded = true },
            forgetDownloads = { downloads.dropWhere { it.isPrivate } },
            endReading = { readingEnded = true },
            endNightShade = shade::privateBrowsingEnded,
        )

        assertTrue(blockingEnded)
        assertTrue(readingEnded)
        assertEquals(NightShadeMode.Disabled, shade.mode("secret.example", isPrivate = true))
        assertEquals("https://public.example/b.pdf", downloads.head.value?.url)
        assertEquals(1, downloads.size)
    }

    @Test
    fun privateDeckOrderMatchesRecencySwipeLineAfterReselectingOldestTab() {
        val oldest = privateTab("oldest", lastActiveMs = 300L)
        val middle = privateTab("middle", lastActiveMs = 100L)
        val newest = privateTab("newest", lastActiveMs = 200L)
        val recencyOrder = listOf(middle, newest, oldest)
        val deckTabs = orderedTabsFor(recencyOrder, privately = true)
        val swipeTabs = SwipeLine.frozen(deckTabs, null) { it.id }

        assertEquals(listOf("middle", "newest", "oldest"), deckTabs.map { it.id })
        assertEquals(deckTabs.map { it.id }, swipeTabs.map { it.id })
    }

    @Test
    fun switchingSearchToIncognitoInvalidatesWarmKeyAndDropsRemoteRows() {
        val regular = SearchWarmKey(query = "weather", incognito = false, preventInline = false)
        val incognito = SearchWarmKey(query = "weather", incognito = true, preventInline = false)

        assertFalse(needsLocalSuggest(warmedFor = regular, current = regular, hasRemoteRows = false))
        assertTrue(needsLocalSuggest(warmedFor = regular, current = incognito, hasRemoteRows = false))
        assertTrue(needsLocalSuggest(warmedFor = regular, current = incognito, hasRemoteRows = true))
        assertTrue(needsLocalSuggest(warmedFor = regular, current = regular, hasRemoteRows = true))
        assertFalse(needsLocalSuggest(warmedFor = incognito, current = incognito, hasRemoteRows = false))
    }
}
