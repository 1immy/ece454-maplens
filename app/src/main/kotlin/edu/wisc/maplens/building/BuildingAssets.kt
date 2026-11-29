package edu.wisc.maplens.building

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.FloorGraphJson
import edu.wisc.maplens.nav.LabelBox

/**
 * Buildings the app ships with, from `assets/buildings/<id>/` (data/fixtures/maps/buildings in
 * the repo): `building.json`, then each floor's graph, straightened image and printed room
 * numbers. They work offline like saved maps but can't be deleted; the user can unpin them.
 *
 * Call the loaders off the UI thread.
 */
object BuildingAssets {
    const val ENGINEERING_HALL = "engineering-hall"

    /** Every bundled building's id, in Home's order. */
    val ids = listOf(ENGINEERING_HALL)

    private val cache = mutableMapOf<String, Building>()

    fun load(context: Context, id: String): Building = synchronized(cache) {
        cache.getOrPut(id) {
            Building.decode(context.assets.open("${dir(id)}/building.json").readText())
        }
    }

    fun loadGraph(context: Context, building: Building, floor: BuildingFloor): FloorGraph =
        FloorGraphJson.decode(context.assets.open("${dir(building.id)}/${floor.graph}").readText())

    fun loadImage(
        context: Context,
        building: Building,
        floor: BuildingFloor,
        options: BitmapFactory.Options? = null,
    ): Bitmap = context.assets.open("${dir(building.id)}/${floor.image}").use {
        BitmapFactory.decodeStream(it, null, options)
    } ?: error("${floor.image} could not be decoded (is Git LFS installed? run `git lfs pull`)")

    /** Where each room number is printed on [floor]'s image; empty when the file is missing. */
    fun loadLabels(context: Context, building: Building, floor: BuildingFloor): List<LabelBox> {
        val name = floor.labels ?: return emptyList()
        val text = runCatching {
            context.assets.open("${dir(building.id)}/$name").readText()
        }.getOrNull() ?: return emptyList()
        return text.lines().mapNotNull { line ->
            val parts = line.split('\t')
            val box = parts.drop(1).mapNotNull(String::toDoubleOrNull)
            if (parts.size != 5 || box.size != 4 || parts[0].isBlank()) return@mapNotNull null
            LabelBox(parts[0], box[0], box[1], box[2], box[3])
        }
    }

    /** Pinned unless the user unpinned it: bundled buildings start at the top of Home. */
    fun isPinned(context: Context, id: String): Boolean =
        prefs(context).getBoolean(PINNED + id, true)

    fun setPinned(context: Context, id: String, pinned: Boolean) {
        prefs(context).edit().putBoolean(PINNED + id, pinned).apply()
    }

    /** The floor the user last had open, or the building's default. */
    fun lastFloor(context: Context, building: Building): BuildingFloor =
        prefs(context).getString(FLOOR + building.id, null)?.let(building::floor)
            ?: checkNotNull(building.floor(building.defaultFloor))

    fun setLastFloor(context: Context, building: Building, floor: BuildingFloor) {
        prefs(context).edit().putString(FLOOR + building.id, floor.id).apply()
    }

    /**
     * Where the user last said they are in [building]: a floor id and a place key on it
     * ("room:1209"). One per building, so on another floor the app still knows where walks
     * start from.
     */
    fun here(context: Context, building: Building): Pair<String, String>? {
        val value = prefs(context).getString(HERE + building.id, null) ?: return null
        val floor = value.substringBefore('|')
        val key = value.substringAfter('|', "")
        if (building.floor(floor) == null || key.isEmpty()) return null
        return floor to key
    }

    fun setHere(context: Context, building: Building, floor: BuildingFloor, placeKey: String) {
        prefs(context).edit().putString(HERE + building.id, "${floor.id}|$placeKey").apply()
    }

    private fun dir(id: String) = "buildings/$id"

    private fun java.io.InputStream.readText() = bufferedReader().use { it.readText() }

    private fun prefs(context: Context) =
        context.getSharedPreferences("buildings", Context.MODE_PRIVATE)

    private const val PINNED = "pinned:"
    private const val FLOOR = "floor:"
    private const val HERE = "here:"
}
