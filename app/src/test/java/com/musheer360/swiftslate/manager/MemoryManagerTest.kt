package com.musheer360.swiftslate.manager

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MemoryManagerTest {

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        context.getSharedPreferences(MemoryManager.PREFS_NAME, 0).edit().clear().commit()
    }

    private fun manager(): MemoryManager =
        MemoryManager(ApplicationProvider.getApplicationContext<Application>())

    @Test
    fun recordAndReload_persistsAcrossInstances() {
        manager().recordTurn("how are you", "aap kaise ho")
        val loaded = manager().getHistory()
        assertEquals(1, loaded.size)
        assertEquals("how are you", loaded[0].input)
        assertEquals("aap kaise ho", loaded[0].output)
    }

    @Test
    fun clear_removesAllTurns() {
        val m = manager()
        m.recordTurn("hi", "hello")
        m.clear()
        assertTrue(m.getHistory().isEmpty())
        assertEquals(0, m.count())
    }

    @Test
    fun history_keepsMostRecentTurnsWithinLimit() {
        val m = manager()
        for (i in 1..30) {
            m.recordTurn("in$i", "out$i")
        }
        val history = m.getHistory()
        assertEquals(MemoryManager.DEFAULT_MAX_TURNS, history.size)
        assertEquals("in11", history.first().input)
        assertEquals("in30", history.last().input)
    }

    @Test
    fun blankTurnsAreIgnored() {
        val m = manager()
        m.recordTurn("   ", "ok")
        m.recordTurn("ok", "  ")
        assertEquals(0, m.count())
    }
}
