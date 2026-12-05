package com.sandbox.crhelper.decision

import com.sandbox.crhelper.deck.Action
import com.sandbox.crhelper.deck.Anchor
import com.sandbox.crhelper.deck.CardInfo
import com.sandbox.crhelper.deck.CardType
import com.sandbox.crhelper.deck.CounterOption
import com.sandbox.crhelper.deck.Deck
import com.sandbox.crhelper.deck.DeckDb
import com.sandbox.crhelper.deck.Grid
import com.sandbox.crhelper.deck.Lane
import com.sandbox.crhelper.deck.LaneChoice
import com.sandbox.crhelper.deck.Mode
import com.sandbox.crhelper.deck.WinRule
import com.sandbox.crhelper.vision.FrameState
import com.sandbox.crhelper.vision.Team
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The engine's answer for one frame. */
data class Placement(
    /** Card id to play; null for WAIT. */
    val card: String?,
    val tileX: Int,
    val tileY: Int,
    val confidence: Float,
    val reason: String,
    val action: Action,
    val mode: Mode,
    val elixirCost: Int,
    /** Play it this many ms from now (0 = now). */
    val placeInMs: Long,
    val lane: Lane?,
    /** Enemy card this answers, if defending. */
    val threatLabel: String? = null,
    /** Predicted path of that threat, for the overlay arrow. */
    val threatPath: List<TilePoint> = emptyList(),
    val expectedTrade: Float? = null,
    val decideMs: Float = 0f,
)

data class TrackView(
    val id: Int, val label: String, val team: Team,
    val x: Float, val y: Float, val vx: Float, val vy: Float,
    val path: PathPrediction?,
)

data class EngineSnapshot(
    val mode: Mode,
    val ownElixir: Float?,
    val enemyElixir: Float,
    val spendBalance: Float,
    val allyPushValue: Float,
    val tracks: List<TrackView>,
)

data class EngineConfig(
    /** A push is a threat once its ETA to our tower is below this, or it is on our half. */
    val defendEtaS: Float = 7f,
    val deploySeconds: Float = 1f,
    val unknownHandFactor: Float = 0.6f,
)

/**
 * Real-time recommender. Stateful (tracks, FSM, elixir estimates): use one instance per match
 * and call [reset] between matches.
 */
class DecisionEngine(private val db: DeckDb, private val cfg: EngineConfig = EngineConfig()) {

    private val tracker = Tracker()
    private val fsm = ModeFsm()
    private val enemyElixir = EnemyElixirEstimator()
    private val ledger = TradeLedger()
    private var lastEnemyDeployLane: Lane? = null

    var lastSnapshot: EngineSnapshot? = null
        private set

    fun reset() {
        tracker.reset(); fsm.reset(); enemyElixir.reset(); ledger.reset()
        lastEnemyDeployLane = null; lastSnapshot = null
    }

    fun recommend(frame: FrameState, deck: Deck): Placement {
        val t0 = System.nanoTime()
        val ts = frame.timestampMs
        val rate = ElixirModel.ratePerSec(frame.timeLeftSec, frame.overtime)

        // 1. Tracking and elixir accounting.
        val deployments = tracker.update(frame.detections, ts)
        enemyElixir.tick(ts, rate)
        for (d in deployments) if (d.team == Team.ENEMY) {
            val cost = db.cost(d.label)
            enemyElixir.spend(cost)
            ledger.onEnemyDeploy(cost)
            lastEnemyDeployLane = Grid.laneOf(d.x)
        }
        ledger.onOwnElixir(frame.elixir, ts, rate)

        val tracks = tracker.active
        val views = tracks.map { t ->
            val path = if (t.team == Team.ENEMY) PathPredictor.predict(t.x, t.y, t.kf.vx, t.kf.vy, db.card(t.label), frame.towers) else null
            TrackView(t.id, t.label, t.team, t.x, t.y, t.kf.vx, t.kf.vy, path)
        }

        // 2. Threats and own push value.
        val threats = threatGroups(views)
        val threatActive = threats.isNotEmpty()
        val (allyValue, allyLane) = allyPush(views)
        val mode = fsm.step(ts, frame.overtime, threatActive, allyValue)

        val ctx = Ctx(frame, deck, mode, rate, allyValue, allyLane, views)
        val placement = if (threatActive) defend(ctx, threats.first()) ?: offense(ctx) else offense(ctx)

        lastSnapshot = EngineSnapshot(mode, frame.elixir, enemyElixir.value, ledger.balance, allyValue, views)
        val ms = (System.nanoTime() - t0) / 1e6f
        return placement.copy(decideMs = ms)
    }

    // ------------------------------------------------------------------ context

    private inner class Ctx(
        val frame: FrameState,
        val deck: Deck,
        val mode: Mode,
        val rate: Float,
        val allyValue: Float,
        val allyLane: Lane?,
        val tracks: List<TrackView>,
    ) {
        val handFactor = if (frame.handKnown) 1f else cfg.unknownHandFactor
        /** Cards we may play: the known hand, or the whole deck when the hand is unread. */
        val available: List<String> =
            if (frame.handKnown) frame.hand.filterNotNull().filter { it in deck.cards } else deck.cards
        val elixir = frame.elixir

        fun waitFor(cost: Int): Float = if (elixir == null) 0f else ElixirModel.waitFor(cost.toFloat(), elixir, rate)
    }

    private data class ThreatGroup(
        val lane: Lane,
        val units: List<TrackView>,
        val value: Float,       // elixir, each card counted once per lane
        val etaS: Float,
        val score: Float,
        val lead: TrackView,    // the unit to answer
    )

    private fun threatGroups(views: List<TrackView>): List<ThreatGroup> {
        val enemies = views.filter { v ->
            if (v.team != Team.ENEMY) return@filter false
            val card = db.card(v.label)
            val eta = v.path?.etaS ?: Float.MAX_VALUE
            when (card?.type) {
                CardType.BUILDING -> v.y <= 22f && (card.threat >= 5)         // siege buildings at the river
                // On our half, about to cross the river (slow tanks have long ETAs), or arriving soon.
                else -> v.y <= Grid.RIVER_MAX_Y + 2f || eta <= cfg.defendEtaS
            }
        }
        return enemies.groupBy { Grid.laneOf(it.x) }.map { (lane, units) ->
            val value = units.map { it.label }.distinct().sumOf { db.cost(it) }.toFloat()
            val eta = units.minOf { it.path?.etaS ?: 0f }
            val lead = units.maxWith(compareBy<TrackView> { db.card(it.label)?.threat ?: 0 }.thenBy { -it.y })
            ThreatGroup(lane, units, value, eta, value / (1f + eta / 3f), lead)
        }.sortedByDescending { it.score }
    }

    private fun allyPush(views: List<TrackView>): Pair<Float, Lane?> {
        val allies = views.filter { v ->
            v.team == Team.ALLY && db.card(v.label)?.type == CardType.TROOP && (v.y >= 12f || v.vy > 0.2f)
        }
        if (allies.isEmpty()) return 0f to null
        val byLane = allies.groupBy { Grid.laneOf(it.x) }
            .mapValues { (_, u) -> u.map { it.label }.distinct().sumOf { db.cost(it) }.toFloat() }
        val best = byLane.maxBy { it.value }
        return byLane.values.sum() to best.key
    }

    // ------------------------------------------------------------------ defense

    private data class Scored(
        val option: CounterOption,
        val card: CardInfo,
        val tile: Pair<Int, Int>,
        val score: Float,
        val trade: Float,
        val waitS: Float,
        val placeInMs: Long,
    )

    private fun defend(ctx: Ctx, g: ThreatGroup): Placement? {
        val lead = g.lead
        val leadCard = db.card(lead.label)
        val path = lead.path ?: PathPredictor.predict(lead.x, lead.y, lead.vx, lead.vy, leadCard, ctx.frame.towers)
        val primary = ctx.deck.winCondition.primary

        // Options for every distinct enemy card in the push: a spell may cover the whole group.
        val options = g.units.map { it.label }.distinct().flatMap { label ->
            (ctx.deck.counters[label] ?: genericCounters(ctx.deck, db.card(label))).map { label to it }
        }

        var best: Scored? = null
        for ((label, opt) in options) {
            if (opt.card !in ctx.available) continue
            val card = db.card(opt.card) ?: continue
            val target = g.units.filter { it.label == label }.minByOrNull { it.path?.etaS ?: 0f } ?: lead
            val tPath = target.path ?: path
            val tile = anchorTile(opt.anchor, card, ctx, Grid.laneOf(target.x), tPath, ctx.deck)

            val covered = if (card.isSpellLike && card.spellRadius > 0f) {
                g.units.filter { u ->
                    val p = u.path?.at(card.spellDelayS) ?: TilePoint(u.x, u.y)
                    hypot(p.x - tile.first, p.y - tile.second) <= card.spellRadius + 0.5f
                }.map { it.label }.distinct().sumOf { db.cost(it) }.toFloat()
            } else if (card.splash) g.value else db.cost(label).toFloat()

            val trade = ElixirModel.expectedTrade(covered, card.elixir.toFloat(), opt.effectiveness)
            val waitS = ctx.waitFor(card.elixir)
            val timing = placeDelayS(opt.anchor, tPath)
            val late = waitS > g.etaS + 0.5f
            val score = 0.5f * opt.effectiveness +
                0.3f * sigmoid(trade / 3f) +
                0.2f * ctx.deck.heat(tile.first, tile.second) -
                0.15f * minOf(1f, waitS / 2f) -
                (if (late) 0.4f else 0f) -
                (if (opt.card == primary) 0.3f else 0f)
            val s = Scored(opt, card, tile, score, trade, waitS, (maxOf(timing, waitS) * 1000).toLong())
            if (best == null || s.score > best.score) best = s
        }
        val b = best ?: return null

        val lateFactor = if (b.waitS > g.etaS + 0.5f) 0.5f else 1f
        val conf = (b.option.effectiveness * lead.confidenceOr(0.8f) * ctx.handFactor * lateFactor).coerceIn(0f, 1f)
        val leadName = leadCard?.name ?: lead.label
        val tradeTxt = (if (b.trade >= 0) "+" else "") + fmt1(b.trade)
        val waitTxt = if (b.placeInMs > 0) ", play in ${fmt1(b.placeInMs / 1000f)}s" else ""
        return Placement(
            card = b.card.id,
            tileX = b.tile.first, tileY = b.tile.second,
            confidence = conf,
            reason = "$leadName ${g.lane.name.lowercase()} lane (${g.value.roundToInt()} elixir push), " +
                "ETA ${fmt1(g.etaS)}s → ${b.card.name} ${anchorText(b.option.anchor)}, trade $tradeTxt$waitTxt",
            action = Action.DEFEND,
            mode = ctx.mode,
            elixirCost = b.card.elixir,
            placeInMs = b.placeInMs,
            lane = g.lane,
            threatLabel = lead.label,
            threatPath = path.points,
            expectedTrade = b.trade,
        )
    }

    private fun TrackView.confidenceOr(d: Float): Float =
        tracker.active.firstOrNull { it.id == id }?.confidence?.takeIf { it > 0f } ?: d

    /** Counters for enemy cards the deck file doesn't list, from card attributes. */
    private fun genericCounters(deck: Deck, threat: CardInfo?): List<CounterOption> {
        if (threat == null) return deck.cards.mapNotNull { id ->
            db.card(id)?.takeIf { it.type == CardType.TROOP }?.let { CounterOption(id, Anchor.INTERCEPT, 0.4f) }
        }
        return deck.cards.mapNotNull { id ->
            val c = db.card(id) ?: return@mapNotNull null
            when {
                threat.flying && !c.hitsAir -> null
                c.type == CardType.SPELL ->
                    if (threat.swarm && c.splash) CounterOption(id, Anchor.ON_TARGET, 0.7f) else null
                c.type == CardType.BUILDING ->
                    if (threat.buildingsOnly || threat.tank) CounterOption(id, Anchor.CENTER_PULL, 0.65f) else null
                threat.swarm && c.splash -> CounterOption(id, Anchor.INTERCEPT, 0.65f)
                threat.tank && c.swarm -> CounterOption(id, Anchor.INTERCEPT, 0.55f)
                threat.buildingsOnly -> CounterOption(id, Anchor.INTERCEPT, 0.5f)
                else -> CounterOption(id, Anchor.INTERCEPT, if (c.splash) 0.55f else 0.45f)
            }
        }
    }

    /** Seconds to wait before playing so the card meets the threat at the right moment. */
    private fun placeDelayS(anchor: Anchor, path: PathPrediction): Float = when (anchor) {
        // Drop the pull building when the unit is about to cross the river, not earlier
        // (earlier gives the opponent time to switch lanes).
        Anchor.CENTER_PULL -> ((path.timeToY(Grid.RIVER_MAX_Y + 1f) ?: 0f) - cfg.deploySeconds).coerceAtLeast(0f)
        else -> 0f
    }

    // ------------------------------------------------------------------ offense

    private fun offense(ctx: Ctx): Placement {
        val exact = ctx.deck.winCondition.script.filter { it.condition.mode == ctx.mode }
        val fallback = when (ctx.mode) {
            Mode.OVERTIME, Mode.COUNTERPUSH, Mode.DEFEND ->
                ctx.deck.winCondition.script.filter { it.condition.mode == Mode.SPELL_CYCLE || it.condition.mode == null }
            Mode.SPELL_CYCLE -> ctx.deck.winCondition.script.filter { it.condition.mode == null }
        }
        for (rule in exact + fallback) {
            if (!matches(rule, ctx)) continue
            applyRule(rule, ctx)?.let { return it }
        }
        val e = ctx.elixir
        if (e != null && e >= ctx.deck.thresholds.leakWarn) {
            cheapest(ctx)?.let { c ->
                val lane = pickLane(LaneChoice.WEAK, ctx)
                val tile = anchorTile(Anchor.BEHIND_TOWER, c, ctx, lane, null, ctx.deck)
                return Placement(c.id, tile.first, tile.second, 0.5f * ctx.handFactor,
                    "Elixir is full: cycle ${c.name} so you don't waste regeneration",
                    Action.CYCLE, ctx.mode, c.elixir, 0, lane)
            }
        }
        return waitPlacement(ctx, "Nothing worth playing: build elixir")
    }

    private fun matches(rule: WinRule, ctx: Ctx): Boolean {
        val c = rule.condition
        val f = ctx.frame
        if (c.elixirGte != null && (ctx.elixir == null || ctx.elixir < c.elixirGte)) return false
        if (c.enemyElixirLte != null && enemyElixir.value > c.enemyElixirLte) return false
        if (c.timeLeftLte != null && (f.timeLeftSec == null || f.timeLeftSec > c.timeLeftLte)) return false
        if (c.cardInHand != null && c.cardInHand !in ctx.available) return false
        if (c.enemyTowerHpLte != null) {
            val hp = listOfNotNull(f.towers.enemyLeft, f.towers.enemyRight).filter { it > 0 }.minOrNull()
            if (hp == null || hp > c.enemyTowerHpLte) return false
        }
        if (c.allyValueGte != null && ctx.allyValue < c.allyValueGte) return false
        return true
    }

    private fun applyRule(rule: WinRule, ctx: Ctx): Placement? {
        if (rule.action == Action.WAIT || rule.card == null) return waitPlacement(ctx, rule.reason)
        val card = if (rule.card == "cheapest") cheapest(ctx) else db.card(rule.card)?.takeIf { it.id in ctx.available }
        card ?: return null
        val lane = pickLane(rule.lane, ctx)
        val tile = anchorTile(rule.anchor ?: Anchor.BRIDGE, card, ctx, lane, null, ctx.deck)
        val waitMs = (ctx.waitFor(card.elixir) * 1000).toLong()
        return Placement(
            card = card.id, tileX = tile.first, tileY = tile.second,
            confidence = (0.7f * ctx.handFactor).coerceIn(0f, 1f),
            reason = "${ctx.deck.name}: ${rule.reason} (${card.name}, ${lane.name.lowercase()} lane)",
            action = rule.action, mode = ctx.mode, elixirCost = card.elixir,
            placeInMs = waitMs, lane = lane,
        )
    }

    private fun waitPlacement(ctx: Ctx, reason: String) = Placement(
        card = null, tileX = 0, tileY = 0, confidence = 0.5f, reason = reason,
        action = Action.WAIT, mode = ctx.mode, elixirCost = 0, placeInMs = 0, lane = null,
    )

    private fun cheapest(ctx: Ctx): CardInfo? = ctx.available
        .filter { it != ctx.deck.winCondition.primary }
        .mapNotNull { db.card(it) }
        .filter { it.type != CardType.SPELL }
        .minByOrNull { it.elixir }

    private fun pickLane(choice: LaneChoice, ctx: Ctx): Lane {
        val t = ctx.frame.towers
        val weak: Lane = when {
            t.enemyLeft == 0 && t.enemyRight != 0 -> Lane.LEFT
            t.enemyRight == 0 && t.enemyLeft != 0 -> Lane.RIGHT
            t.enemyLeft != null && t.enemyRight != null && t.enemyLeft != t.enemyRight ->
                if (t.enemyLeft < t.enemyRight) Lane.LEFT else Lane.RIGHT
            // Punish the lane opposite their last commitment.
            lastEnemyDeployLane != null -> if (lastEnemyDeployLane == Lane.LEFT) Lane.RIGHT else Lane.LEFT
            else -> Lane.RIGHT
        }
        return when (choice) {
            LaneChoice.WEAK -> weak
            LaneChoice.STRONG -> if (weak == Lane.LEFT) Lane.RIGHT else Lane.LEFT
            LaneChoice.LEFT -> Lane.LEFT
            LaneChoice.RIGHT -> Lane.RIGHT
            LaneChoice.SAME_AS_ALLY -> ctx.allyLane ?: weak
        }
    }

    // ------------------------------------------------------------------ tiles

    private fun anchorTile(
        anchor: Anchor, card: CardInfo, ctx: Ctx, lane: Lane, path: PathPrediction?, deck: Deck,
    ): Pair<Int, Int> {
        val lx = Grid.laneX(lane).toFloat()
        val side = if (lane == Lane.LEFT) -1f else 1f
        val (ax, ay) = when (anchor) {
            Anchor.CENTER_PULL -> (Grid.CENTER_X + side) to 11f
            Anchor.INTERCEPT -> {
                val p = path?.at(cfg.deploySeconds + 0.3f) ?: TilePoint(lx, 12f)
                p.x to minOf(p.y, Grid.OWN_MAX_Y + 0.4f) - 1.5f
            }
            Anchor.ON_TARGET -> {
                val p = path?.at(card.spellDelayS) ?: TilePoint(lx, 14f)
                p.x to p.y
            }
            Anchor.TOWER_FRONT -> lx to 10f
            Anchor.BEHIND_TOWER -> lx to 4f
            Anchor.KITE -> (lx - side * 3f) to 11f
            Anchor.BRIDGE -> lx to Grid.OWN_MAX_Y.toFloat()
            Anchor.BEHIND_KING -> Grid.CENTER_X.toFloat() to 1f
            Anchor.BACK_CORNER -> (if (lane == Lane.LEFT) 2f else 16f) to 1f
            Anchor.ENEMY_TOWER -> lx to 26f
            Anchor.BEHIND_TANK -> {
                val tank = ctx.tracks.filter { it.team == Team.ALLY && db.card(it.label)?.tank == true }
                    .maxByOrNull { db.cost(it.label) }
                if (tank != null) tank.x to tank.y - 2f else lx to 3f
            }
        }
        val radius = when (anchor) {
            Anchor.ON_TARGET, Anchor.BEHIND_TANK -> 0
            Anchor.INTERCEPT, Anchor.ENEMY_TOWER -> 1
            else -> 2
        }
        return refine(ax, ay, radius, card, ctx, deck)
    }

    /** Snaps to a deployable tile, then nudges toward the deck heatmap within [radius]. */
    private fun refine(ax: Float, ay: Float, radius: Int, card: CardInfo, ctx: Ctx, deck: Deck): Pair<Int, Int> {
        val bx = ax.roundToInt().coerceIn(1, Grid.W)
        val by = ay.roundToInt().coerceIn(1, Grid.H)
        var best = bx to by
        var bestScore = Float.NEGATIVE_INFINITY
        for (dx in -radius..radius) for (dy in -radius..radius) {
            val x = bx + dx; val y = by + dy
            if (!deployable(x, y, card, ctx)) continue
            val dist = hypot((x - ax), (y - ay))
            val s = deck.heat(x, y) - 0.2f * dist
            if (s > bestScore) { bestScore = s; best = x to y }
        }
        if (bestScore == Float.NEGATIVE_INFINITY) {
            // Nothing deployable nearby: clamp into own half.
            best = bx to by.coerceIn(1, maxOwnY(bx, ctx))
        }
        return best
    }

    private fun maxOwnY(x: Int, ctx: Ctx): Int {
        val t = ctx.frame.towers
        val pocket = if (x < Grid.CENTER_X) t.enemyLeft == 0 else if (x > Grid.CENTER_X) t.enemyRight == 0 else false
        return if (pocket) 21 else Grid.OWN_MAX_Y
    }

    private fun deployable(x: Int, y: Int, card: CardInfo, ctx: Ctx): Boolean {
        if (!Grid.inside(x, y)) return false
        if (card.canDeployAnywhere) return true
        return y <= maxOwnY(x, ctx)
    }

    private fun anchorText(a: Anchor) = when (a) {
        Anchor.CENTER_PULL -> "in the centre to pull it"
        Anchor.INTERCEPT -> "in front of its path"
        Anchor.ON_TARGET -> "on it"
        Anchor.TOWER_FRONT -> "in front of the tower"
        Anchor.BEHIND_TOWER -> "behind the tower"
        Anchor.KITE -> "beside it to kite toward the centre"
        Anchor.BRIDGE -> "at the bridge"
        Anchor.BEHIND_KING -> "behind the king"
        Anchor.BACK_CORNER -> "in the back corner"
        Anchor.ENEMY_TOWER -> "on their tower"
        Anchor.BEHIND_TANK -> "behind your tank"
    }

    private fun fmt1(v: Float) = String.format(java.util.Locale.US, "%.1f", v)

    private fun sigmoid(v: Float) = 1f / (1f + exp(-v))
}
