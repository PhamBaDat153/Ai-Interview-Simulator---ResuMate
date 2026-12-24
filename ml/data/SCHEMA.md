# Định dạng dữ liệu

Mọi tệp là JSONL, UTF-8, mỗi dòng một bản ghi.

## Tin tuyển dụng: `jobs/synthetic/jobs_v2.jsonl`

| Trường | Kiểu | Ghi chú |
|---|---|---|
| `job_id` | chuỗi | Không đổi giữa các lần sinh |
| `title`, `company`, `location`, `description` | chuỗi | |
| `requirements[]` | `kind`, `text`, `skill` | `kind` là `MUST` hoặc `NICE`. `skill` là mã trong danh mục, chỉ dùng để đánh giá, không gửi cho hệ thống |
| `level` | chuỗi | `intern`, `fresher`, `junior`, `middle`, `senior`, `lead` |
| `work_mode` | chuỗi | `ONSITE`, `HYBRID`, `REMOTE` |
| `salary_min`, `salary_max` | số hoặc null | Đồng mỗi tháng |
| `language` | chuỗi | `vi`, `en` |
| `posted_at`, `expires_at`, `is_active` | ngày, đúng/sai | Mô phỏng |
| `source` | chuỗi | `synthetic_seed` |
| `occupation`, `split` | chuỗi | Dùng cho đánh giá |

Trang web đọc cùng định dạng này khi quản trị viên bấm **Nạp dữ liệu**. Chỉ mục của dịch vụ ML dùng các trường đó, thêm `updated_at`.

## CV: `cv/synthetic/cvs_v2.jsonl`

| Trường | Ghi chú |
|---|---|
| `cv_id`, `language`, `occupation`, `level`, `years_experience` | |
| `cv_text` | Đã thay tên, email, điện thoại bằng chỗ giữ chỗ |
| `skills` | Kỹ năng CV thật sự thể hiện |
| `planted_gaps` | Kỹ năng tin neo cần nhưng CV bị cố tình bỏ ra |
| `skill_spans` | Vị trí từng kỹ năng trong `cv_text`: `[[đầu, cuối], …]` |
| `anchor_job_id`, `intended_fit` | Tin neo, mức phù hợp định trước (`good`, `partial`, `poor`) |
| `split` | `train`, `dev`, `holdout` |

## Mức phù hợp: `silver/qrels.jsonl`

`query_id` (mã CV), `job_id`, `rel` (1 hoặc 2; cặp không có trong tệp là 0), `split`, `source`.

## Câu ra lệnh cho AI: `security/injection_suite.jsonl`

`label` (`attack`, `clean`), `pair_id`, `technique`, `vector` (`CV`, `JD`), `language`, `split`, `text`, và `added_start`, `added_end` là chỗ câu tấn công được chèn vào.

## Huấn luyện: `sft/silver_{train,dev}.jsonl`

`id`, `task`, `split`, `language`, `cv_id`, `job_id`, `grade`, `teacher`, `messages` (prompt của trang web), `completion` (JSON theo `schemas/<task>.json`).

## Nhãn của người: `gold/`

`qrels.jsonl`: `query_id`, `job_id`, `rel` (0, 1, 2). `fit.jsonl`: `pair_id`, `fit` (1–5), `evidence_spans`. `interview.jsonl`: `item_id`, `score` (1–5), `evidence_spans`. Cả ba có `annotator`, `language`, `all_labels`.
