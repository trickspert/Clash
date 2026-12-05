package com.sandbox.crhelper.vision

import com.sandbox.crhelper.deck.Grid
import org.json.JSONObject

/** Rectangle in normalised frame coordinates (0..1 of width / height). */
data class RectN(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    fun valid() = left in 0f..1f && right in 0f..1f && top in 0f..1f && bottom in 0f..1f && right > left && bottom > top
}

/**
 * Where things are on the game screen. Loaded from assets/layout.json.
 *
 * UNVERIFIED: the bundled values are placeholders for a ~9:20 portrait phone.
 * Calibrate them from a frame dump (notification → "Dump frame") of your own device;
 * turn on "Show ROIs" in settings to see the rectangles drawn over the game.
 */
data class ScreenLayout(
    val calibrated: Boolean,
    /** Outer edge of the 17×32 tile grid. */
    val arena: RectN,
    val elixirBar: RectN,
    val elixirDigit: RectN,
    val handSlots: List<RectN>,
    val nextCard: RectN,
    val timer: RectN,
    val towerLabels: Map<String, RectN>,
) {
    companion object {
        val TOWER_KEYS = listOf("enemy_left", "enemy_king", "enemy_right", "own_left", "own_king", "own_right")

        fun parse(text: String): ScreenLayout {
            val o = JSONObject(text)
            fun r(k: String, src: JSONObject = o): RectN {
                val a = src.getJSONArray(k)
                require(a.length() == 4) { "$k needs [left, top, right, bottom]" }
                val rect = RectN(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(), a.getDouble(3).toFloat())
                require(rect.valid()) { "$k is not a valid normalised rect: $rect" }
                return rect
            }
            val slots = o.getJSONArray("hand_slots")
            require(slots.length() == 4) { "hand_slots needs 4 rects" }
            val towers = o.getJSONObject("tower_labels")
            return ScreenLayout(
                calibrated = o.optBoolean("calibrated", false),
                arena = r("arena"),
                elixirBar = r("elixir_bar"),
                elixirDigit = r("elixir_digit"),
                handSlots = (0 until 4).map { i ->
                    val a = slots.getJSONArray(i)
                    RectN(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(), a.getDouble(3).toFloat())
                        .also { require(it.valid()) { "hand_slots[$i] invalid" } }
                },
                nextCard = r("next_card"),
                timer = r("timer"),
                towerLabels = TOWER_KEYS.associateWith { r(it, towers) },
            )
        }
    }
}

/**
 * Pure mapping between normalised frame coordinates and arena tiles.
 * Tile centres are integers: tile x=1 spans [0.5, 1.5). y grows toward the enemy (up the screen).
 */
class ArenaGeometry(private val arena: RectN) {

    fun toTile(nx: Float, ny: Float): Pair<Float, Float> {
        val tx = (nx - arena.left) / arena.width * Grid.W + 0.5f
        val ty = (arena.bottom - ny) / arena.height * Grid.H + 0.5f
        return tx to ty
    }

    fun toNorm(tx: Float, ty: Float): Pair<Float, Float> {
        val nx = arena.left + (tx - 0.5f) / Grid.W * arena.width
        val ny = arena.bottom - (ty - 0.5f) / Grid.H * arena.height
        return nx to ny
    }

    /** Size of one tile in normalised units (x, y). */
    fun tileSizeNorm(): Pair<Float, Float> = arena.width / Grid.W to arena.height / Grid.H

    fun clampTile(tx: Float, ty: Float): Pair<Float, Float> =
        tx.coerceIn(0.5f, Grid.W + 0.49f) to ty.coerceIn(0.5f, Grid.H + 0.49f)
}
