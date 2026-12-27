package com.xern.xrnfit

import com.xern.xrnfit.data.PageCache
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The Health tab was empty without the hub: every answer lived in memory only. */
class PageCacheTest {
    private val dir = Files.createTempDirectory("xrnfit-pages").toFile()

    @After fun clean() {
        dir.deleteRecursively()
    }

    private val path = "api/v1/health/days?from=2026-10-19&to=2026-11-27"

    @Test fun the_last_answer_outlives_the_app_and_a_newer_one_replaces_it() {
        PageCache(File(dir, "pages")).write(path, """{"from":"2026-10-19","to":"2026-11-27","days":[]}""")
        PageCache(File(dir, "pages")).write(path, """{"from":"2026-10-19","to":"2026-11-27","days":[{"date":"2026-11-27","steps":5120}]}""")
        assertEquals("""{"from":"2026-10-19","to":"2026-11-27","days":[{"date":"2026-11-27","steps":5120}]}""", PageCache(File(dir, "pages")).read(path))
        assertNull(PageCache(File(dir, "pages")).read("api/v1/health"))
    }

    @Test fun an_answers_time_lasts_until_the_app_is_updated_and_the_answer_stays() {
        PageCache(File(dir, "pages"), version = 41).write(path, "{}", at = 1_000L)
        assertEquals(1_000L, PageCache(File(dir, "pages"), version = 41).fetchedAt(path))
        val updated = PageCache(File(dir, "pages"), version = 42)
        assertEquals(0L, updated.fetchedAt(path))
        assertEquals("{}", updated.read(path))
        updated.write("api/v1/health", "{}", at = 2_000L)
        assertEquals(2_000L, PageCache(File(dir, "pages"), version = 42).fetchedAt("api/v1/health"))
        assertEquals(0L, PageCache(File(dir, "pages"), version = 42).fetchedAt(path))
    }

    @Test fun it_keeps_the_newest_answers_and_signing_out_clears_them() {
        val cache = PageCache(File(dir, "pages"), keep = 3)
        (1..5).forEach { i ->
            cache.write("api/v1/health/steps?day=$i", "{}")
            Thread.sleep(15)
        }
        assertEquals(3, File(dir, "pages").listFiles { f -> f.name.endsWith(".json") }!!.size)
        assertEquals("{}", cache.read("api/v1/health/steps?day=5"))
        assertNull(cache.read("api/v1/health/steps?day=1"))
        cache.clear()
        assertNull(cache.read("api/v1/health/steps?day=5"))
    }
}
