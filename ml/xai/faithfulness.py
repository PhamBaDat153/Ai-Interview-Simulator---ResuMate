"""Does the explanation name the text the score really depends on? (ERASER; docs/research/09_metrics_protocol.md, section 4)

comprehensiveness = f(x) - f(x without the rationale)    high is good
sufficiency       = f(x) - f(only the rationale)         low is good

Both are averaged over rationales of 1, 5, 10, 20 and 50 % of the units (AOPC) and compared with random units of the
same total length. Erased text is either deleted or replaced by a neutral filler: removing text gives the model an
input it has never seen, so a conclusion should hold for both variants.
"""

from __future__ import annotations

import random
from dataclasses import dataclass
from typing import Callable, Sequence

Span = tuple[int, int]
# Scores several variants of one text at once.
ScoreFn = Callable[[list[str]], Sequence[float]]

SHARES = (0.01, 0.05, 0.10, 0.20, 0.50)
FILLER = "…"


@dataclass(frozen=True)
class Faithfulness:
    comprehensiveness: float
    sufficiency: float
    random_comprehensiveness: float
    random_sufficiency: float

    @property
    def better_than_random(self) -> bool:
        return self.comprehensiveness > self.random_comprehensiveness and self.sufficiency < self.random_sufficiency


def erase(text: str, spans: Sequence[Span], *, filler: str = "") -> str:
    """The text without the spans."""
    pieces, position = [], 0
    for start, end in sorted(spans):
        pieces += [text[position:max(start, position)], filler]
        position = max(position, end)
    return "".join([*pieces, text[position:]])


def keep(text: str, spans: Sequence[Span], units: Sequence[Span], *, filler: str = "") -> str:
    """The text without all units that are not part of the spans."""
    chosen = set(spans)
    return erase(text, [unit for unit in units if unit not in chosen], filler=filler)


def faithfulness(score: ScoreFn, text: str, ranked: Sequence[Span], *, shares: Sequence[float] = SHARES, draws: int = 10,
                 filler: str = "", seed: int = 42) -> Faithfulness:
    """``ranked`` holds every unit of the text (sentences or tokens), most important first."""
    if not ranked:
        return Faithfulness(0.0, 0.0, 0.0, 0.0)

    chance = random.Random(seed)
    sizes = [max(1, round(len(ranked) * share)) for share in shares]
    chosen = {size: list(ranked[:size]) for size in sizes}
    controls = {size: [_random_units(ranked, chosen[size], chance) for _ in range(draws)] for size in chosen}

    # Every variant is scored once, however many averages it takes part in.
    variants = [text]
    for size, rationale in chosen.items():
        for spans in [rationale, *controls[size]]:
            variants += [erase(text, spans, filler=filler), keep(text, spans, ranked, filler=filler)]
    unique = list(dict.fromkeys(variants))
    value = dict(zip(unique, score(unique)))
    full = value[text]

    def drops(spans: Sequence[Span]) -> tuple[float, float]:
        return full - value[erase(text, spans, filler=filler)], full - value[keep(text, spans, ranked, filler=filler)]

    own = [drops(chosen[size]) for size in sizes]
    other = [drops(spans) for size in sizes for spans in controls[size]]
    return Faithfulness(_mean([row[0] for row in own]), _mean([row[1] for row in own]),
                        _mean([row[0] for row in other]), _mean([row[1] for row in other]))


def _random_units(units: Sequence[Span], rationale: Sequence[Span], chance: random.Random) -> list[Span]:
    """Whole units in random order until they are about as long as the rationale."""
    wanted = sum(end - start for start, end in rationale)
    chosen: list[Span] = []
    length = 0
    for unit in chance.sample(list(units), len(units)):
        size = unit[1] - unit[0]
        # Take the unit only when that brings the total closer to the wanted length.
        if not chosen or abs(length + size - wanted) < abs(length - wanted):
            chosen.append(unit)
            length += size
    return chosen


def _mean(values: Sequence[float]) -> float:
    return sum(values) / len(values) if values else 0.0
