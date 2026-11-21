package com.xern.xrnfit

import com.xern.xrnfit.data.fileLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.File
import kotlin.concurrent.thread

/** Every caller makes its own store object, so a store's lock has to belong to its file, not to the object. */
class FileLockTest {
    @Test fun two_stores_of_one_file_share_its_lock_and_another_file_has_its_own() {
        val dir = File(System.getProperty("java.io.tmpdir"), "xrnfit-locks")
        assertSame(fileLock(File(dir, "stress.json")), fileLock(File(File(dir, "."), "stress.json")))
        assertNotSame(fileLock(File(dir, "stress.json")), fileLock(File(dir, "weighings.json")))
    }

    // The read-modify-write the stores do, from two threads each with its own "store": nothing is lost.
    @Test fun read_modify_write_under_the_file_lock_loses_nothing() {
        val file = File.createTempFile("xrnfit-lock", ".txt").apply { writeText("") }
        try {
            fun add(line: String) = synchronized(fileLock(File(file.path))) {
                val now = file.readText()
                Thread.yield()
                file.writeText(now + line + "\n")
            }
            val threads = (1..2).map { t -> thread { repeat(200) { add("$t-$it") } } }
            threads.forEach { it.join() }
            assertEquals(400, file.readLines().count { it.isNotEmpty() })
        } finally {
            file.delete()
        }
    }
}
