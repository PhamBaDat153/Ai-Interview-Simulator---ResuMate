"""The training loop on a tiny random Qwen2: it must learn, stop, continue, and produce an adapter the service can load."""

import json
from pathlib import Path

import pytest

pytest.importorskip("torch")
pytest.importorskip("peft")

from tiny_models import tiny_qwen  # noqa: E402

from llm.backends import TransformersBackend  # noqa: E402
from llm.prompts import Message  # noqa: E402
from settings import ROOT, Settings  # noqa: E402
from train import sft_qlora  # noqa: E402
from train.sft_qlora import SftConfig, balanced, encode, evaluate, load_examples, train  # noqa: E402

BAR = "=" * 20


def row(number, cv="Java SQL", answer='{"reply": "Chào bạn", "ended": false}'):
    return {"id": f"r{number}", "task": ("cv_jd_eval", "interview_turn")[number % 2], "completion": answer,
            "messages": [{"role": "system", "content": "Bạn là người phỏng vấn"},
                         {"role": "user", "content": f"Quy tắc quan trọng\n{BAR} CV {BAR}\n{cv}\n{BAR} END INPUT {BAR}"}]}


@pytest.fixture(scope="module")
def model(tmp_path_factory):
    return str(tiny_qwen(tmp_path_factory.mktemp("qwen")))


@pytest.fixture()
def config(model, tmp_path):
    for name, count in (("train", 12), ("dev", 3)):
        (tmp_path / f"{name}.jsonl").write_text("".join(json.dumps(row(number), ensure_ascii=False) + "\n" for number in range(count)), encoding="utf-8")
    return SftConfig(model=model, output_dir=str(tmp_path / "out"), max_seq_length=400, learning_rate=0.02, gradient_accumulation_steps=2,
                     epochs=4, eval_every=6, train_file=str(tmp_path / "train.jsonl"), dev_file=str(tmp_path / "dev.jsonl"))


def test_answers_are_never_cut_and_long_cvs_are(model):
    from transformers import AutoTokenizer

    tokenizer = AutoTokenizer.from_pretrained(model)
    short = encode(tokenizer, row(0), 400)
    text = tokenizer.decode(short.ids)
    assert tokenizer.decode(short.ids[-short.answer:]) == row(0)["completion"] + "<|im_end|>"
    assert text.startswith("<|im_start|>system") and "Java SQL" in text

    long = encode(tokenizer, row(0, cv="Java SQL\n" * 900), 1600)
    assert len(long.ids) <= 1600 and long.ids[-long.answer:] == short.ids[-short.answer:]
    assert "Quy tắc quan trọng" in tokenizer.decode(long.ids)
    assert encode(tokenizer, row(0, cv="Java SQL\n" * 900), 200) is None


def test_small_samples_contain_every_task():
    rows = [{"task": "a", "n": n} for n in range(10)] + [{"task": "b", "n": n} for n in range(2)]
    assert [item["task"] for item in balanced(rows, 5)] == ["a", "b", "a", "b", "a"]


def test_training_learns_and_the_service_can_use_the_adapter(config, model):
    report = train(config)
    dev = [entry["dev_loss"] for entry in report["history"] if "dev_loss" in entry]
    assert report["steps"] == 24 and dev[-1] < dev[0] - 0.2

    def served(adapter):
        return TransformersBackend(Settings(llm_backend="transformers", llm_model=model, llm_adapter=adapter, llm_context=700, llm_max_output=20, llm_timeout=60))

    base, tuned = served(""), served(f"{config.output_dir}/seed42")
    examples = load_examples(tuned.tokenizer, Path(config.dev_file), config.max_seq_length)
    assert evaluate(tuned.net, examples) == pytest.approx(report["best_dev_loss"], abs=0.05)
    assert evaluate(base.net, examples) > report["best_dev_loss"] + 0.2
    assert isinstance(tuned.generate("interview_turn", [Message("user", "Chào")]), str)


def test_an_interrupted_run_continues_and_ends_at_the_same_point(config, monkeypatch):
    whole = train(config)["history"]
    second = SftConfig(**{**config.__dict__, "output_dir": config.output_dir + "_2"})
    calls, real = [], sft_qlora.evaluate

    def stop_after_two(*args):
        calls.append(1)
        if len(calls) == 3:
            raise KeyboardInterrupt
        return real(*args)

    monkeypatch.setattr(sft_qlora, "evaluate", stop_after_two)
    with pytest.raises(KeyboardInterrupt):
        train(second)
    monkeypatch.setattr(sft_qlora, "evaluate", real)
    continued = train(second)["history"]
    assert [entry["step"] for entry in continued] == list(range(1, 25))
    # Dropout differs after the restart, the learning rate and the data order do not.
    assert [entry["learning_rate"] for entry in continued] == [entry["learning_rate"] for entry in whole]
    assert continued[-1]["dev_loss"] == pytest.approx(whole[-1]["dev_loss"], rel=0.5)


@pytest.mark.parametrize("name", ["sft_default", "sft_3b_fallback"])
def test_config_files_load(name):
    config = SftConfig.load(ROOT / f"train/configs/{name}.yaml", seed=13)
    assert config.seed == 13 and config.model.startswith("Qwen/Qwen2.5-") and config.lora_r == 16


def test_too_long_rows_are_reported(config, model, capsys, tmp_path):
    from transformers import AutoTokenizer

    (tmp_path / "mixed.jsonl").write_text("\n".join(json.dumps(item) for item in (row(0), row(1, answer="x " * 500))), encoding="utf-8")
    assert len(load_examples(AutoTokenizer.from_pretrained(model), tmp_path / "mixed.jsonl", 400)) == 1
    assert "1/2 mẫu" in capsys.readouterr().out
