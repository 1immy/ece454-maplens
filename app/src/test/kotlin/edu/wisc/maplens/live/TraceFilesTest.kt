package edu.wisc.maplens.live

import java.io.File
import java.io.StringWriter
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TraceFilesTest {
    private val dir: File = Files.createTempDirectory("traces").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    /** A recording written [minute] minutes into the day, so newer means later. */
    private fun trace(minute: Int): File =
        File(dir, "trace-20261203-%04d00.csv".format(minute)).apply {
            writeText("timestamp_ns,type,v0,v1,v2,v3,label\n")
            setLastModified(1_800_000_000_000L + minute * 60_000L)
        }

    @Test
    fun `keeps only the newest recordings and deletes the rest`() {
        val all = (1..25).map { trace(it) }
        val deleted = TraceFiles.prune(dir, keep = 20)
        assertEquals(all.take(5).map { it.name }.toSet(), deleted.map { it.name }.toSet())
        assertEquals(all.drop(5).map { it.name }.toSet(), dir.list()!!.toSet())
    }

    @Test
    fun `the default keeps twenty`() {
        repeat(23) { trace(it) }
        TraceFiles.prune(dir)
        assertEquals(TraceFiles.KEEP, TraceFiles.list(dir).size)
        assertEquals(20, TraceFiles.KEEP)
    }

    @Test
    fun `newest is by time written, not by name`() {
        val old = trace(1)
        val renamed = File(dir, "trace-00000000-000000.csv").apply {
            writeText("x\n")
            setLastModified(old.lastModified() + 60_000L)
        }
        TraceFiles.prune(dir, keep = 1)
        assertEquals(listOf(renamed.name), dir.list()!!.toList())
    }

    @Test
    fun `fewer than the limit deletes nothing`() {
        repeat(3) { trace(it) }
        assertTrue(TraceFiles.prune(dir, keep = 20).isEmpty())
        assertEquals(3, dir.list()!!.size)
    }

    @Test
    fun `session logs and other files are never deleted`() {
        repeat(4) { trace(it) }
        val session = File(dir, "session-20261203-101500-live-3418.csv").apply { writeText("x") }
        val meta = File(dir, "trace-20261203-000100.json").apply { writeText("{}") }
        TraceFiles.prune(dir, keep = 1)
        assertTrue(session.exists())
        assertTrue(meta.exists())
        assertEquals(1, TraceFiles.list(dir).size)
    }

    @Test
    fun `a second walk in the same second gets its own file`() {
        val first = TraceFiles.newFile(dir, "20261203-101500").apply { writeText("a") }
        val second = TraceFiles.newFile(dir, "20261203-101500")
        assertEquals("trace-20261203-101500.csv", first.name)
        assertEquals("trace-20261203-101500-2.csv", second.name)
    }

    @Test
    fun `the session log names the walk's recording`() {
        val out = StringWriter()
        SessionLog(out).apply {
            start(0L, "live", "3418", 0.0, 25.0)
            trace(0L, "trace-20261203-101500.csv")
        }
        val rows = out.toString().trim().lines()
        val trace = rows[2].split(",")
        assertEquals("trace", trace[1])
        assertEquals("trace-20261203-101500.csv", trace[2])
        assertEquals(SessionLog.HEADER.split(",").size, trace.size)
    }
}
