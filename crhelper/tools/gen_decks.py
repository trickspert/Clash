#!/usr/bin/env python3
"""Generates app/src/main/assets/decks.json.

Run from the crhelper/ directory:  python3 tools/gen_decks.py

Everything here is a SANDBOX model of the arena, not measured game data:
  * Elixir costs are the publicly listed card costs.
  * speed (tiles/s), threat (1-10), effectiveness (0-1), spell radius and delay
    are hand-tuned heuristics for the simulator. Tune them; nothing reads them
    from the game.
  * Arena grid: 17 columns (x = 1..17, left to right) by 32 rows
    (y = 1 at the player's king, y = 32 at the enemy king).
    Own half y 1..15, river y 16..17, enemy half y 18..32.
    Lanes: left bridge x = 4, right bridge x = 14, centre x = 9.
"""
import json
import math
import os

W, H = 17, 32

# ---------------------------------------------------------------- card catalog
# id: (name, elixir, type, flags, speed, threat, spell_radius, spell_delay_s)
# flags: F flying, A hits air, B targets buildings only, S splash,
#        W swarm, T tank, D deploy anywhere
SLOW, MED, FAST, VFAST = 0.75, 1.0, 1.5, 2.0
CARDS = {
    # Hog 2.6
    "hog_rider":        ("Hog Rider", 4, "troop", "B", VFAST, 7, 0, 0),
    "musketeer":        ("Musketeer", 4, "troop", "A", MED, 5, 0, 0),
    "ice_golem":        ("Ice Golem", 2, "troop", "BT", SLOW, 2, 0, 0),
    "ice_spirit":       ("Ice Spirit", 1, "troop", "AS", VFAST, 1, 0, 0),
    "skeletons":        ("Skeletons", 1, "troop", "W", FAST, 1, 0, 0),
    "cannon":           ("Cannon", 3, "building", "", 0, 1, 0, 0),
    "fireball":         ("Fireball", 4, "spell", "AS", 0, 3, 2.5, 1.0),
    "the_log":          ("The Log", 2, "spell", "S", 0, 2, 1.5, 0.3),
    # Golem beatdown
    "golem":            ("Golem", 8, "troop", "BT", SLOW, 9, 0, 0),
    "night_witch":      ("Night Witch", 4, "troop", "W", MED, 5, 0, 0),
    "baby_dragon":      ("Baby Dragon", 4, "troop", "FAS", FAST, 4, 0, 0),
    "lumberjack":       ("Lumberjack", 4, "troop", "", VFAST, 5, 0, 0),
    "mega_minion":      ("Mega Minion", 3, "troop", "FA", MED, 3, 0, 0),
    "tornado":          ("Tornado", 3, "spell", "AS", 0, 2, 3.0, 0.5),
    "lightning":        ("Lightning", 6, "spell", "AS", 0, 4, 3.5, 1.0),
    "barbarian_barrel": ("Barbarian Barrel", 2, "spell", "S", 0, 2, 1.5, 0.3),
    # Log Bait
    "goblin_barrel":    ("Goblin Barrel", 3, "spell", "WD", FAST, 6, 1.5, 1.1),
    "princess":         ("Princess", 3, "troop", "AS", MED, 3, 0, 0),
    "goblin_gang":      ("Goblin Gang", 3, "troop", "W", VFAST, 3, 0, 0),
    "knight":           ("Knight", 3, "troop", "T", MED, 3, 0, 0),
    "inferno_tower":    ("Inferno Tower", 5, "building", "A", 0, 1, 0, 0),
    "rocket":           ("Rocket", 6, "spell", "AS", 0, 5, 2.0, 1.5),
    # Common opponent threats (not in the three bundled decks)
    "giant":            ("Giant", 5, "troop", "BT", SLOW, 7, 0, 0),
    "pekka":            ("P.E.K.K.A", 7, "troop", "T", SLOW, 8, 0, 0),
    "balloon":          ("Balloon", 5, "troop", "FB", MED, 8, 0, 0),
    "royal_giant":      ("Royal Giant", 6, "troop", "BT", SLOW, 7, 0, 0),
    "x_bow":            ("X-Bow", 6, "building", "", 0, 7, 0, 0),
    "miner":            ("Miner", 3, "troop", "D", FAST, 4, 0, 0),
    "minion_horde":     ("Minion Horde", 5, "troop", "FAW", FAST, 6, 0, 0),
    "minions":          ("Minions", 3, "troop", "FAW", FAST, 3, 0, 0),
    "wizard":           ("Wizard", 5, "troop", "AS", MED, 5, 0, 0),
    "witch":            ("Witch", 5, "troop", "AS", MED, 5, 0, 0),
    "skeleton_army":    ("Skeleton Army", 3, "troop", "W", FAST, 5, 0, 0),
    "mega_knight":      ("Mega Knight", 7, "troop", "ST", MED, 8, 0, 0),
    "electro_wizard":   ("Electro Wizard", 4, "troop", "A", FAST, 4, 0, 0),
    "valkyrie":         ("Valkyrie", 4, "troop", "ST", MED, 4, 0, 0),
    "zap":              ("Zap", 2, "spell", "AS", 0, 1, 2.5, 0.2),
    "arrows":           ("Arrows", 3, "spell", "AS", 0, 2, 4.0, 1.0),
    "poison":           ("Poison", 4, "spell", "AS", 0, 3, 3.5, 1.0),
}


def card_json(cid, row):
    name, elixir, ctype, flags, speed, threat, radius, delay = row
    return {
        "name": name, "elixir": elixir, "type": ctype,
        "flying": "F" in flags, "hits_air": "A" in flags,
        "buildings_only": "B" in flags, "splash": "S" in flags, "swarm": "W" in flags,
        "tank": "T" in flags, "deploy_anywhere": "D" in flags,
        "speed": speed, "threat": threat, "spell_radius": radius, "spell_delay_s": delay,
    }


# ---------------------------------------------------------------- heatmaps
def heatmap(peaks):
    """peaks: (x, y, amplitude, sigma). Returns [17][32] (x-major), values 0..1.
    River rows (16-17) are always 0. Enemy-half values only come from peaks
    placed there (spell / deploy-anywhere targets)."""
    grid = [[0.0] * H for _ in range(W)]
    for xi in range(W):
        for yi in range(H):
            x, y = xi + 1, yi + 1
            if 16 <= y <= 17:
                continue
            v = 0.0
            for px, py, amp, sig in peaks:
                if (py <= 15) != (y <= 15):
                    continue
                d2 = (x - px) ** 2 + (y - py) ** 2
                v = max(v, amp * math.exp(-d2 / (2 * sig * sig)))
            grid[xi][yi] = round(v, 2)
    return grid


def counters(table):
    return {threat: [{"card": c, "anchor": a, "effectiveness": e} for c, a, e in opts]
            for threat, opts in table.items()}


def rule(when, action, card, anchor, lane, reason):
    return {"when": when, "do": {"action": action, "card": card, "anchor": anchor, "lane": lane},
            "reason": reason}


HOG_26 = {
    "deck_id": "hog_2_6",
    "name": "Hog 2.6 Cycle",
    "archetype": "cycle",
    "cards": ["hog_rider", "musketeer", "ice_golem", "ice_spirit", "skeletons", "cannon", "fireball", "the_log"],
    "elixir_thresholds": {"defend_min": 1, "push_min": 7, "spell_cycle_min": 4, "leak_warn": 9.5},
    "counters": counters({
        "hog_rider": [("cannon", "CENTER_PULL", .9), ("skeletons", "INTERCEPT", .7), ("ice_golem", "CENTER_PULL", .6)],
        "golem": [("cannon", "CENTER_PULL", .7), ("skeletons", "INTERCEPT", .6), ("musketeer", "BEHIND_TOWER", .6)],
        "giant": [("cannon", "CENTER_PULL", .8), ("skeletons", "INTERCEPT", .7)],
        "royal_giant": [("cannon", "CENTER_PULL", .7), ("skeletons", "INTERCEPT", .6)],
        "balloon": [("musketeer", "TOWER_FRONT", .8), ("ice_spirit", "INTERCEPT", .4)],
        "pekka": [("skeletons", "INTERCEPT", .7), ("cannon", "CENTER_PULL", .6), ("ice_golem", "KITE", .5)],
        "mega_knight": [("ice_golem", "KITE", .6), ("cannon", "CENTER_PULL", .6), ("skeletons", "INTERCEPT", .6)],
        "goblin_barrel": [("the_log", "ON_TARGET", .95), ("ice_spirit", "ON_TARGET", .6)],
        "goblin_gang": [("the_log", "ON_TARGET", .9), ("ice_spirit", "INTERCEPT", .5)],
        "skeleton_army": [("the_log", "ON_TARGET", .95), ("ice_spirit", "INTERCEPT", .7)],
        "minion_horde": [("fireball", "ON_TARGET", .85), ("musketeer", "TOWER_FRONT", .5)],
        "minions": [("ice_spirit", "INTERCEPT", .7), ("musketeer", "TOWER_FRONT", .7)],
        "wizard": [("fireball", "ON_TARGET", .8), ("ice_golem", "INTERCEPT", .4)],
        "witch": [("fireball", "ON_TARGET", .7), ("ice_golem", "KITE", .5)],
        "musketeer": [("fireball", "ON_TARGET", .8)],
        "miner": [("skeletons", "INTERCEPT", .8), ("ice_spirit", "INTERCEPT", .6)],
        "x_bow": [("ice_golem", "INTERCEPT", .6), ("musketeer", "TOWER_FRONT", .4)],
        "lumberjack": [("skeletons", "INTERCEPT", .7), ("cannon", "CENTER_PULL", .6)],
        "baby_dragon": [("musketeer", "TOWER_FRONT", .7)],
        "night_witch": [("musketeer", "TOWER_FRONT", .5), ("ice_golem", "KITE", .4)],
        "electro_wizard": [("fireball", "ON_TARGET", .7)],
        "princess": [("the_log", "ON_TARGET", .9)],
        "knight": [("skeletons", "INTERCEPT", .7), ("ice_golem", "INTERCEPT", .5)],
        "valkyrie": [("ice_golem", "KITE", .6), ("cannon", "CENTER_PULL", .5)],
    }),
    "placement_heatmap": heatmap([
        (9, 11, 1.0, 1.5), (4, 10, .8, 1.5), (14, 10, .8, 1.5),
        (4, 15, .6, 1.0), (14, 15, .6, 1.0), (4, 4, .4, 1.2), (14, 4, .4, 1.2),
        (4, 26, .7, 1.0), (14, 26, .7, 1.0),
    ]),
    "win_condition": {
        "primary": "hog_rider",
        "summary": "Defend cheaply, answer with Hog at the bridge; cycle back to Hog faster than their counter.",
        "script": [
            rule({"mode": "COUNTERPUSH", "card_in_hand": "hog_rider", "elixir_gte": 4},
                 "PUSH", "hog_rider", "BRIDGE", "same_as_ally", "Counterpush: Hog joins the surviving defenders"),
            rule({"mode": "OVERTIME", "card_in_hand": "hog_rider", "elixir_gte": 6},
                 "PUSH", "hog_rider", "BRIDGE", "weak", "Overtime: Hog on the weaker tower with backup elixir"),
            rule({"mode": "SPELL_CYCLE", "enemy_tower_hp_lte": 600, "card_in_hand": "fireball", "elixir_gte": 4},
                 "SPELL", "fireball", "ENEMY_TOWER", "weak", "Tower is in Fireball range: spell-cycle it"),
            rule({"mode": "SPELL_CYCLE", "card_in_hand": "hog_rider", "elixir_gte": 7},
                 "PUSH", "hog_rider", "BRIDGE", "weak", "Hog with 3 elixir left for their answer"),
            rule({"mode": "SPELL_CYCLE", "card_in_hand": "hog_rider", "enemy_elixir_lte": 3, "elixir_gte": 4},
                 "PUSH", "hog_rider", "BRIDGE", "weak", "Opponent is low on elixir: punish now"),
            rule({"mode": "SPELL_CYCLE", "elixir_gte": 9},
                 "CYCLE", "cheapest", "BEHIND_TOWER", "weak", "Don't leak elixir: cycle the cheapest card"),
        ],
    },
}

GOLEM = {
    "deck_id": "golem_beatdown",
    "name": "Golem Beatdown",
    "archetype": "beatdown",
    "cards": ["golem", "night_witch", "baby_dragon", "lumberjack", "mega_minion", "tornado", "lightning", "barbarian_barrel"],
    "elixir_thresholds": {"defend_min": 2, "push_min": 8, "spell_cycle_min": 6, "leak_warn": 9.8},
    "counters": counters({
        "hog_rider": [("lumberjack", "INTERCEPT", .7), ("mega_minion", "INTERCEPT", .6), ("tornado", "ON_TARGET", .5)],
        "giant": [("lumberjack", "INTERCEPT", .7), ("mega_minion", "INTERCEPT", .6)],
        "royal_giant": [("lumberjack", "INTERCEPT", .7), ("mega_minion", "INTERCEPT", .6)],
        "balloon": [("mega_minion", "INTERCEPT", .8), ("baby_dragon", "TOWER_FRONT", .6), ("tornado", "ON_TARGET", .6)],
        "pekka": [("mega_minion", "INTERCEPT", .7), ("night_witch", "INTERCEPT", .5)],
        "mega_knight": [("mega_minion", "INTERCEPT", .7), ("baby_dragon", "TOWER_FRONT", .5)],
        "goblin_barrel": [("barbarian_barrel", "ON_TARGET", .9), ("baby_dragon", "BEHIND_TOWER", .7)],
        "goblin_gang": [("barbarian_barrel", "ON_TARGET", .85), ("baby_dragon", "TOWER_FRONT", .8)],
        "skeleton_army": [("baby_dragon", "INTERCEPT", .9), ("barbarian_barrel", "ON_TARGET", .9)],
        "minion_horde": [("baby_dragon", "TOWER_FRONT", .8), ("tornado", "ON_TARGET", .6)],
        "minions": [("baby_dragon", "TOWER_FRONT", .8), ("mega_minion", "INTERCEPT", .6)],
        "wizard": [("lumberjack", "INTERCEPT", .7), ("lightning", "ON_TARGET", .7)],
        "witch": [("lumberjack", "INTERCEPT", .7), ("lightning", "ON_TARGET", .7)],
        "musketeer": [("lumberjack", "INTERCEPT", .7), ("lightning", "ON_TARGET", .6)],
        "miner": [("lumberjack", "INTERCEPT", .6), ("mega_minion", "INTERCEPT", .6)],
        "x_bow": [("lightning", "ON_TARGET", .7), ("lumberjack", "INTERCEPT", .6)],
        "inferno_tower": [("lightning", "ON_TARGET", .9)],
        "golem": [("mega_minion", "INTERCEPT", .6), ("lumberjack", "INTERCEPT", .6)],
        "valkyrie": [("mega_minion", "INTERCEPT", .7), ("baby_dragon", "TOWER_FRONT", .6)],
        "knight": [("mega_minion", "INTERCEPT", .7)],
        "princess": [("barbarian_barrel", "ON_TARGET", .9)],
    }),
    "placement_heatmap": heatmap([
        (2, 1, 1.0, 1.5), (16, 1, 1.0, 1.5), (9, 1, .8, 1.5),
        (4, 10, .6, 1.5), (14, 10, .6, 1.5), (9, 9, .5, 2.0),
        (4, 26, .6, 1.0), (14, 26, .6, 1.0),
    ]),
    "win_condition": {
        "primary": "golem",
        "summary": "Take tower damage early, build to 10, drop Golem in the back, stack support behind it.",
        "script": [
            rule({"mode": "COUNTERPUSH", "ally_value_gte": 8, "card_in_hand": "night_witch", "elixir_gte": 4},
                 "PUSH", "night_witch", "BEHIND_TANK", "same_as_ally", "Support the Golem: Night Witch behind it"),
            rule({"mode": "COUNTERPUSH", "ally_value_gte": 8, "card_in_hand": "baby_dragon", "elixir_gte": 4},
                 "PUSH", "baby_dragon", "BEHIND_TANK", "same_as_ally", "Support the Golem: Baby Dragon behind it"),
            rule({"mode": "OVERTIME", "card_in_hand": "golem", "elixir_gte": 8},
                 "PUSH", "golem", "BACK_CORNER", "weak", "Overtime: Golem in the back of the weak lane"),
            rule({"mode": "SPELL_CYCLE", "time_left_lte": 60, "card_in_hand": "golem", "elixir_gte": 8},
                 "PUSH", "golem", "BACK_CORNER", "weak", "Double elixir: Golem now, support follows"),
            rule({"mode": "SPELL_CYCLE", "card_in_hand": "golem", "elixir_gte": 10},
                 "PUSH", "golem", "BACK_CORNER", "weak", "Full elixir: start the Golem push in the back"),
            rule({"mode": "SPELL_CYCLE", "enemy_tower_hp_lte": 900, "card_in_hand": "lightning", "elixir_gte": 6},
                 "SPELL", "lightning", "ENEMY_TOWER", "weak", "Lightning can finish the tower"),
            rule({"mode": "SPELL_CYCLE", "elixir_gte": 9.8},
                 "CYCLE", "cheapest", "BEHIND_KING", "weak", "Golem not in hand: cycle cheaply behind the king"),
            rule({"mode": "SPELL_CYCLE"},
                 "WAIT", None, None, "weak", "Build elixir for the Golem push"),
        ],
    },
}

LOG_BAIT = {
    "deck_id": "log_bait",
    "name": "Log Bait",
    "archetype": "bait",
    "cards": ["goblin_barrel", "princess", "goblin_gang", "knight", "inferno_tower", "rocket", "ice_spirit", "the_log"],
    "elixir_thresholds": {"defend_min": 1, "push_min": 6, "spell_cycle_min": 6, "leak_warn": 9.5},
    "counters": counters({
        "hog_rider": [("inferno_tower", "CENTER_PULL", .9), ("goblin_gang", "INTERCEPT", .7), ("knight", "INTERCEPT", .5)],
        "golem": [("inferno_tower", "CENTER_PULL", .95)],
        "giant": [("inferno_tower", "CENTER_PULL", .9)],
        "royal_giant": [("inferno_tower", "CENTER_PULL", .9)],
        "pekka": [("inferno_tower", "CENTER_PULL", .9), ("goblin_gang", "INTERCEPT", .6)],
        "mega_knight": [("inferno_tower", "CENTER_PULL", .8), ("knight", "INTERCEPT", .5)],
        "balloon": [("inferno_tower", "CENTER_PULL", .9), ("ice_spirit", "INTERCEPT", .4)],
        "goblin_barrel": [("the_log", "ON_TARGET", .95)],
        "goblin_gang": [("the_log", "ON_TARGET", .9), ("princess", "TOWER_FRONT", .6)],
        "skeleton_army": [("the_log", "ON_TARGET", .95), ("princess", "BEHIND_TOWER", .6)],
        "minion_horde": [("princess", "BEHIND_TOWER", .7)],
        "minions": [("princess", "BEHIND_TOWER", .7), ("goblin_gang", "INTERCEPT", .6), ("ice_spirit", "INTERCEPT", .6)],
        "wizard": [("knight", "INTERCEPT", .7), ("rocket", "ON_TARGET", .6)],
        "witch": [("knight", "INTERCEPT", .7), ("rocket", "ON_TARGET", .5)],
        "musketeer": [("knight", "INTERCEPT", .6), ("goblin_gang", "INTERCEPT", .6)],
        "miner": [("goblin_gang", "INTERCEPT", .7), ("knight", "INTERCEPT", .7)],
        "x_bow": [("rocket", "ON_TARGET", .8), ("knight", "INTERCEPT", .6)],
        "lumberjack": [("goblin_gang", "INTERCEPT", .7), ("knight", "INTERCEPT", .6)],
        "baby_dragon": [("inferno_tower", "CENTER_PULL", .7), ("princess", "BEHIND_TOWER", .5)],
        "valkyrie": [("knight", "INTERCEPT", .6), ("inferno_tower", "CENTER_PULL", .6)],
        "knight": [("goblin_gang", "INTERCEPT", .7), ("knight", "INTERCEPT", .6)],
        "princess": [("the_log", "ON_TARGET", .9)],
    }),
    "placement_heatmap": heatmap([
        (9, 10, 1.0, 1.5), (4, 9, .7, 1.5), (14, 9, .7, 1.5),
        (4, 4, .6, 1.2), (14, 4, .6, 1.2), (4, 15, .5, 1.0), (14, 15, .5, 1.0),
        (4, 26, .9, 1.0), (14, 26, .9, 1.0),
    ]),
    "win_condition": {
        "primary": "goblin_barrel",
        "summary": "Bait out their small spell, then Goblin Barrel; Rocket finishes towers in overtime.",
        "script": [
            rule({"mode": "OVERTIME", "enemy_tower_hp_lte": 1500, "card_in_hand": "rocket", "elixir_gte": 6},
                 "SPELL", "rocket", "ENEMY_TOWER", "weak", "Overtime: Rocket the damaged tower"),
            rule({"mode": "COUNTERPUSH", "card_in_hand": "goblin_barrel", "elixir_gte": 3},
                 "PUSH", "goblin_barrel", "ENEMY_TOWER", "same_as_ally", "Barrel while their tower targets your counterpush"),
            rule({"mode": "SPELL_CYCLE", "enemy_tower_hp_lte": 1000, "card_in_hand": "rocket", "elixir_gte": 6},
                 "SPELL", "rocket", "ENEMY_TOWER", "weak", "Rocket range: spell-cycle the tower"),
            rule({"mode": "SPELL_CYCLE", "card_in_hand": "goblin_barrel", "elixir_gte": 6},
                 "PUSH", "goblin_barrel", "ENEMY_TOWER", "weak", "Barrel with enough elixir to answer their spell follow-up"),
            rule({"mode": "SPELL_CYCLE", "card_in_hand": "princess", "elixir_gte": 8},
                 "PUSH", "princess", "BRIDGE", "weak", "Princess at the bridge baits their small spell"),
            rule({"mode": "SPELL_CYCLE", "elixir_gte": 9.5},
                 "CYCLE", "cheapest", "BEHIND_TOWER", "weak", "Don't leak elixir: cycle the cheapest card"),
        ],
    },
}


def main():
    db = {
        "schema_version": 1,
        "grid": {"width": W, "height": H, "own_max_y": 15, "river": [16, 17],
                 "lane_x": {"left": 4, "right": 14}, "center_x": 9},
        "cards": {cid: card_json(cid, row) for cid, row in CARDS.items()},
        "decks": [HOG_26, GOLEM, LOG_BAIT],
    }
    for d in db["decks"]:
        for c in d["cards"]:
            assert c in CARDS, c
        for threat, opts in d["counters"].items():
            assert threat in CARDS, threat
            for o in opts:
                assert o["card"] in d["cards"], (d["deck_id"], o)
        assert len(d["placement_heatmap"]) == W and all(len(col) == H for col in d["placement_heatmap"])

    out = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "decks.json")
    text = json.dumps(db, indent=1)
    # Put each heatmap column on one line so the file stays readable.
    import re
    text = re.sub(r"\[\s*((?:-?\d+(?:\.\d+)?,\s*)+-?\d+(?:\.\d+)?)\s*\]",
                  lambda m: "[" + ",".join(s.strip() for s in m.group(1).split(",")) + "]", text)
    with open(out, "w") as f:
        f.write(text + "\n")
    print("wrote", os.path.normpath(out), len(text), "bytes")


if __name__ == "__main__":
    main()
