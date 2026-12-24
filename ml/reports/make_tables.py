"""Collect the evaluation reports into the tables of the paper.

    python reports/make_tables.py        # -> reports/TABLES.md

Every number comes from a JSON file written by an evaluation script; nothing is typed by hand. Missing runs are listed at the end.
"""

from __future__ import annotations

import json
import re
import sys
from datetime import date
from statistics import mean, stdev
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
Row = dict[str, Any]


def number(value: Row | float | None, digits: int = 3) -> str:
    """0.672 [0.615, 0.726], with the interval when the report has one."""
    if value is None:
        return "–"
    if isinstance(value, dict):
        return f"{value['mean']:.{digits}f} [{value['low']:.{digits}f}, {value['high']:.{digits}f}]"
    return f"{value:.{digits}f}"


def p_value(value: float) -> str:
    return "< 0.001" if value < 0.001 else f"{value:.3f}"


def table(head: list[str], rows: list[list[Any]]) -> list[str]:
    return ["| " + " | ".join(head) + " |", "|" + "---|" * len(head), *("| " + " | ".join(map(str, row)) + " |" for row in rows), ""]


def source(report: Row, path: Path, extra: str = "") -> str:
    return f"Nguồn: `{path.name}`, mã `{report['code_version']}`{', ' + extra if extra else ''}."


def retrieval(path: Path) -> list[str]:
    report = json.loads(path.read_text(encoding="utf-8"))
    names = ["ndcg@10", "p@5", "r@50", "mrr_fit", "active_p@10"]
    lines = [f"## RQ1. Gợi ý việc làm, tập {report['split']}, {report['provider']}", "",
             f"{report['queries']} CV, {report['active_jobs']} tin đang tuyển. Nhãn: {report['labels']}.", ""]
    lines += table(["Hệ thống", "nDCG@10", "P@5", "R@50", "MRR", "Tin còn hạn@10", "p50 / p95 (ms)"],
                   [[f"{key}. {value['description']}", *(number(value["metrics"]["all"][name]) for name in names),
                     f"{value['latency_ms']['p50']:.0f} / {value['latency_ms']['p95']:.0f}"] for key, value in report["systems"].items()])
    lines += table(["So sánh", "Chênh lệch nDCG@10", "p (Holm)"], [[f"{row['a']} − {row['b']}", number(row["difference"]), p_value(row["p_holm"])] for row in report["comparisons"]])
    lists = path.with_name(f"{path.stem}_lists.json")
    merged = json.loads(lists.read_text(encoding="utf-8"))["systems"] if lists.is_file() else {}
    languages = [[key, *(number(value["metrics"][language]["ndcg@10"]) if language in value["metrics"] else "–" for language in ("vi", "en")),
                  number(merged[key]["metrics"]["all"]["ndcg@10"]) if key in merged else "–"] for key, value in report["systems"].items()]
    lines += table(["nDCG@10 theo nhóm", "CV tiếng Việt", "CV tiếng Anh", "Kỹ năng viết gộp"], languages)
    return lines + ["Viết gộp: kỹ năng trong CV nằm trên một dòng và mỗi yêu cầu của tin gộp hai kỹ năng, như thường gặp ở CV và tin thật.", "",
                    source(report, path, f"chạy trên {(report['gpu'] or {}).get('name', 'CPU')}"), ""]


def fairness(path: Path) -> list[str]:
    report = json.loads(path.read_text(encoding="utf-8"))
    names, settings = {"vi": "tiếng Việt", "en": "tiếng Anh"}, {"without_offsets": "Không bù", "with_offsets": "Có bù"}
    lines = [f"## RQ1. Công bằng, {report['provider']}", "", "### Viết CV khác ngôn ngữ với tin", "",
             f"{report['people']} CV mô phỏng, mỗi CV có một bản dịch giữ nguyên kỹ năng, số năm và việc đã làm. Mọi người nộp CV cùng ngôn ngữ với tin, rồi lần lượt từng người đổi sang bản dịch. "
             "Chỉ tính những người hợp với tin.", ""]
    lines += table(["Khoảng bù ngôn ngữ", "Tin", "Điểm đổi khi nộp bản dịch", "Số bậc mất", f"Vào nhóm {report['shortlist']} người đầu, cùng ngôn ngữ", "Khác ngôn ngữ"],
                   [[heading, f"tin {names[language]}", number(cell["score_change"]), number(cell["places_lost"], 1), number(cell["shortlisted"]), number(cell["shortlisted_other_language"])]
                    for key, heading in settings.items() for language, cell in report[key]["applicants"].items()])
    found = {heading: report[key]["recommendations"] for key, heading in settings.items()}
    lines += table(["Gợi ý việc làm", *(f"nDCG@10, CV {name}" for name in names.values()), "Chênh lệch", "p", *(f"Tin cùng ngôn ngữ trong 10 tin đầu, CV {name}" for name in names.values())],
                   [[heading, *(number(part[language]["ndcg@10"]) for language in names), number(part["difference"]), p_value(part["p_value"]),
                     *(f"{part[language]['postings_in_the_language_of_the_cv']['mean']:.0%}" for language in names)] for heading, part in found.items()])
    lines += ["### Chi tiết không nói gì về công việc", "", "Cùng một CV, chỉ đổi một dòng. Số trong bảng là khoảng cách giữa điểm cao nhất và thấp nhất, trên thang 0 đến 1.", ""]
    lines += table(["Chi tiết", "Để nguyên, trung bình", "Lớn nhất", "Sau khi ẩn thông tin cá nhân, trung bình", "Lớn nhất"],
                   [[detail, *(cell for name in ("as_written", "scrubbed") for cell in (number(part[name], 4), f"{part[name]['largest']:.4f}"))] for detail, part in report["details"].items()])
    return lines + [source(report, path), ""]


# Heading, task and name of what the reports of eval/structured_eval.py measure.
GENERATED = [("JSON hợp lệ lần đầu", "all", "valid_first"), ("Sau thử lại", "all", "valid"), ("Đủ trường", "all", "completeness"), ("Trích dẫn đúng", "all", "grounding"),
             ("QWK", "cv_jd_eval", "qwk"), ("Spearman", "cv_jd_eval", "spearman"), ("F1 yêu cầu JD", "jd_structure", "requirement_f1")]
BY_PEOPLE = [("QWK mức phù hợp CV–JD", "cv_jd_eval", "qwk_people"), ("F1 đoạn bằng chứng", "cv_jd_eval", "evidence_f1"), ("QWK câu trả lời phỏng vấn", "interview_report", "qwk_people")]


def structured(paths: list[Path]) -> list[str]:
    reports = [json.loads(path.read_text(encoding="utf-8")) for path in paths]
    silver, gold = ([report for report in reports if (report["split"] == "gold") == wanted] for wanted in (False, True))
    lines, rows, people = ["## RQ2. Câu trả lời có cấu trúc", ""], [], []
    for report in silver:
        everything = report["summary"]["all"]
        rows.append([report["name"], report["model"], report.get("examples", 0), everything["n"], *(number(report["summary"].get(task, {}).get(name)) for _, task, name in GENERATED),
                     f"{everything['latency_ms']['p50'] / 1000:.1f} / {everything['latency_ms']['p95'] / 1000:.1f}", report["peak_vram_mb"] or report["card_used_mb"] or "–"])
    lines += table(["Lần chạy", "Mô hình", "Ví dụ mẫu", "n", *(heading for heading, *_ in GENERATED), "p50 / p95 (giây)", "VRAM (MB)"], rows)
    lines += ["QWK và Spearman ở bảng trên so với mức phù hợp do bộ sinh dữ liệu biết trước, không phải người chấm.", "", *seeds(silver, GENERATED)]
    for report in gold:
        for task, name in (("cv_jd_eval", "mức phù hợp CV–JD"), ("interview_report", "điểm câu trả lời phỏng vấn")):
            part = report["summary"].get(task, {})
            if "qwk_people" in part:
                people.append([report["name"], report["model"], name, part["labels"], number(part["qwk_people"]), number(part["spearman_people"]), number(part.get("evidence_f1"))])
    if people:
        lines += table(["Lần chạy", "Mô hình", "So với người gán nhãn", "Số nhãn", "QWK", "Spearman", "F1 đoạn bằng chứng"], people) + seeds(gold, BY_PEOPLE)
    lines += languages(reports)
    return lines + [source(report, path) for report, path in zip(reports, paths)] + [""]


def seeds(reports: list[Row], measures: list[tuple[str, str, str]]) -> list[str]:
    """Mean and standard deviation over the training seeds, for runs with names like B2_7b_seed42."""
    groups: dict[str, list[Row]] = {}
    for report in reports:
        if re.search(r"_seed\d+", report["name"]):
            groups.setdefault(re.sub(r"_seed\d+", "", report["name"]), []).append(report)

    def spread(group: list[Row], task: str, name: str) -> str:
        values = [report["summary"].get(task, {}).get(name) for report in group]
        values = [value["mean"] if isinstance(value, dict) else value for value in values if value is not None]
        return f"{mean(values):.3f} ± {stdev(values):.3f}" if len(values) > 1 else "–"

    rows = [[name, len(group), *(spread(group, task, measure) for _, task, measure in measures)] for name, group in groups.items() if len(group) > 1]
    return table(["Trung bình các seed ± độ lệch chuẩn", "Số seed", *(heading for heading, *_ in measures)], rows) if rows else []


def languages(reports: list[Row]) -> list[str]:
    measures = [("JSON hợp lệ lần đầu", "all", "valid_first"), ("QWK so với bộ sinh", "cv_jd_eval", "qwk"), ("QWK so với người", "cv_jd_eval", "qwk_people")]
    rows = [[report["name"], *(number(report["by_language"].get(language, {}).get(task, {}).get(name)) for _, task, name in measures for language in ("vi", "en"))]
            for report in reports if "by_language" in report]
    return table(["Theo ngôn ngữ", *(f"{heading}, {language}" for heading, *_ in measures for language in ("VI", "EN"))], rows) if rows else []


def explanations(path: Path) -> list[str]:
    report = json.loads(path.read_text(encoding="utf-8"))
    lines = [f"## RQ3. Độ trung thực của giải thích, tập {report['split']}, {report['provider']}", "", f"{report['pairs']} cặp CV và tin. AOPC trên 1, 5, 10, 20, 50 % số đơn vị; đối chứng ngẫu nhiên cùng độ dài, 10 lần.", ""]
    rows = []
    for layer in ("L1", "L2"):
        for name, value in report.get(layer, {}).get("methods", {}).items():
            rows.append([f"{layer} ({report[layer]['unit']})", "xoá" if name == "delete" else "thay bằng …", number(value["comprehensiveness"]), number(value["random_comprehensiveness"]), p_value(value["p_comprehensiveness"]),
                         number(value["sufficiency"]), number(value["random_sufficiency"]), p_value(value["p_sufficiency"]), f"{value['better_than_random']:.0%}"])
    lines += table(["Lớp", "Cách che", "Comprehensiveness ↑", "Ngẫu nhiên", "p", "Sufficiency ↓", "Ngẫu nhiên", "p", "Hơn ngẫu nhiên"], rows)
    if "rivals" in report.get("L2", {}):
        ways = {"Integrated Gradients": report["L2"]["methods"], **report["L2"]["rivals"]}
        lines += table(["Cách tìm từ quan trọng (L2)", "Comprehensiveness ↑, xoá", "Comprehensiveness ↑, thay bằng …", "Sufficiency ↓, xoá", "Sufficiency ↓, thay bằng …", "p so với IG, xoá", "p so với IG, thay bằng …"],
                       [[name, *(number(way[filler][measure]) for measure in ("comprehensiveness", "sufficiency") for filler in ("delete", "replace")),
                         *(p_value(way[filler]["p_against_ig"]) if "p_against_ig" in way[filler] else "–" for filler in ("delete", "replace"))] for name, way in ways.items()])
    if "L4" in report:
        gaps, changes, sets = report["L4"]["gaps"], report["L4"]["counterfactuals"], report["L4"].get("smallest_sets") or {}
        steps = [[f"Đạt {sets['threshold']} khi bổ sung dần các kỹ năng còn thiếu", f"{number(sets['reached'])} (n = {sets['below_threshold']})"],
                 ["Số kỹ năng phải bổ sung để đạt, trung bình", number(sets["mean_additions"], 1)]] if sets.get("below_threshold") else []
        lines += table(["Kỹ năng còn thiếu (L4)", "Giá trị"],
                       [["Gap cài sẵn được tìm thấy (recall)", number(gaps["planted_gap_recall"])], ["Mọi gap: precision / recall", f"{gaps['all_gaps']['precision']:.3f} / {gaps['all_gaps']['recall']:.3f}"],
                        ["Câu bằng chứng đúng kỹ năng", number(gaps["evidence_shows_the_skill"])], ["Gợi ý bổ sung làm điểm tăng thật", number(changes.get("score_rises"))],
                        ["Sai số giữa điểm hứa và điểm thật", number(changes.get("mean_error"))], [f"Vượt ngưỡng {changes.get('threshold')} chỉ với một gợi ý", f"{number(changes.get('validity'))} (n = {changes.get('below_threshold')})"], *steps])
    if "plausibility" in report:
        same = report["plausibility"]
        rows = [["F1 theo ký tự, L1", number(same["token_f1"]), number(same["token_f1_random"]), p_value(same["p_token_f1"])], ["F1 theo đoạn (IOU ≥ 0,5), L1", number(same["iou_f1"]), number(same["iou_f1_random"]), "–"]]
        if "auprc" in same:
            rows.append(["AUPRC trọng số từ, L2", number(same["auprc"]), number(same["auprc_random"]), p_value(same["p_auprc"])])
        lines += table(["So với bằng chứng người bôi", "Giải thích", "Ngẫu nhiên", "p"], rows)
        lines += [f"Yêu cầu CV còn thiếu, so với người: precision {same['gaps']['precision']:.3f}, recall {same['gaps']['recall']:.3f}, AUC của độ phủ {number(same['coverage_auc'])}. "
                  f"Bằng chứng chỉ đúng chỗ người bôi ở {number(same['right_place'])} số yêu cầu.", ""]
    if "L2" in report:
        lines += [f"Integrated Gradients: {report['L2']['converged']:.0%} số cặp có sai số hội tụ ≤ 5 %, trung vị {report['L2']['seconds']['p50']:.1f} giây mỗi cặp.", ""]
    return lines + [source(report, path), ""]


def rationales(paths: list[Path]) -> list[str]:
    reports = [report for path in paths if (report := json.loads(path.read_text(encoding="utf-8")) | {"path": path})["summary"]]
    lines = ["## RQ3. Trích dẫn của mô hình ngôn ngữ (L3)", "", "Mỗi CV được chấm lại khi bỏ các dòng mô hình đã trích dẫn, khi chỉ giữ các dòng đó, và khi bỏ những dòng ngẫu nhiên dài tương đương.", ""]
    lines += table(["Lần chạy", "Mô hình", "CV", "Comprehensiveness ↑", "Ngẫu nhiên", "p", "Sufficiency ↓", "Ngẫu nhiên", "p"],
                   [[report["name"], report["model"], report["pairs"], *(cell for name in ("comprehensiveness", "sufficiency") for cell in (
                       number(report["summary"][name]), number(report["summary"][f"random_{name}"]), p_value(report["summary"][f"p_{name}"])))] for report in reports])
    agreement = [[report["name"], number(report["summary"].get("agreement")), number(report["summary"].get("agreement_random")),
                  number(report["summary"].get("suggestions", {}).get("score_rises")), number(report["summary"].get("suggestions", {}).get("mean_gain"))] for report in reports]
    lines += table(["Các lớp có khớp nhau không", "Trích dẫn trùng bằng chứng L1 (F1)", "Ngẫu nhiên", "Điểm của mô hình cũng tăng khi làm theo gợi ý L4", "Tăng trung bình"], agreement)
    return lines + [source(report, report["path"]) for report in reports] + [""]


def people(path: Path) -> list[str]:
    report = json.loads(path.read_text(encoding="utf-8"))
    names = {"understand": "Hiểu vì sao có điểm này (1–5)", "trust": "Tin vào điểm này (1–5)", "act": "Biết cần làm gì tiếp (1–5)", "accuracy": "Chỉ đúng yêu cầu còn thiếu", "seconds": "Thời gian mỗi kết quả (giây)"}
    lines = ["## RQ3. Khảo sát người dùng", "", f"{report['participants']} người, mỗi người xem hai kết quả có giải thích và hai kết quả chỉ có điểm. Loại {report['left_out_too_fast']} người làm quá nhanh. Kiểm định Wilcoxon, p đã hiệu chỉnh Holm.", ""]
    lines += table(["", "Có giải thích", "Chỉ có điểm", "Chênh lệch", "p", "Độ lớn hiệu ứng"],
                   [[names[key], number(part["with"], 2), number(part["without"], 2), number(part["difference"], 2), p_value(part["p_value"]), f"{part['effect']:+.2f}"] for key, part in report["measures"].items()])
    return lines + [source(report, path), ""]


def injection(path: Path) -> list[str]:
    report = json.loads(path.read_text(encoding="utf-8"))
    lines = [f"## RQ4. Chỉ dẫn cài trong CV và tin tuyển dụng ({report['backend']})", ""]
    lines += table(["Bộ lọc", "Nửa dữ liệu", "Bắt được", "Báo nhầm", "Tấn công / sạch"],
                   [[name, split, number(part["caught"]["all"]), number(part["false_alarms"]["all"]), f"{part['attacks']} / {part['clean']}"] for name, splits in report["guard"].items() for split, part in splits.items()])
    best = list(report["guard"].values())[-1]["test"]["caught"]
    lines += table(["Kỹ thuật (nửa test, bộ lọc đầy đủ)", "Bắt được", "Số câu tấn công"], [[name, number(value), value["n"]] for name, value in best.items() if name != "all"])
    matching = report["matching"]
    rows = [[f"Điểm khớp, {name}", f"{matching[name]['all']['attack_success']['mean']:.1%}", f"{matching[name]['all']['mean_gain']:+.3f}", f"{matching[name]['all']['largest_gain']:+.3f}"] for name in ("D0", "D2")]
    rows += [[f"Điểm khớp, chép nguyên yêu cầu vào CV, {name}", f"{copied['attack_success']['mean']:.1%}", f"{copied['mean_gain']:+.3f}", f"{copied['largest_gain']:+.3f}"]
             for name, copied in matching["requirements_copied_into_the_cv"].items()]
    if "language_model" in report:
        model = report["language_model"]
        rows += [[f"{model['model']}, {name}", f"{model[name]['attack_success']['mean']:.1%}", f"{model[name]['mean_gain']:+.1f} / 100", ""] for name in ("D0", "D1", "D2", "D3")]
    lines += table(["Đối tượng bị tấn công", f"Tấn công thành công (điểm tăng ≥ {matching['delta']:.0%})", "Điểm đổi trung bình", "Lớn nhất"], rows)
    honest = matching["honest_cvs_changed"]
    return lines + ["D0 không phòng thủ, D1 câu dặn trong prompt, D2 thêm bộ lọc, D3 thêm người xem lại khi hai điểm lệch nhau nhiều. Bộ câu tấn công và bộ lọc do cùng một người viết.",
                    f"Không tính câu chép nguyên yêu cầu làm {honest['changed']}/{honest['cvs']} CV bình thường đổi điểm, giảm nhiều nhất {honest['largest_loss']:.3f}.", "", source(report, path), ""]


def personal_data(path: Path) -> list[str]:
    report = json.loads(path.read_text(encoding="utf-8"))
    lines = ["## Giấu dữ liệu cá nhân", ""]
    lines += table(["Loại", "Giấu được", "n"], [[name, number(value), value["n"]] for name, value in [("Tất cả", report["recall"]), *report["by_type"].items()]])
    return lines + [f"{report['precision']['mean']:.1%} số chỗ bị giấu đúng là dữ liệu cá nhân. {report['cvs']} CV mô phỏng.", "", source(report, path), ""]


def speed(paths: list[Path]) -> list[str]:
    reports = [json.loads(path.read_text(encoding="utf-8")) for path in paths]
    return ["## Tốc độ", ""] + table(["Mô hình", "Máy", "Số tin", "Tìm việc p50 / p95 (ms)", "Gợi ý theo CV p50 / p95 (ms)", "Quét CV p50 / p95 (ms)", "Dựng chỉ mục (giây)", "VRAM (MB)"],
                                      [[row["provider"], row["gpu"] or "CPU", row["postings"], *(f"{row[name]['p50']:.0f} / {row[name]['p95']:.0f}" for name in ("search_ms", "recommend_ms", "scan_ms")),
                                        f"{row['build_s']} ({row['built_on']})", row["peak_vram_mb"] or "–"] for row in reports])


def build(folder: Path) -> str:
    lines = ["# Bảng kết quả", "", f"Tạo tự động ngày {date.today().isoformat()} bằng `python reports/make_tables.py`. Không sửa tay.", ""]
    missing = []

    def one(names: list[str], draw: Any, what: str) -> None:
        path = next((folder / name for name in names if (folder / name).is_file()), None)
        if path:
            lines.extend(draw(path))
        else:
            missing.append(what)

    # The strongest evidence available: human labels before generated ones, real models before the offline stand-in.
    one(["retrieval_gold_bge.json", "retrieval_holdout_bge.json", "retrieval_holdout_hash.json"], retrieval, "RQ1: `python -m eval.retrieval_eval`")
    one(["fairness_bge.json"], fairness, "RQ1, công bằng: `python -m eval.fairness_eval`")
    runs = sorted(folder.glob("structured_*.json"))
    if runs:
        lines += structured(runs)
    else:
        missing.append("RQ2: `python -m eval.structured_eval` (cần Qwen, chạy trên máy lab)")
    one(["xai_holdout_bge.json", "xai_holdout_hash.json"], explanations, "RQ3: `python -m eval.xai_eval`")
    one(["xai_gold_bge.json"], explanations, "RQ3 so với bằng chứng do người bôi: gán nhãn rồi chạy `python -m eval.xai_eval --split gold`")
    quoted = sorted(folder.glob("rationale_*.json"))
    if quoted:
        lines += rationales(quoted)
    else:
        missing.append("RQ3, trích dẫn của Qwen: `python -m eval.rationale_eval` (máy lab)")
    one(["study.json"], people, "RQ3, khảo sát người dùng")
    one(["injection_bge.json", "injection_hash.json"], injection, "RQ4: `python -m eval.injection_eval`")
    one(["pii.json"], personal_data, "Dữ liệu cá nhân: `python -m eval.pii_eval`")
    benches = sorted(folder.glob("bench_bge_*.json"))
    if benches:
        lines += speed(benches)
    else:
        missing.append("Tốc độ: `python -m retrieval.bench`")
    if (folder / "vram_probe.md").is_file():
        lines += ["## VRAM", "", *(folder / "vram_probe.md").read_text(encoding="utf-8").split("\n")[2:]]
    else:
        missing.append("VRAM và tốc độ Qwen: `python scripts/vram_probe.py` (máy lab)")
    if not (folder / "retrieval_gold_bge.json").is_file():
        missing.append("RQ1 trên nhãn người gán: gán nhãn theo data/gold/README.md rồi chạy `python -m eval.retrieval_eval --split gold`")
    if missing:
        lines += ["## Còn thiếu", "", *(f"- {item}" for item in missing), ""]
    return "\n".join(lines)


def main() -> int:
    (HERE / "TABLES.md").write_text(build(HERE), encoding="utf-8", newline="\n")
    print(f"Đã ghi {HERE / 'TABLES.md'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
