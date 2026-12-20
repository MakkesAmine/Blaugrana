"""Reference implementation of the stadium layout and generator of the shared test vectors.

The Java and TypeScript generators must reproduce exactly the counts and (within 1e-6) the
coordinates written to stadium/spec/vectors.json.

Run:  python -I scripts/gen_stadium_vectors.py
"""
import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SPEC = json.loads((ROOT / "stadium/spec/camp-nou.json").read_text(encoding="utf-8"))


def point_at(s, d, length, width):
    """Position and inward unit normal at arc length s on the loop around the pitch at offset d."""
    hl, hw = length / 2, width / 2
    q = math.pi * d / 2
    segs = [hl, q, width, q, length, q, width, q, hl]
    for k, seg in enumerate(segs):
        if s < seg or k == len(segs) - 1:
            t = s
            break
        s -= seg
    if k == 0:
        return t, -(hw + d), 0.0, 1.0
    if k == 8:
        return -hl + t, -(hw + d), 0.0, 1.0
    if k in (1, 3, 5, 7):
        cx, cy, a0 = {1: (hl, -hw, -90.0), 3: (hl, hw, 0.0), 5: (-hl, hw, 90.0), 7: (-hl, -hw, 180.0)}[k]
        phi = math.radians(a0) + t / d
        return cx + d * math.cos(phi), cy + d * math.sin(phi), -math.cos(phi), -math.sin(phi)
    if k == 2:
        return hl + d, -hw + t, -1.0, 0.0
    if k == 4:
        return hl - t, hw + d, 0.0, -1.0
    return -hl - d, hw - t, 1.0, 0.0  # k == 6


def generate(spec):
    length, width = spec["pitch"]["length"], spec["pitch"]["width"]
    sectors = []
    counters = {}
    for group in spec["sectors"]:
        for _ in range(group["count"]):
            counters[group["side"]] = counters.get(group["side"], 0) + 1
            sectors.append((group["side"], counters[group["side"]]))
    S = len(sectors)
    seats = []
    for tier in spec["tiers"]:
        for r in range(tier["rows"]):
            d = tier["offset"] + r * tier["rowDepth"]
            perimeter = 2 * length + 2 * width + 2 * math.pi * d
            n = int(math.floor(perimeter / tier["seatWidth"]))
            step = perimeter / n
            for k in range(S):
                a = (k * n + S - 1) // S
                b = ((k + 1) * n + S - 1) // S
                for i in range(a + tier["aisleSeats"], b):
                    number = i - (a + tier["aisleSeats"]) + 1
                    side, sec = sectors[k]
                    x, y, nx, ny = point_at((i + 0.5) * step, d, length, width)
                    group = "TRIBUNA" if side == "TRIBUNA" else "LATERAL" if side == "LATERAL" else "GOAL"
                    seats.append({
                        "index": len(seats), "tier": tier["id"], "side": side, "sector": sec,
                        "row": r + 1, "number": number, "zone": tier["id"] + "_" + group,
                        "accessible": (r + 1) <= tier["accessibleRows"] and number <= tier["accessiblePerSector"],
                        "premium": tier["premium"],
                        "x": x, "y": y, "z": tier["baseHeight"] + tier["rise"] * r, "nx": nx, "ny": ny,
                    })
    return seats


if __name__ == "__main__":
    seats = generate(SPEC)
    per_tier, per_side = {}, {}
    for s in seats:
        per_tier[s["tier"]] = per_tier.get(s["tier"], 0) + 1
        per_side[s["side"]] = per_side.get(s["side"], 0) + 1
    picks = sorted(set(list(range(0, len(seats), 997)) + [len(seats) - 1]
                       + [next(s["index"] for s in seats if s["tier"] == t["id"]) for t in SPEC["tiers"]]))
    out = {
        "total": len(seats), "perTier": per_tier, "perSide": per_side,
        "accessible": sum(1 for s in seats if s["accessible"]),
        "premium": sum(1 for s in seats if s["premium"]),
        "samples": [seats[i] for i in picks],
    }
    (ROOT / "stadium/spec/vectors.json").write_text(json.dumps(out, indent=1), encoding="utf-8")
    print(out["total"], per_tier, per_side, "accessible", out["accessible"], "samples", len(out["samples"]))
