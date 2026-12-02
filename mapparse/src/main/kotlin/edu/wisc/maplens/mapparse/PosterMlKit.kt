package edu.wisc.maplens.mapparse

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Poster text with ML Kit's on-device recognizer (the bundled Latin model: it ships inside the
 * APK, so it works offline with no Play services download). It reads a whole 2000 px poster in
 * well under a second on a Pixel 7a, where the PP-OCR networks took 12-15 s.
 *
 * Its lines are turned into [PosterReading]s the way the rest of the parser expects:
 * - a line that is one room number ("3540B") is one reading;
 * - a row of room numbers ("3442 3440 3438") gives one reading per room, each with its own box;
 * - anything else (the AED legend, street names, "EXIT") stays one reading of the whole line,
 *   so the legend's room list is never taken for rooms on the plan.
 *
 * Call off the main thread: it blocks on ML Kit's task.
 */
internal object PosterMlKit {
    private val recognizer by lazy {
        TextRecognition.getClient(
            TextRecognizerOptions.DEFAULT_OPTIONS
        )
    }

    /**
     * Everything the parser reads on [poster] ([bgr] is the same image for OpenCV): one pass
     * over the whole poster, then one pass over a mosaic of the small word patches the first
     * missed and the red exit-sign patches, enlarged. Two ML Kit calls in all.
     */
    fun readPoster(poster: Bitmap, bgr: Mat): List<PosterReading> {
        val timer = StageTimer()
        // Word and sign patches come from the image alone, so they are found while ML Kit reads.
        val wordRegions = Background { roomWordRegions(bgr) }
        val signPatches = Background { exitPatches(bgr) }
        // Narrow rooms print their number up the wall (EH's 3204, 4600): those patches too.
        val tallRegions = Background { sidewaysWordRegions(bgr) }
        val turnedWhole = Background { sidewaysRooms(poster) }
        val upright = try {
            read(poster)
        } catch (failure: Throwable) {
            wordRegions.cancel()
            signPatches.cancel()
            tallRegions.cancel()
            turnedWhole.cancel()
            throw failure
        }
        timer.mark("mlkit")
        val floor = posterFloor(upright)
        // The whole poster read turned finds sideways numbers that are large enough; the tall
        // patches below (enlarged in the mosaic) find the small ones.
        val first = upright + keepSideways(turnedWhole.await(), upright, floor)
        timer.mark("sideways whole")
        val rooms = distinctRooms(first, floor)
        // Legend lines ("2341, 3040, B222, B335") are lists, never labels on the plan.
        val prose = first.filter {
            normalizeRoom(it.text) == null &&
                (it.text.count(Char::isLetter) >= 3 || ',' in it.text)
        }
        val words = wordRegions.await().filter { region ->
            rooms.none { region.contains(it.box.centerX(), it.box.centerY()) } &&
                prose.none { it.box.contains(region.centerX(), region.centerY()) }
        }
        val exits = signPatches.await().filter { patch ->
            first.none { isExitText(it.text) && patch.contains(it.box.centerX(), it.box.centerY()) }
        }
        // A sideways patch goes in turned both ways: which way the print runs isn't known.
        val tall = tallRegions.await().filter { region ->
            first.none { Rect.intersects(region, it.box) && normalizeRoom(it.text) != null }
        }
        val cells = words.map { it to false } + exits.map { it to true }
        val turns = List(cells.size) { 0 } + tall.flatMap { listOf(90, 270) }
        val regions = cells.map { it.first } + tall.flatMap { listOf(it, it) }
        timer.mark("regions (${words.size} words, ${exits.size} signs, ${tall.size} sideways)")
        val second = mosaicRead(
            bgr,
            regions,
            cells.map { it.second } + tall.flatMap {
                listOf(false, false)
            },
            turns
        )
        timer.mark("mosaic")
        val onFloor = { reading: PosterReading ->
            normalizeRoom(reading.text)?.let { floor == null || it.first() == floor } == true
        }
        val sideways = bestSideways(
            second.filter { (cell, _) -> cell >= cells.size }
                .map { (cell, reading) -> (cell - cells.size) / 2 to reading }
                .filter { onFloor(it.second) },
            tall,
        )
        val small = second.filter { (cell, _) -> cell < cells.size && !cells[cell].second }
            .map { it.second }
            .filter(onFloor)
            .plus(sideways)
            .map { it.copy(possible = it.confidence < SMALL_SURE) }
        // What ML Kit still left unread, the slower but sharper PP-OCR recognizer reads: only
        // those few patches, and alongside corridor extraction, so it adds no waiting.
        val readNow = rooms + small
        val stillUnread = words.filter { region ->
            readNow.none { region.contains(it.box.centerX(), it.box.centerY()) }
        }
        val signs = second
            .filter { (cell, reading) ->
                cell < cells.size && cells[cell].second && isExitLike(reading.text)
            }
            .map { (cell, reading) -> reading.copy(text = "EXIT", box = Rect(cells[cell].first)) }
            .distinctBy { it.box }
        // Red patches ML Kit could not read as EXIT get two crops each, in the same pass: the
        // recognizer network is loaded once for everything left (it was once per sign, 6.7 s).
        val unreadSigns = exits.filter { patch -> signs.none { it.box == patch } }
        // One crop per sign: patches are already trimmed to the sign's own red band.
        val signCrops = unreadSigns.map { padded(it, SIGN_PAD) }
        // ML Kit's confidence runs lower than PP-OCR's for the same right answer (0.54-0.97
        // on a scan where almost every room was right), so a low one gets a second opinion:
        // the sharper recognizer reads the same spot, and agreement makes the room sure.
        val doubtful = (rooms + small).filter { it.confidence < MLKIT_SURE }
        val unread = mostLabelLike(stillUnread, readNow).take(MAX_RECHECK)
        val recheck = Recheck(
            bgr,
            unread + signCrops + doubtful.map { padded(it.box, DOUBT_PAD) },
        )
        // First the patches that can add a reading: unread words and unread signs.
        val firstDoubt = unread.size + signCrops.size
        recheck.read(0 until firstDoubt)
        timer.mark("recheck ${unread.size} of ${stillUnread.size} words, ${unreadSigns.size} signs")
        val sharp = unread.indices.flatMap { recheck.reads(it) }.filter { reading ->
            normalizeRoom(reading.text)?.let { floor == null || it.first() == floor } == true
        }
        val sharpSigns = unreadSigns.mapIndexedNotNull { i, patch ->
            recheck.reads(unread.size + i).firstOrNull { isExitLike(it.text) }
                ?.copy(text = "EXIT", box = Rect(patch), possible = false)
        }
        // Then a second opinion on doubtful rooms, but only where it can change the answer:
        // one the numbering around it already makes sure ends up sure either way.
        val base = first + small
        val open = unsettledDoubts(doubtful, base, base + sharp).toSet()
        val asked = doubtful.indices.filter { doubtful[it] in open }
        val passes = recheck.read(asked.map { firstDoubt + it })
        timer.mark("recheck ${asked.size} of ${doubtful.size} doubts, $passes passes")
        val agreed = asked.filter { i ->
            recheck.reads(firstDoubt + i).any {
                normalizeRoom(it.text) == normalizeRoom(doubtful[i].text)
            }
        }.map { doubtful[it].box }.toSet()
        return sureRooms(base, sharp, agreed) + sharp + signs + sharpSigns
    }

    /**
     * [read] with its room numbers on the review's scale (sure at 0.97+): sure when ML Kit was
     * confident, when the second reader [agreed] (by box), or when the number fits the run of
     * its neighbours among [read] and [sharp]; otherwise left as read, so the review asks for
     * a look.
     */
    internal fun sureRooms(
        read: List<PosterReading>,
        sharp: List<PosterReading>,
        agreed: Set<Rect>,
    ): List<PosterReading> {
        val calibrated = read.map { reading ->
            val room = normalizeRoom(reading.text) != null
            when {
                !room -> reading
                reading.confidence >= MLKIT_SURE || reading.box in agreed ->
                    reading.copy(confidence = SURE, possible = false)
                else -> reading
            }
        }
        // Rooms are numbered in runs: a doubtful number that fits its neighbours' run (their
        // first three digits) is most likely right; one that fits none stays for a look.
        val placed = (calibrated + sharp).filter { normalizeRoom(it.text) != null }
        return calibrated.map { reading ->
            val label = normalizeRoom(reading.text)
            if (label == null || reading.confidence >= SURE || reading.possible) {
                return@map reading
            }
            if (fitsNeighbours(label, reading, placed)) reading.copy(confidence = SURE) else reading
        }
    }

    /**
     * Reads [regions] of the poster [bgr] in one ML Kit call: each is cut out, enlarged to a
     * readable height, made clean black-on-white (Otsu threshold; [light] text such as an exit
     * sign's white-on-red is flipped) and laid out with wide gaps on one white sheet. Returns
     * each reading with the index of the region it came from, its box mapped back onto the
     * poster.
     */
    private fun mosaicRead(
        bgr: Mat,
        regions: List<Rect>,
        light: List<Boolean>,
        /** Clockwise quarter turns per region (0, 90 or 270); sideways print reads level. */
        turns: List<Int> = List(regions.size) { 0 },
    ): List<Pair<Int, PosterReading>> {
        if (regions.isEmpty()) return emptyList()
        data class Cell(val index: Int, val source: Rect, val at: Rect, val scale: Double)
        val cells = mutableListOf<Cell>()
        var x = GAP
        var y = GAP
        var rowHeight = 0
        for ((i, r) in regions.withIndex()) {
            val sideways = turns[i] != 0
            // Once turned, the region's width is the print's height.
            val across = if (sideways) r.width() else r.height()
            val along = if (sideways) r.height() else r.width()
            val scale = (CELL_HEIGHT.toDouble() / across).coerceIn(1.0, MAX_SCALE)
            val w = (along * scale).toInt()
            val h = (across * scale).toInt()
            if (x + w + GAP > SHEET_WIDTH) {
                x = GAP
                y += rowHeight + GAP
                rowHeight = 0
            }
            cells += Cell(i, r, Rect(x, y, x + w, y + h), scale)
            x += w + GAP
            rowHeight = maxOf(rowHeight, h)
        }
        val sheet = Mats().use { mats ->
            val gray = mats.mat()
            Imgproc.cvtColor(bgr, gray, Imgproc.COLOR_BGR2GRAY)
            val page = mats.own(
                Mat(
                    y + rowHeight + GAP,
                    SHEET_WIDTH,
                    CvType.CV_8UC1,
                    Scalar(255.0),
                ),
            )
            for (c in cells) {
                val src = c.source
                val left = src.left.coerceAtLeast(0)
                val top = src.top.coerceAtLeast(0)
                val right = src.right.coerceAtMost(gray.cols())
                val bottom = src.bottom.coerceAtMost(gray.rows())
                if (right <= left || bottom <= top) continue
                var crop = mats.own(gray.submat(top, bottom, left, right))
                when (turns[c.index]) {
                    90 -> crop = mats.mat().also { Core.rotate(crop, it, Core.ROTATE_90_CLOCKWISE) }
                    270 -> crop = mats.mat().also {
                        Core.rotate(crop, it, Core.ROTATE_90_COUNTERCLOCKWISE)
                    }
                }
                val big = mats.mat()
                Imgproc.resize(
                    crop,
                    big,
                    Size(c.at.width().toDouble(), c.at.height().toDouble()),
                    0.0,
                    0.0,
                    Imgproc.INTER_CUBIC,
                )
                Imgproc.threshold(
                    big,
                    big,
                    0.0,
                    255.0,
                    Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU,
                )
                if (light[c.index]) Core.bitwise_not(big, big)
                big.copyTo(mats.own(page.submat(c.at.top, c.at.bottom, c.at.left, c.at.right)))
            }
            val rgba = mats.mat()
            Imgproc.cvtColor(page, rgba, Imgproc.COLOR_GRAY2RGBA)
            Bitmap.createBitmap(page.cols(), page.rows(), Bitmap.Config.ARGB_8888).also {
                Utils.matToBitmap(rgba, it)
            }
        }
        try {
            return read(sheet).mapNotNull { reading ->
                val cx = reading.box.centerX()
                val cy = reading.box.centerY()
                val cell = cells.firstOrNull { it.at.contains(cx, cy) } ?: return@mapNotNull null
                // A turned cell's read covers the whole patch: its box is the patch, unpadded.
                if (turns[cell.index] != 0) {
                    val s = cell.source
                    val box = Rect(
                        s.left + PATCH_PAD,
                        s.top + PATCH_PAD,
                        s.right - PATCH_PAD,
                        s.bottom - PATCH_PAD
                    )
                    return@mapNotNull cell.index to reading.copy(box = box)
                }
                fun back(v: Int, from: Int, to: Int) = to + ((v - from) / cell.scale).toInt()
                val box = Rect(
                    back(reading.box.left, cell.at.left, cell.source.left)
                        .coerceIn(cell.source.left, cell.source.right - 1),
                    cell.source.top,
                    back(reading.box.right, cell.at.left, cell.source.left)
                        .coerceIn(cell.source.left + 1, cell.source.right),
                    cell.source.bottom,
                )
                cell.index to reading.copy(box = box)
            }
        } finally {
            sheet.recycle()
        }
    }

    /**
     * Room numbers printed sideways: [poster] read turned a quarter turn each way, each box
     * mapped back onto the unturned poster. Only boxes that are tall on the poster are kept, so
     * a level number ML Kit also manages to read turned is not counted twice.
     */
    private fun sidewaysRooms(poster: Bitmap): List<PosterReading> =
        listOf(90, 270).flatMap { degrees ->
            val turned = Bitmap.createBitmap(
                poster,
                0,
                0,
                poster.width,
                poster.height,
                Matrix().apply { postRotate(degrees.toFloat()) },
                true,
            )
            try {
                read(turned).mapNotNull { reading ->
                    if (normalizeRoom(reading.text) == null) return@mapNotNull null
                    val box = unturn(reading.box, degrees, poster.width, poster.height)
                    reading.copy(box = box).takeIf { box.height() >= SIDEWAYS_TALL * box.width() }
                }
            } finally {
                turned.recycle()
            }
        }

    /**
     * A box read on the poster turned clockwise by [degrees] (90 or 270), back on the unturned
     * [width] x [height] poster.
     */
    private fun unturn(box: Rect, degrees: Int, width: Int, height: Int): Rect = when (degrees) {
        // Clockwise: (x, y) went to (height - y, x).
        90 -> Rect(box.top, height - box.right, box.bottom, height - box.left)
        // Counter-clockwise: (x, y) went to (y, width - x).
        270 -> Rect(width - box.bottom, box.left, width - box.top, box.right)
        else -> error("unturn handles quarter turns only, not $degrees")
    }

    /**
     * The [sideways] reads worth adding to [upright]: on this poster's [floor] (a sideways
     * number read the wrong way up comes out as a different, usually off-floor, number) and
     * not on top of a number already read level. Where both turns read the same spot, the more
     * confident read wins.
     */
    private fun keepSideways(
        sideways: List<PosterReading>,
        upright: List<PosterReading>,
        floor: Char?,
    ): List<PosterReading> {
        val levelRooms = upright.filter { normalizeRoom(it.text) != null }
        val kept = mutableListOf<PosterReading>()
        for (r in sideways.sortedByDescending { it.confidence }) {
            val label = normalizeRoom(r.text) ?: continue
            if (floor != null && label.first() != floor) continue
            if ((levelRooms + kept).any { Rect.intersects(it.box, r.box) }) continue
            kept += r.copy(text = label)
        }
        return kept
    }

    /**
     * One room per sideways patch from the reads of its two turns ([reads] pairs a patch
     * index in [patches] with a read): the more confident room number. Print read the wrong
     * way up seldom comes out as a room number on the poster's floor, and when it does it is
     * read with less confidence than the right way. Two patches that overlap keep one read.
     */
    internal fun bestSideways(
        reads: List<Pair<Int, PosterReading>>,
        patches: List<Rect>,
    ): List<PosterReading> {
        val best = reads.filter { normalizeRoom(it.second.text) != null }
            .groupBy { it.first }
            .mapValues { (_, r) -> r.maxBy { it.second.confidence }.second }
        val kept = mutableListOf<PosterReading>()
        for ((i, r) in best.entries.sortedByDescending { it.value.confidence }) {
            if (kept.any { Rect.intersects(it.box, patches[i]) }) continue
            kept += r.copy(text = normalizeRoom(r.text)!!)
        }
        return kept
    }

    /** Loads ML Kit's model by reading a blank image, so a parse's first read doesn't. */
    fun warm() {
        val blank = Bitmap.createBitmap(WARM_SIDE, WARM_SIDE, Bitmap.Config.ARGB_8888)
        try {
            blank.eraseColor(android.graphics.Color.WHITE)
            read(blank)
        } finally {
            blank.recycle()
        }
    }

    fun read(poster: Bitmap): List<PosterReading> {
        checkCancellation()
        val text = Tasks.await(recognizer.process(InputImage.fromBitmap(poster, 0)))
        return text.textBlocks.flatMap { block -> block.lines.flatMap(::readings) }
    }

    /**
     * Reads [poster] turned by [degrees] (90, 180 or 270) and maps every box back onto the
     * unturned poster: used to tell which way up a poster hangs.
     */
    fun roomsTurned(poster: Bitmap, degrees: Int): Int {
        val turned = Bitmap.createBitmap(
            poster,
            0,
            0,
            poster.width,
            poster.height,
            Matrix().apply { postRotate(degrees.toFloat()) },
            true,
        )
        return try {
            read(turned).count { normalizeRoom(it.text) != null }
        } finally {
            turned.recycle()
        }
    }

    private fun readings(line: Text.Line): List<PosterReading> {
        val box = line.boundingBox ?: return emptyList()
        val confidence = line.confidence.orSure()
        val whole = PosterReading(line.text, Rect(box), confidence)
        if (normalizeRoom(line.text) != null) return listOf(whole)
        val words = line.elements.filter { it.boundingBox != null }
        // Prose (the AED legend, street names) stays whole: a word of three letters or a
        // comma-separated list means the numbers in it are not labels on the plan.
        val prose = words.any { w -> w.text.count(Char::isLetter) >= 3 || w.text.endsWith(",") }
        if (prose) return listOf(whole)
        val rooms = words.flatMap { w ->
            roomTokens(w.text, Rect(w.boundingBox!!)).map { (text, at) ->
                PosterReading(text, at, w.confidence.orSure())
            }
        }
        return rooms.ifEmpty { listOf(whole) }
    }

    /**
     * Room numbers inside one ML Kit word, each with its share of the word's box: thin walls
     * read as '|' ("3423|3421|3419") and a row of small labels can run together
     * ("361736193621362" → 3617, 3619, 3621). Stray marks next to a number are dropped.
     */
    internal fun roomTokens(text: String, box: Rect): List<Pair<String, Rect>> {
        if (text.isEmpty()) return emptyList()
        val perChar = box.width().toDouble() / text.length
        val out = mutableListOf<Pair<String, Rect>>()
        fun add(token: String, start: Int) {
            val room = normalizeRoom(token) ?: return
            val left = box.left + (start * perChar).toInt()
            val right = box.left + ((start + token.length) * perChar).toInt()
            out += room to Rect(left, box.top, maxOf(right, left + 1), box.bottom)
        }
        Regex("[^|!:;\\s]+").findAll(text).forEach { part ->
            val t = part.value
            if (normalizeRoom(t) != null) return@forEach add(t, part.range.first)
            val digits = Regex("[0-9]{4}[A-Z]?").findAll(t)
            // Only split a run that is all room-shaped chunks plus at most a short tail.
            val covered = digits.sumOf { it.value.length }
            if (covered >= 8 && t.length - covered <= 3) {
                digits.forEach { add(it.value, part.range.first + it.range.first) }
            }
        }
        return out
    }

    /**
     * The [doubtful] room reads whose second opinion can still change the result. A doubtful
     * read becomes sure when the sharper reader agrees, or when it [fitsNeighbours]; so where
     * every room read at its box ([read] is all of them) is already sure or fits the numbering
     * of [placed], agreement adds nothing and the read is settled. A read marked possible is
     * never settled this way: only agreement clears that mark.
     */
    internal fun unsettledDoubts(
        doubtful: List<PosterReading>,
        read: List<PosterReading>,
        placed: List<PosterReading>,
    ): List<PosterReading> {
        val rooms = placed.filter { normalizeRoom(it.text) != null }
        return doubtful.filterNot { doubt ->
            read.filter { it.box == doubt.box && normalizeRoom(it.text) != null }.all {
                it.confidence >= MLKIT_SURE ||
                    (!it.possible && fitsNeighbours(normalizeRoom(it.text)!!, it, rooms))
            }
        }
    }

    /**
     * Whether [label] continues the numbering around it: at least two of the nearest room
     * numbers within [NEIGHBOUR_PX] share its first three digits (3536 among 3533, 3535, 3537).
     */
    internal fun fitsNeighbours(
        label: String,
        read: PosterReading,
        rooms: List<PosterReading>,
    ): Boolean {
        val run = label.take(RUN_DIGITS)
        val near = rooms.asSequence()
            .filter { it !== read && normalizeRoom(it.text) != label }
            .map { it to it.center.distanceTo(read.center) }
            .filter { (_, d) -> d <= NEIGHBOUR_PX }
            .sortedBy { it.second }
            .take(NEIGHBOURS)
            .map { normalizeRoom(it.first.text).orEmpty() }
            .toList()
        return near.count { it.startsWith(run) } >= MIN_SAME_RUN
    }

    /** ML Kit reports 0 when it has no confidence for a model; treat that as a plain read. */
    private fun Float.orSure(): Float = if (this > 0f) this else DEFAULT_CONFIDENCE

    private const val DEFAULT_CONFIDENCE = 0.95f

    /** A sideways read counts only where its box on the poster is this much taller than wide. */
    private const val SIDEWAYS_TALL = 1.4

    /** The margin [sidewaysWordRegions] puts around a patch, taken off a sideways read's box. */
    private const val PATCH_PAD = 5

    /** Side of the blank image [warm] reads. */
    private const val WARM_SIDE = 64

    /** Neighbour check: digits shared, how near, how many looked at, how many must match. */
    private const val RUN_DIGITS = 3
    private const val NEIGHBOUR_PX = 320.0
    private const val NEIGHBOURS = 4
    private const val MIN_SAME_RUN = 2

    /** Mosaic layout: cells enlarged to about this height, this far apart, on this width. */
    private const val CELL_HEIGHT = 80
    private const val MAX_SCALE = 4.0
    private const val GAP = 48
    private const val SHEET_WIDTH = 2400

    /** A small-patch read below this confidence is offered as a possible room only. */
    private const val SMALL_SURE = 0.8f

    /**
     * At most this many leftover word patches get the slower recognizer (~0.1 s each), the
     * most label-like first ([mostLabelLike]). Taken top to bottom, EH3's 3440 was 13th of 14.
     */
    private const val MAX_RECHECK = 12

    /**
     * ML Kit room reads at or above this are taken as right: on three EH posters it never read
     * a room number the PP-OCR reader didn't also find.
     */
    private const val MLKIT_SURE = 0.9f

    /** A room read on the review's scale that needs no look (its threshold is 0.97). */
    private const val SURE = 0.99f

    /** Margin around a doubtful room's box for the second reader. */
    private const val DOUBT_PAD = 4

    /**
     * Margin added around an exit-sign patch for the second reader. None: the patch already
     * has 4 px, and more shrinks the sign's small letters and pulls in neighbouring red (EH3,
     * Nov 14: three of eight signs read empty at 6 px, all eight read EXIT at 0).
     */
    private const val SIGN_PAD = 0

    private fun padded(r: Rect, pad: Int) = Rect(
        r.left - pad,
        r.top - pad,
        r.right + pad,
        r.bottom + pad
    )
}

/**
 * Which turn (a Core.ROTATE_* code) makes a poster's print level, or null if it already reads
 * best as it is. ML Kit reads the poster each way round (about half a second each); used only
 * when a parse found almost no rooms, e.g. a landscape plan hung in a portrait frame.
 */
internal fun uprightTurn(poster: Bitmap): Int? {
    val level = PosterMlKit.read(poster).count { normalizeRoom(it.text) != null }
    return listOf(
        Core.ROTATE_90_CLOCKWISE to 90,
        Core.ROTATE_180 to 180,
        Core.ROTATE_90_COUNTERCLOCKWISE to 270,
    ).map { (code, degrees) -> code to PosterMlKit.roomsTurned(poster, degrees) }
        .maxByOrNull { it.second }
        ?.takeIf { (_, rooms) -> rooms >= MIN_TURNED_ROOMS && rooms > 2 * level }
        ?.first
}

private const val MIN_TURNED_ROOMS = 3
