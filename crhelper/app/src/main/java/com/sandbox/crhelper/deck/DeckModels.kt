package com.sandbox.crhelper.deck

/** Arena grid of the simulator: x 1..17 (left→right), y 1..32 (own king → enemy king). */
object Grid {
    const val W = 17
    const val H = 32
    const val OWN_MAX_Y = 15
    const val RIVER_MIN_Y = 16
    const val RIVER_MAX_Y = 17
    const val LEFT_LANE_X = 4
    const val RIGHT_LANE_X = 14
    const val CENTER_X = 9

    fun laneX(lane: Lane): Int = if (lane == Lane.LEFT) LEFT_LANE_X else RIGHT_LANE_X
    fun laneOf(x: Float): Lane = if (x < CENTER_X) Lane.LEFT else Lane.RIGHT
    fun inside(x: Int, y: Int) = x in 1..W && y in 1..H
}

enum class Lane { LEFT, RIGHT }

enum class CardType { TROOP, BUILDING, SPELL }

data class CardInfo(
    val id: String,
    val name: String,
    val elixir: Int,
    val type: CardType,
    val flying: Boolean,
    val hitsAir: Boolean,
    val buildingsOnly: Boolean,
    val splash: Boolean,
    val swarm: Boolean,
    val tank: Boolean,
    val deployAnywhere: Boolean,
    /** Tiles per second; 0 for buildings and spells. Heuristic. */
    val speed: Float,
    /** 1..10 heuristic damage potential. */
    val threat: Int,
    val spellRadius: Float,
    val spellDelayS: Float,
) {
    val isSpellLike get() = type == CardType.SPELL
    val canDeployAnywhere get() = type == CardType.SPELL || deployAnywhere
}

/** Where a counter (or push card) is placed relative to the threat / lane. */
enum class Anchor {
    CENTER_PULL,   // building in the middle that pulls building-targeters off the tower
    INTERCEPT,     // in front of the predicted path
    ON_TARGET,     // spell on the predicted position after the spell delay
    TOWER_FRONT,   // in front of own princess tower in the lane
    BEHIND_TOWER,  // behind own princess tower in the lane
    KITE,          // beside the path, pulls the threat toward the centre
    BRIDGE,        // at own side of the bridge
    BEHIND_KING,
    BACK_CORNER,
    ENEMY_TOWER,   // on the enemy princess tower (spells, deploy-anywhere)
    BEHIND_TANK,   // behind own leading tank
}

data class CounterOption(val card: String, val anchor: Anchor, val effectiveness: Float)

data class ElixirThresholds(
    val defendMin: Float,
    val pushMin: Float,
    val spellCycleMin: Float,
    val leakWarn: Float,
)

enum class Mode { DEFEND, COUNTERPUSH, SPELL_CYCLE, OVERTIME }

enum class Action { DEFEND, PUSH, SPELL, CYCLE, WAIT }

enum class LaneChoice { WEAK, STRONG, LEFT, RIGHT, SAME_AS_ALLY }

/** All present fields must hold for the rule to fire. */
data class RuleCondition(
    val mode: Mode? = null,
    val elixirGte: Float? = null,
    val enemyElixirLte: Float? = null,
    val timeLeftLte: Int? = null,
    val cardInHand: String? = null,
    val enemyTowerHpLte: Int? = null,
    val allyValueGte: Float? = null,
)

data class WinRule(
    val condition: RuleCondition,
    val action: Action,
    /** Card id, "cheapest", or null for WAIT. */
    val card: String?,
    val anchor: Anchor?,
    val lane: LaneChoice,
    val reason: String,
)

data class WinCondition(val primary: String, val summary: String, val script: List<WinRule>)

class Deck(
    val id: String,
    val name: String,
    val archetype: String,
    val cards: List<String>,
    val thresholds: ElixirThresholds,
    /** enemy card id -> ordered options from this deck. */
    val counters: Map<String, List<CounterOption>>,
    /** [x-1][y-1], values 0..1. */
    val heatmap: Array<FloatArray>,
    val winCondition: WinCondition,
) {
    fun heat(x: Int, y: Int): Float =
        if (Grid.inside(x, y)) heatmap[x - 1][y - 1] else 0f
}

class DeckDb(val cards: Map<String, CardInfo>, val decks: List<Deck>) {
    fun card(id: String?): CardInfo? = id?.let { cards[it] }
    fun deck(id: String?): Deck? = decks.firstOrNull { it.id == id }
    fun cost(id: String?): Int = card(id)?.elixir ?: 0
}
