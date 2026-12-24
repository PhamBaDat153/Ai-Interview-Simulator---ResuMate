"""The parts of eval/xai_eval.py that do not need real models. Plausibility is tested in test_gold.py."""

from types import SimpleNamespace

import pytest

from eval import xai_eval
from eval.xai_eval import Words, against_rivals, smallest_sets
from xai.faithfulness import Faithfulness


class Counting:
    """Every skill is worth a fixed number of points; unknown ones cannot be suggested."""

    def __init__(self, points, start=0.3):
        self.points, self.start = points, start

    def rank(self, job, texts, *, counterfactual=False):
        def match(text):
            lines = text.split("\n")
            final = self.start + sum(value for skill, value in self.points.items() if f"- {skill}" in lines)
            return SimpleNamespace(final=final, counterfactuals=[{"add": [skill], "score_before": final, "score_after": final + value}
                                                                 for skill, value in self.points.items() if f"- {skill}" not in lines])
        return [match(text) for text in texts]


def test_the_smallest_set_of_missing_skills():
    rows = [{"anchor_job_id": "j", "cv_text": text} for text in ("CV", "CV\n- Java", "CV\n- Java\n- Docker")]
    found = smallest_sets(rows, Counting({"SQL": 0.05, "Java": 0.3, "Docker": 0.15}), {"j": None})
    # From 0.30: Java and Docker reach 0.75. With Java: Docker alone is enough. The third is there already.
    assert (found["cvs"], found["below_threshold"], found["reached"]["mean"], found["additions"]) == (3, 2, 1, {"1": 1, "2": 1})

    never = smallest_sets(rows[:1], Counting({"SQL": 0.05}), {"j": None})
    assert never["reached"]["mean"] == 0 and never["additions"] == {} and never["mean_additions"] is None
    assert smallest_sets(rows, Counting({}, start=0.9), {"j": None})["reached"] is None


def test_simpler_methods_are_compared_pair_by_pair():
    def result(value):
        return dict.fromkeys(xai_eval.FILLERS, Faithfulness(value, 0.1, 0.05, 0.3))

    results = [Words(result(0.4 + n / 100), {"Gradient × Input": result(0.1 + n / 100), "Attention rollout": result(0.4 + n / 100)}, [], 0.01, 1.0) for n in range(12)]
    rivals = against_rivals(results)
    assert rivals["Gradient × Input"]["delete"]["comprehensiveness"]["mean"] == pytest.approx(0.155) and rivals["Gradient × Input"]["delete"]["p_against_ig"] < 0.01
    assert rivals["Attention rollout"]["replace"]["p_against_ig"] == 1
