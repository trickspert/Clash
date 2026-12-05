package com.sandbox.crhelper.deck

import org.json.JSONArray
import org.json.JSONObject

class DeckParseException(msg: String) : Exception(msg)

/** Parses assets/decks.json (schema_version 1). Pure: no Android dependencies besides org.json. */
object DeckParser {

    fun parse(text: String): DeckDb {
        val root = JSONObject(text)
        val version = root.optInt("schema_version", -1)
        if (version != 1) throw DeckParseException("Unsupported schema_version $version")

        val cardsObj = root.getJSONObject("cards")
        val cards = LinkedHashMap<String, CardInfo>()
        for (id in cardsObj.keys()) cards[id] = parseCard(id, cardsObj.getJSONObject(id))

        val decksArr = root.getJSONArray("decks")
        val decks = (0 until decksArr.length()).map { parseDeck(decksArr.getJSONObject(it), cards) }
        if (decks.isEmpty()) throw DeckParseException("No decks")
        return DeckDb(cards, decks)
    }

    private fun parseCard(id: String, o: JSONObject) = CardInfo(
        id = id,
        name = o.getString("name"),
        elixir = o.getInt("elixir"),
        type = when (val t = o.getString("type")) {
            "troop" -> CardType.TROOP
            "building" -> CardType.BUILDING
            "spell" -> CardType.SPELL
            else -> throw DeckParseException("Card $id: unknown type $t")
        },
        flying = o.optBoolean("flying"),
        hitsAir = o.optBoolean("hits_air"),
        buildingsOnly = o.optBoolean("buildings_only"),
        splash = o.optBoolean("splash"),
        swarm = o.optBoolean("swarm"),
        tank = o.optBoolean("tank"),
        deployAnywhere = o.optBoolean("deploy_anywhere"),
        speed = o.optDouble("speed", 0.0).toFloat(),
        threat = o.optInt("threat", 1),
        spellRadius = o.optDouble("spell_radius", 0.0).toFloat(),
        spellDelayS = o.optDouble("spell_delay_s", 0.0).toFloat(),
    )

    private fun parseDeck(o: JSONObject, cards: Map<String, CardInfo>): Deck {
        val id = o.getString("deck_id")
        val deckCards = o.getJSONArray("cards").strings()
        if (deckCards.size != 8) throw DeckParseException("Deck $id must have 8 cards, has ${deckCards.size}")
        deckCards.forEach { if (it !in cards) throw DeckParseException("Deck $id: unknown card $it") }

        val th = o.getJSONObject("elixir_thresholds")
        val thresholds = ElixirThresholds(
            defendMin = th.getDouble("defend_min").toFloat(),
            pushMin = th.getDouble("push_min").toFloat(),
            spellCycleMin = th.getDouble("spell_cycle_min").toFloat(),
            leakWarn = th.getDouble("leak_warn").toFloat(),
        )

        val countersObj = o.getJSONObject("counters")
        val counters = HashMap<String, List<CounterOption>>()
        for (threat in countersObj.keys()) {
            val arr = countersObj.getJSONArray(threat)
            counters[threat] = (0 until arr.length()).map {
                val c = arr.getJSONObject(it)
                val card = c.getString("card")
                if (card !in deckCards) throw DeckParseException("Deck $id: counter $card not in deck")
                CounterOption(card, anchor(c.getString("anchor")), c.getDouble("effectiveness").toFloat().coerceIn(0f, 1f))
            }
        }

        val hm = o.getJSONArray("placement_heatmap")
        if (hm.length() != Grid.W) throw DeckParseException("Deck $id: heatmap must be ${Grid.W} columns")
        val heatmap = Array(Grid.W) { x ->
            val col = hm.getJSONArray(x)
            if (col.length() != Grid.H) throw DeckParseException("Deck $id: heatmap column $x must have ${Grid.H} rows")
            FloatArray(Grid.H) { y -> col.getDouble(y).toFloat().coerceIn(0f, 1f) }
        }

        val wc = o.getJSONObject("win_condition")
        val scriptArr = wc.getJSONArray("script")
        val script = (0 until scriptArr.length()).map { parseRule(scriptArr.getJSONObject(it)) }

        return Deck(
            id = id,
            name = o.getString("name"),
            archetype = o.optString("archetype"),
            cards = deckCards,
            thresholds = thresholds,
            counters = counters,
            heatmap = heatmap,
            winCondition = WinCondition(wc.getString("primary"), wc.optString("summary"), script),
        )
    }

    private fun parseRule(o: JSONObject): WinRule {
        val w = o.getJSONObject("when")
        val d = o.getJSONObject("do")
        return WinRule(
            condition = RuleCondition(
                mode = w.optStringOrNull("mode")?.let { Mode.valueOf(it) },
                elixirGte = w.optFloatOrNull("elixir_gte"),
                enemyElixirLte = w.optFloatOrNull("enemy_elixir_lte"),
                timeLeftLte = w.optFloatOrNull("time_left_lte")?.toInt(),
                cardInHand = w.optStringOrNull("card_in_hand"),
                enemyTowerHpLte = w.optFloatOrNull("enemy_tower_hp_lte")?.toInt(),
                allyValueGte = w.optFloatOrNull("ally_value_gte"),
            ),
            action = Action.valueOf(d.getString("action")),
            card = d.optStringOrNull("card"),
            anchor = d.optStringOrNull("anchor")?.let(::anchor),
            lane = when (d.optString("lane", "weak")) {
                "weak" -> LaneChoice.WEAK
                "strong" -> LaneChoice.STRONG
                "left" -> LaneChoice.LEFT
                "right" -> LaneChoice.RIGHT
                "same_as_ally" -> LaneChoice.SAME_AS_ALLY
                else -> LaneChoice.WEAK
            },
            reason = o.optString("reason"),
        )
    }

    private fun anchor(s: String) = try {
        Anchor.valueOf(s)
    } catch (e: IllegalArgumentException) {
        throw DeckParseException("Unknown anchor $s")
    }

    private fun JSONArray.strings() = (0 until length()).map { getString(it) }
    private fun JSONObject.optStringOrNull(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null
    private fun JSONObject.optFloatOrNull(k: String): Float? = if (has(k) && !isNull(k)) getDouble(k).toFloat() else null
}
