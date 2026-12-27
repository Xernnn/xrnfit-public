package com.xern.xrnfit

import com.xern.xrnfit.data.HubDocs
import com.xern.xrnfit.data.PageCache
import com.xern.xrnfit.data.Marked
import com.xern.xrnfit.data.Unreachable
import com.xern.xrnfit.sync.RankedDay
import com.xern.xrnfit.sync.Shown
import com.xern.xrnfit.sync.TodayState
import com.xern.xrnfit.sync.momentsPending
import com.xern.xrnfit.sync.topBefore
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Moments asked for every year again after each upload, through a Hub of its own, and kept the top
 * 10 only when the whole run went through: one year timing out made every later upload ask for
 * every year again.
 */
class MomentsTopTest {
    private val dir = Files.createTempDirectory("xrnfit-moments").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val today = LocalDate.of(2026, 12, 16)
    private val asked = mutableListOf<String>()
    private var down = setOf<Int>()

    @After fun clean() {
        scope.cancel()
        dir.deleteRecursively()
    }

    /** Each year's best day is 1 March with 10,000 steps and a thousand a year more. */
    private fun answer(path: String): String {
        val year = path.substringAfter("from=").take(4).toInt()
        if (year in down) throw Unreachable()
        val steps = 10_000 + (year - 2022) * 1_000
        return """{"from":"$year-01-01","to":"$year-12-31","days":[{"date":"$year-03-01","steps":$steps},{"date":"$year-03-02","steps":100}]}"""
    }

    private fun docs() = HubDocs(
        ask = { path ->
            synchronized(asked) { asked += path }
            answer(path)
        },
        disk = PageCache(File(dir, "pages")),
        scope = scope,
        clock = { 1_800_000_000_000L },
        today = { today },
    )

    @Test fun a_year_that_fails_keeps_the_years_that_came() = runBlocking {
        down = setOf(2024)
        val first = LocalDate.of(2022, 5, 1)
        assertThrows(Unreachable::class.java) { runBlocking { topBefore(docs(), first, today) } }
        // 2022 to 2026: every year was asked for, the one after the failure too.
        assertEquals(5, asked.size)
        down = emptySet()
        asked.clear()
        // After a restart, only the year that didn't come.
        val top = topBefore(docs(), first, today)!!
        assertEquals(listOf("api/v1/health/days?from=2024-01-01&to=2024-12-31"), asked)
        assertEquals(RankedDay("2026-03-01", 14_000.0), top.first())
        assertEquals(10, top.size)
    }

    @Test fun moments_runs_without_an_upload_only_when_something_is_due() {
        val built = TodayState(day = today.toString(), topBuilt = today.toString(), marked = Marked(), weekRecap = "2026-12-07")
        // Wednesday afternoon, today's figures and top 10 in: nothing to do.
        assertFalse(momentsPending(built, LocalDateTime.of(2026, 12, 16, 15, 0)))
        // A new day.
        assertTrue(momentsPending(built, LocalDateTime.of(2026, 12, 17, 0, 5)))
        // The top 10 not built today.
        assertTrue(momentsPending(built.copy(topBuilt = "2026-12-15"), LocalDateTime.of(2026, 12, 16, 15, 0)))
        // Sunday from 20:00, this week's recap not sent yet; once sent, nothing.
        val sunday = TodayState(day = "2026-12-20", topBuilt = "2026-12-20", weekRecap = "2026-12-07")
        assertTrue(momentsPending(sunday, LocalDateTime.of(2026, 12, 20, 20, 30)))
        assertFalse(momentsPending(sunday.copy(weekRecap = "2026-12-14"), LocalDateTime.of(2026, 12, 20, 20, 30)))
    }

    @Test fun the_same_day_steps_and_goal_draw_nothing_again() {
        val shown = Shown()
        assertTrue(shown.changed("2026-12-16", 4200.0, 10_000))
        assertFalse(shown.changed("2026-12-16", 4200.0, 10_000))
        assertTrue(shown.changed("2026-12-16", 4300.0, 10_000))
        assertTrue(shown.changed("2026-12-16", 4300.0, 12_000))
        assertTrue(shown.changed("2026-12-17", 4300.0, 12_000))
        assertFalse(shown.changed("2026-12-17", 4300.0, 12_000))
    }
}
