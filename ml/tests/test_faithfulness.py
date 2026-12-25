import pytest

from xai.faithfulness import FILLER, erase, faithfulness, keep

TEXT = "Java giỏi. Thích bơi. Hay đọc sách. Nấu ăn ngon."
UNITS = [(0, 10), (11, 21), (22, 35), (36, 48)]


def by_java(texts):
    """A model that only looks at one word."""
    return [0.8 if "Java" in text else 0.2 for text in texts]


def test_erase_and_keep():
    assert erase(TEXT, [UNITS[1]]) == "Java giỏi.  Hay đọc sách. Nấu ăn ngon."
    assert erase(TEXT, [UNITS[1], UNITS[0]], filler=FILLER) == "… … Hay đọc sách. Nấu ăn ngon."
    assert erase("abcdef", [(0, 3), (2, 4)]) == "ef", "overlapping spans are removed once"
    assert keep(TEXT, [UNITS[0]], UNITS).strip() == "Java giỏi."


def test_definitions():
    # f(x) = 0.80, f(x without r) = 0.45, f(r) = 0.70 (section 7.3 of the protocol)
    value = {"r rest": 0.80, " rest": 0.45, "r ": 0.70}
    result = faithfulness(lambda texts: [value[text] for text in texts], "r rest", [(0, 1), (2, 6)], shares=[0.5], draws=0)
    assert result.comprehensiveness == pytest.approx(0.35) and result.sufficiency == pytest.approx(0.10)


def test_aopc_is_the_mean_over_the_shares():
    # comp = 0.10, 0.28, 0.40 -> 0.260 (section 7.4)
    units = [(index, index + 1) for index in range(10)]
    drop = {0: 0.0, 1: 0.10, 2: 0.28, 5: 0.40}
    result = faithfulness(lambda texts: [1 - drop.get(10 - len(text), 0) for text in texts], "abcdefghij", units, shares=[0.1, 0.2, 0.5], draws=0)
    assert result.comprehensiveness == pytest.approx(0.26)


@pytest.mark.parametrize("filler", ["", FILLER])
def test_true_explanations_beat_random_ones_and_wrong_ones_do_not(filler):
    right = faithfulness(by_java, TEXT, UNITS, filler=filler)
    assert right.better_than_random and right.sufficiency == pytest.approx(0)
    wrong = faithfulness(by_java, TEXT, UNITS[::-1], filler=filler)
    assert not wrong.better_than_random


def test_result_does_not_depend_on_luck():
    assert faithfulness(by_java, TEXT, UNITS) == faithfulness(by_java, TEXT, UNITS)
    assert faithfulness(by_java, "", []).comprehensiveness == 0
