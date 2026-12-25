import json

import pytest

from eval.data import CVS, GOLD_QRELS, RetrievalSet, read_jsonl, written_as_lists
from eval.retrieval_eval import SYSTEMS, Remember, compare, main, score_ranking
from retrieval.encoder import HashEncoder


def test_expired_postings_are_never_right_answers():
    graded = {"open": 2.0, "expired": 2.0}
    first_open = score_ranking(["open", "expired"], graded, {"open"})
    first_expired = score_ranking(["expired", "open"], graded, {"open"})
    assert first_open["ndcg@10"] == 1 and first_expired["ndcg@10"] < 1
    assert first_open["active_p@10"] == 0.1


def test_shared_answers_are_computed_once_and_kept_apart():
    class Counting(HashEncoder):
        texts = 0

        def encode(self, texts, *, tokens=False):
            self.texts += len(texts)
            return super().encode(texts, tokens=tokens)

    encoder = Counting()
    shared = Remember(encoder)
    assert shared.provider == "hash"
    shared.encode(["a", "b", "a"])
    shared.encode(["b", "c"])
    assert encoder.texts == 3
    assert shared.encode(["a"], tokens=True)[0].tokens is not None and shared.encode(["a"])[0].tokens is None


def test_comparisons_are_paired_and_corrected():
    report = {name: {"per_query": [{"ndcg@10": value + 0.01 * index} for index in range(12)]} for name, value in (("A0", 0.2), ("A4", 0.6))}
    (row,) = compare(report)
    assert (row["a"], row["b"]) == ("A4", "A0") and row["difference"]["mean"] == pytest.approx(0.4) and row["p_holm"] < 0.01


def test_whole_run_on_a_few_queries(tmp_path, monkeypatch):
    monkeypatch.setattr("eval.data.ROOT", tmp_path)
    whole = RetrievalSet.load("holdout", limit=2)
    keep = {key for query in whole.queries for key in list(whole.qrels[query["cv_id"]])[:20]}
    small = RetrievalSet(whole.queries, whole.qrels, [job for job in whole.jobs if job.job_id in keep],
                         {key: row for key, row in whole.raw_jobs.items() if key in keep})
    monkeypatch.setattr("eval.retrieval_eval.RetrievalSet.load", classmethod(lambda cls, *args: small))
    out = tmp_path / "report.json"
    assert main(["--backend", "hash", "--timed", "1", "--out", str(out)]) == 0
    report = json.loads(out.read_text(encoding="utf-8"))
    assert set(report["systems"]) == set(SYSTEMS) and report["queries"] == 2 and report["comparisons"]


def test_the_same_people_and_postings_can_be_written_as_lists():
    plain = RetrievalSet.load("holdout", limit=3)
    lists = written_as_lists(plain)
    before, after = plain.queries[0]["cv_text"], lists.queries[0]["cv_text"]
    heading = "KỸ NĂNG" if "KỸ NĂNG" in before else "SKILLS"
    first, second = [line[2:] for line in before.split(heading + "\n")[1].split("\n")[:2]]
    assert f"{first}, {second}" in after.split(heading + "\n")[1].split("\n")[0] and len(after.split("\n")) < len(before.split("\n"))

    key = plain.jobs[0].job_id
    old, new = plain.raw_jobs[key]["requirements"], lists.raw_jobs[key]["requirements"]
    assert len(new) < len(old) and new[0]["text"].startswith(old[0]["text"] + ", ")
    assert lists.qrels == plain.qrels


def test_a_third_of_the_labelled_people_is_kept_for_tuning(tmp_path):
    people = {row["cv_id"]: row for row in read_jsonl(CVS) if row["split"] == "holdout"}
    labels = tmp_path / "qrels.jsonl"
    labels.write_text("".join(json.dumps({"query_id": name, "job_id": "j", "rel": 2}) + "\n" for name in people), encoding="utf-8")
    tuning, final = ({query["cv_id"] for query in RetrievalSet.load(split, labels).queries} for split in ("gold_dev", "gold"))
    assert (len(tuning), len(final)) == (30, 60) and tuning | final == set(people)
    assert len({people[name]["occupation"] for name in tuning}) == 15
    assert sum(people[name]["language"] == "vi" for name in tuning) == 15


def test_missing_gold_labels_are_reported(capsys):
    if GOLD_QRELS.read_text(encoding="utf-8").strip():
        pytest.skip("đã có nhãn gold")
    assert main(["--split", "gold"]) == 2
    assert "Chưa có nhãn" in capsys.readouterr().err
