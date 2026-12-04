package edu.wisc.maplens.live

import java.io.File

/**
 * The raw sensor recordings of Live walks (`trace-*.csv`, #76). About 10 KB a second of walking,
 * so only the newest [KEEP] are kept: the rest are deleted each time a new walk starts.
 */
object TraceFiles {
    /** How many recordings stay on the phone. */
    const val KEEP = 20

    private val NAME = Regex("""trace-.+\.csv""")

    /**
     * A new recording's file in [dir] for a walk started at [stamp]; a second walk in the same
     * second gets `-2`, `-3`, … so it never overwrites the first.
     */
    fun newFile(dir: File, stamp: String): File {
        var file = File(dir, "trace-$stamp.csv")
        var n = 2
        while (file.exists()) file = File(dir, "trace-$stamp-${n++}.csv")
        return file
    }

    /** The recordings in [dir], newest first (last written, then name). */
    fun list(dir: File): List<File> =
        dir.listFiles { f -> f.isFile && NAME.matches(f.name) }.orEmpty()
            .sortedWith(
                compareByDescending<File> { it.lastModified() }.thenByDescending { it.name },
            )

    /**
     * Deletes all but the newest [keep] recordings in [dir]; other files are never touched.
     * Returns the files deleted.
     */
    fun prune(dir: File, keep: Int = KEEP): List<File> =
        list(dir).drop(keep.coerceAtLeast(0)).filter { it.delete() }
}
