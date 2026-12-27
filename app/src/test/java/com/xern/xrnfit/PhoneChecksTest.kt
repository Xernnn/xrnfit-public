package com.xern.xrnfit

import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The checks on every resume moved to a background thread, but the companion device manager was
 * still asked for the watch's association on the main thread, right after them.
 */
class PhoneChecksTest {
    @Test fun every_check_is_asked_off_the_calling_thread() = runBlocking {
        val main = Executors.newSingleThreadExecutor { Thread(it, "pretend-main") }.asCoroutineDispatcher()
        val io = Executors.newSingleThreadExecutor { Thread(it, "pretend-io") }.asCoroutineDispatcher()
        val askedOn = mutableListOf<String>()
        fun <T> asked(value: T): T = value.also { synchronized(askedOn) { askedOn += Thread.currentThread().name.substringBefore(" @") } }
        val checks = withContext(main) { phoneChecks(io, { asked(false) }, { asked(true) }, { asked(true) }) }
        assertEquals(PhoneChecks(autostartOff = true, batteryRestricted = true, watchUnlinked = true), checks)
        assertEquals(listOf("pretend-io", "pretend-io", "pretend-io"), askedOn)
        main.close()
        io.close()
    }
}
