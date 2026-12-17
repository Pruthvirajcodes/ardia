package com.ardia.android.browse

import android.view.View
import com.ardia.browser.Capture
import com.ardia.browser.FindResult
import com.ardia.browser.FullscreenVideo
import com.ardia.browser.Page
import com.ardia.browser.PageEvent
import com.ardia.browser.PageRequest
import com.ardia.browser.PageState
import com.ardia.browser.PageTone
import com.ardia.browser.ReadableContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElementZapTest {
    private val ad = ZapNode("div", classes = listOf("ad-slot", "sticky", "third"))
    private val aside = ZapNode("aside", nth = 2)
    private val main = ZapNode("main", id = "content")
    private val body = ZapNode("body")
    private val chain = listOf(ad, aside, main, body)

    @Test
    fun segmentsPreferIdsThenCleanClassesThenPosition() {
        assertEquals("#content", ZapSelector.segment(main))
        assertEquals("div.ad-slot.sticky", ZapSelector.segment(ad))
        assertEquals("aside:nth-of-type(2)", ZapSelector.segment(aside))
        assertEquals("p", ZapSelector.segment(ZapNode("P")))
        assertEquals("span.ok", ZapSelector.segment(ZapNode("span", id = "1bad", classes = listOf("a:b", "ok", "{x}"))))
        assertNull(ZapSelector.segment(body))
        assertNull(ZapSelector.segment(ZapNode("svg:rect")))
    }

    @Test
    fun selectorsWalkUpToTheNearestIdWithoutChildCombinators() {
        assertEquals("#content aside:nth-of-type(2) div.ad-slot.sticky", ZapSelector.build(chain, 0))
        assertEquals("#content aside:nth-of-type(2)", ZapSelector.build(chain, 1))
        assertEquals("#content", ZapSelector.build(chain, 2))
        assertNull(ZapSelector.build(chain, 3))
        assertNull(ZapSelector.build(chain, -1))
    }

    @Test
    fun selectorsStopAtFourSegments() {
        val deep = (1..8).map { ZapNode("div", classes = listOf("level$it")) }
        assertEquals("div.level4 div.level3 div.level2 div.level1", ZapSelector.build(deep, 0))
    }

    @Test
    fun everyBuiltSelectorPassesTheStoreRules() {
        val messy = listOf(
            ZapNode("div", id = "a".repeat(200), classes = listOf("x".repeat(70), "ok_1", "-fine", "--custom", "9no")),
            ZapNode("section", classes = listOf("\u00e9t\u00e9", "\u043a\u043b\u0430\u0441\u0441")),
            ZapNode("article", nth = 7),
        )
        for (depth in messy.indices) {
            val selector = ZapSelector.build(messy, depth) ?: continue
            assertTrue(selector, ZapSelector.isClean(selector))
            assertTrue(selector.all { it.code < 128 })
            assertTrue(selector.toByteArray().size <= ZapSelector.LONGEST)
            listOf('{', '}', ';', '<', '>').forEach { assertFalse(selector, it in selector) }
        }
        assertEquals("article:nth-of-type(7) section div.ok_1.-fine", ZapSelector.build(messy, 0))
    }

    @Test
    fun cleanSelectorsMirrorTheRustValidation() {
        assertTrue(ZapSelector.isClean("div.ad"))
        assertTrue(ZapSelector.isClean("a[href=\"x]y\"]"))
        assertTrue(ZapSelector.isClean("li:nth-of-type(2)"))
        assertFalse(ZapSelector.isClean(""))
        assertFalse(ZapSelector.isClean(" div"))
        assertFalse(ZapSelector.isClean("div{display:block}"))
        assertFalse(ZapSelector.isClean("div;"))
        assertFalse(ZapSelector.isClean("<script>"))
        assertFalse(ZapSelector.isClean("ul > li"))
        assertFalse(ZapSelector.isClean("div\\31"))
        assertFalse(ZapSelector.isClean("@media"))
        assertFalse(ZapSelector.isClean("div/* x */"))
        assertFalse(ZapSelector.isClean("div:not(.a"))
        assertFalse(ZapSelector.isClean("div]"))
        assertFalse(ZapSelector.isClean("a[title='x]"))
        assertFalse(ZapSelector.isClean("div\u00a0p"))
        assertFalse(ZapSelector.isClean("div\tp"))
        assertTrue(ZapSelector.isClean("d".repeat(512)))
        assertFalse(ZapSelector.isClean("d".repeat(513)))
    }

    @Test
    fun widerAndNarrowerMoveThroughUsableAncestors() {
        val session = ZapSession("example.com")
        assertNull(session.selector)
        assertFalse(session.canWider)
        assertEquals("#content aside:nth-of-type(2) div.ad-slot.sticky", session.pick(chain))
        assertFalse(session.canNarrower)
        assertTrue(session.canWider)
        assertEquals("#content aside:nth-of-type(2)", session.wider())
        assertEquals("#content", session.wider())
        assertFalse(session.canWider)
        assertEquals("#content", session.wider())
        assertEquals("#content aside:nth-of-type(2)", session.narrower())
        assertEquals("#content aside:nth-of-type(2) div.ad-slot.sticky", session.narrower())
        assertEquals("#content aside:nth-of-type(2) div.ad-slot.sticky", session.narrower())
    }

    @Test
    fun hidingPushesAnUndoStackThatPopsInReverse() {
        val session = ZapSession("example.com")
        assertFalse(session.canUndo)
        assertNull(session.undo())
        session.hid(session.pick(chain)!!)
        assertNull(session.selector)
        session.pick(listOf(ZapNode("footer"), body))
        session.hid("footer")
        assertEquals(2, session.hiddenCount)
        assertTrue(session.canUndo)
        assertEquals("footer", session.undo())
        assertEquals("#content aside:nth-of-type(2) div.ad-slot.sticky", session.undo())
        assertFalse(session.canUndo)
    }

    @Test
    fun scriptsEmbedSelectorsAsSafeJavaScriptStrings() {
        assertEquals("\"a[title=\\\"x\\\"]\"", ZapScripts.jsString("a[title=\"x\"]"))
        assertEquals("\"\\u003c/script>\\\\\"", ZapScripts.jsString("</script>\\"))
        assertEquals("[\"div.ad\",\"#x\"]", ZapScripts.jsArray(listOf("div.ad", "#x")))
        val hide = ZapScripts.hide(listOf("div.ad"))
        assertTrue(hide.contains("ardia-hidden-elements"))
        assertTrue(hide.contains("setProperty(\"display\", \"none\", \"important\")"))
        assertTrue(hide.endsWith("([\"div.ad\"])"))
        assertTrue(ZapScripts.mark(null).contains("mark(\"\")"))
        listOf(hide, ZapScripts.picker, ZapScripts.POLL, ZapScripts.STOP).forEach { script ->
            assertFalse(script.contains("//"))
            assertFalse(script.contains("/*"))
        }
    }

    private class FakePage(override val id: String, url: String) : Page {
        override val isPrivate: Boolean = false
        val mutableState = MutableStateFlow(PageState(url = url))
        override val state: StateFlow<PageState> = mutableState
        override val view: StateFlow<View?> = MutableStateFlow(null)
        override val request: StateFlow<PageRequest?> = MutableStateFlow(null)
        override val find: StateFlow<FindResult?> = MutableStateFlow(null)
        override val fullscreen: StateFlow<FullscreenVideo?> = MutableStateFlow(null)
        override val events: SharedFlow<PageEvent> = MutableSharedFlow()

        override fun load(url: String) = Unit
        override fun reload() = Unit
        override fun stop() = Unit
        override fun goBack(): Boolean = false
        override fun goForward(): Boolean = false
        override fun find(text: String) = Unit
        override fun findNext() = Unit
        override fun findPrevious() = Unit
        override fun endFind() = Unit
        override fun setPageZoom(zoom: Double) = Unit
        override fun zoomIn() = Unit
        override fun zoomOut() = Unit
        override fun setDesktopSite(enabled: Boolean) = Unit
        override fun download(url: String, fileName: String?) = Unit
        override suspend fun readableContent(): ReadableContent = error("unused")
        override suspend fun snapshot(maxWidth: Int, windowCopy: Boolean): Capture? = null
        override suspend fun sampleTone(topInset: Int, bottomInset: Int): PageTone? = null
        override fun saveState(): ByteArray? = null
        override fun close() = Unit
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun pickerEndsAndStopsPollingWhenLeavingBrowsingForDeckOrStart() = runTest(StandardTestDispatcher()) {
        val page = FakePage("tab-1", "https://example.com/article")
        val surfaces = MutableStateFlow(Surface.Browsing)
        val shownPages = MutableStateFlow<Page?>(page)
        val scripts = ArrayList<String>()
        val controller = ElementZapController(
            scope = backgroundScope,
            surfaces = surfaces,
            shownPages = shownPages,
            elementsProvider = { null },
            notify = {},
            runScript = { _, script, then ->
                scripts.add(script)
                then(null)
            },
        )
        val watcher = controller.watch()
        runCurrent()

        controller.start(page)
        assertNotNull(controller.state.value)
        advanceTimeBy(450)
        val pollsBeforeDeck = scripts.count { it == ZapScripts.POLL }
        assertTrue(pollsBeforeDeck >= 2)

        surfaces.value = Surface.Deck
        runCurrent()
        assertNull(controller.state.value)
        assertTrue(scripts.contains(ZapScripts.STOP))
        val pollsAtDeck = scripts.count { it == ZapScripts.POLL }
        advanceTimeBy(1_000)
        assertEquals(pollsAtDeck, scripts.count { it == ZapScripts.POLL })

        scripts.clear()
        surfaces.value = Surface.Browsing
        runCurrent()
        controller.start(page)
        assertNotNull(controller.state.value)
        advanceTimeBy(250)
        assertTrue(scripts.any { it == ZapScripts.POLL })

        shownPages.value = null
        runCurrent()
        assertNull(controller.state.value)
        assertTrue(scripts.contains(ZapScripts.STOP))
        val pollsAtStart = scripts.count { it == ZapScripts.POLL }
        advanceTimeBy(1_000)
        assertEquals(pollsAtStart, scripts.count { it == ZapScripts.POLL })
        watcher.cancel()
    }
}
