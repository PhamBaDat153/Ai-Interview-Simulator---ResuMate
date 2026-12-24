"""Write docs/engineering/api_v2.yaml from the code and the example answers shared with the website's tests.

    python scripts/export_api.py

tests/test_api_v2_contract.py fails when the file no longer matches the code.
"""

from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Any

import yaml

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

TARGET = ROOT.parent / "docs/engineering/api_v2.yaml"
EXAMPLES = ROOT.parent / "Source/src/test/resources/ml"

INTRO = """\
Hợp đồng giữa trang web (Source/) và dịch vụ ML (ml/serve). Tệp này được sinh từ code, không sửa tay:
chạy `python scripts/export_api.py` trong thư mục ml.

Mọi lời gọi trừ /health phải có header X-Internal-Token khi INTERNAL_ML_TOKEN được đặt.
Điểm nằm trong khoảng 0 đến 1. Vị trí start, end tính trên văn bản đã ẩn thông tin cá nhân, theo ký tự Unicode.
"""

STATUS = {
    "400": "Yêu cầu sai định dạng. Chỉ nêu tên trường sai, không lặp lại nội dung.",
    "401": "Thiếu hoặc sai X-Internal-Token",
    "404": "Tin tuyển dụng không có trong chỉ mục",
    "411": "Thiếu Content-Length",
    "413": "Văn bản quá dài",
    "422": "Bỏ các câu ra lệnh cho AI thì không còn nội dung nào",
    "429": "Hàng đợi của mô hình ngôn ngữ đã đầy. Header Retry-After cho biết chờ bao nhiêu giây.",
    "500": "Lỗi không lường trước",
    "503": "Mô hình ngôn ngữ chưa sẵn sàng",
}

# path: (summary, description, example file, extra statuses)
ENDPOINTS = {
    "/health": ("Tình trạng dịch vụ", "Không cần token. Cho biết hồ sơ đang chạy, phiên bản, chỉ mục, mô hình và bộ nhớ GPU.", None, ()),
    "/v2/security/scan": ("Ẩn thông tin cá nhân và tìm câu ra lệnh cho AI",
                          "Bắt buộc trước khi lưu bất kỳ CV hay tin tuyển dụng nào. Số dòng của văn bản được giữ nguyên.", "security_scan", ("413",)),
    "/v2/jobs/search": ("Ô tìm việc", "Tìm theo nghĩa và theo từ, có dấu hay không dấu đều được. Chỉ trả về tin còn hạn, trừ khi only_active là false.",
                        "jobs_search", ()),
    "/v2/jobs/recommend": ("Việc phù hợp với một CV",
                           "explanation.coverage cho biết từng yêu cầu khớp với cụm nào trong CV (best_cv_span) và câu nào có dùng cụm đó (sentence); missing là phần của yêu cầu chưa thấy trong CV; years có khi yêu cầu nói số năm kinh nghiệm. "
                           "counterfactuals là điểm mới nếu CV có thêm kỹ năng đó. language chỉ là ngôn ngữ của CV, không lọc bớt tin.",
                           "jobs_recommend", ("413", "422")),
    "/v2/candidates/rank": ("Xếp hạng hồ sơ theo một tin",
                            "Câu ra lệnh cho AI và câu chép nguyên từ tin bị bỏ trước khi chấm; injection_flags và copied_requirements là số câu như vậy.",
                            "candidates_rank", ("413",)),
    "/v2/explain": ("Giải thích một cặp CV và tin", "Gửi job_id (tin trong chỉ mục) hoặc job (cả tin). token_attribution chạy Integrated Gradients, "
                    "cần GPU và mất vài giây.", None, ("404", "413", "422")),
    "/v2/index/upsert": ("Thêm hoặc cập nhật một tin", "Gửi lại cùng một tin không gây thay đổi.", None, ()),
    "/v2/index/delete": ("Gỡ một tin", "", None, ()),
    "/v2/index/rebuild": ("Thay toàn bộ chỉ mục", "", None, ("413",)),
    "/v2/index/stats": ("Số tin và checksum", "checksum là 16 ký tự hex đầu của SHA-256 trên các dòng job_id|updated_at đã sắp xếp, nối bằng xuống dòng. "
                        "Trang web so với cơ sở dữ liệu của mình để biết hai bên có lệch không.", "index_stats", ()),
    "/v2/generate": ("Câu trả lời JSON của mô hình ngôn ngữ",
                     "content theo đúng lược đồ ml/schemas/<task>.json. Sau hai lần vẫn sai lược đồ thì trả về 200 với content là null và "
                     "error là invalid_output, để không bị hiểu nhầm là dịch vụ hỏng.", "generate", ("413", "429", "503")),
}


def document() -> dict[str, Any]:
    from serve.app import create_app
    from settings import Settings

    raw = create_app(Settings()).openapi()
    schemas = {name: _clean(schema) for name, schema in raw["components"]["schemas"].items() if "ValidationError" not in name}
    schemas["Error"] = {"type": "object", "properties": {"detail": {"type": "string"}}}
    errors = {f"E{status}": {"description": description, "content": {"application/json": {"schema": {"$ref": "#/components/schemas/Error"}}}}
              for status, description in STATUS.items()}

    paths = {}
    for path, methods in raw["paths"].items():
        summary, description, example, extra = ENDPOINTS[path]
        for method, operation in methods.items():
            answer = {"type": "object"} if example is None else {"type": "object", "example": json.loads((EXAMPLES / f"{example}.json").read_text(encoding="utf-8"))}
            common = () if path == "/health" else ("401",) if method == "get" else ("400", "401", "411")
            paths[path] = {method: {
                "summary": summary, **({"description": description} if description else {}),
                **({"security": []} if path == "/health" else {}),
                **({"requestBody": operation["requestBody"]} if "requestBody" in operation else {}),
                "responses": {"200": {"description": "Thành công", "content": {"application/json": {"schema": answer}}}}
                | {status: {"$ref": f"#/components/responses/E{status}"} for status in sorted({*common, *extra, "500"})}}}

    return {"openapi": "3.1.0", "info": {"title": "ResuMate ML", "version": raw["info"]["version"], "description": INTRO},
            "servers": [{"url": "http://127.0.0.1:8000"}], "security": [{"InternalToken": []}], "paths": paths,
            "components": {"securitySchemes": {"InternalToken": {"type": "apiKey", "in": "header", "name": "X-Internal-Token"}},
                           "responses": errors, "schemas": schemas}}


def _clean(node: Any) -> Any:
    """Pydantic repeats every field name as a title."""
    if isinstance(node, dict):
        return {key: _clean(value) for key, value in node.items() if not (key == "title" and isinstance(value, str))}
    return [_clean(item) for item in node] if isinstance(node, list) else node


class _Dumper(yaml.SafeDumper):
    """Writes texts of several lines as blocks."""

    def ignore_aliases(self, data: Any) -> bool:
        return True


_Dumper.add_representer(str, lambda dumper, value: dumper.represent_scalar("tag:yaml.org,2002:str", value, "|" if "\n" in value else None))


def text() -> str:
    return yaml.dump(document(), Dumper=_Dumper, allow_unicode=True, sort_keys=False, width=140)


if __name__ == "__main__":
    TARGET.write_text(text(), encoding="utf-8", newline="\n")
    print(f"đã ghi {TARGET}")
