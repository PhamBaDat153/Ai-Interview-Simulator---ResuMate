# Nhãn do người gán (gold)

Đây là dữ liệu duy nhất được dùng cho số liệu cuối trong bài báo. Không dùng để huấn luyện. Riêng `qrels`, 30 trong 90 CV được để dành cho việc chỉnh tham số, 60 CV còn lại mới tính vào số liệu cuối. Ba tệp `.jsonl` đang trống vì chưa ai gán nhãn.

| Tệp | Nội dung | Mục tiêu |
|---|---|---|
| `qrels.jsonl` | Tin nào hợp với CV nào (0, 1, 2) | 90 CV, khoảng 2.300 lượt chấm |
| `fit.jsonl` | Mức phù hợp của một cặp CV–tin (1–5) và bằng chứng được bôi trong CV | 300 cặp |
| `interview.jsonl` | Điểm từng câu trả lời phỏng vấn (1–5) và bằng chứng | khoảng 200 câu |

## Cách làm

Quy tắc chấm: [LABELING_GUIDE.md](../LABELING_GUIDE.md). Chạy các lệnh trong thư mục `ml`.

**1. Chia việc.**

```bash
python data/gold/make_tasks.py qrels --people "An" "Bình" "Chi" --count 10     # gán thử
python data/sft/make_requests.py gold
python data/gold/make_tasks.py fit --people "An" "Bình" --count 10
```

Bỏ `--count` khi gán thật. Phần `interview` cần các buổi phỏng vấn mô phỏng, có sau khi máy lab chạy xong `data/sft/run_all.py`.

Lệnh `qrels` cần mô hình BGE (`python scripts/download_models.py retrieval`); chưa có thì thêm `--backend hash` để thử.

**2. Gán nhãn.** Gửi cho mỗi người `label.html` và tệp trong `tasks/`. Mở `label.html` bằng trình duyệt, nạp tệp nhiệm vụ, chọn tên mình. Trang chạy hoàn toàn trên máy người gán, tự lưu, và có nút **Xuất nhãn**. 30% số mẫu do hai người cùng gán để đo độ đồng thuận.

**3. Gộp.**

```bash
python data/gold/merge_labels.py qrels labels_qrels_*.jsonl
```

Lệnh in độ đồng thuận và danh sách mẫu lệch nhiều. Một người chốt những mẫu đó rồi chạy lại với `--decided`. Đồng thuận dưới 0,6 thì họp lại, sửa hướng dẫn và gán lại phần chung.

**4. Khóa.** `merge_labels.py` ghi `FREEZE.md` gồm mã băm từng tệp, ngày và độ đồng thuận. Chạy `python data/check_leakage.py`, phải ra `LEAKAGE: 0`. Sau đó không sửa các tệp này nữa; nếu phải sửa thì tạo phiên bản mới và báo cáo cả hai.

**5. Chỉnh tham số so khớp.** Chạy `python -m eval.tune --people`. Lệnh in chất lượng ứng với từng mức trọng số của cross-encoder (α), trọng số bước tìm đầu và mức trừ khi lệch cấp độ. Chép giá trị tốt nhất vào `retrieval/config_default.yaml`. α = 0 tốt nhất thì đặt `use_r3: false`, hệ thống sẽ nhanh hơn và nhẹ hơn.

**6. Tính lại số liệu.**

```bash
python -m eval.retrieval_eval --split gold --backend bge
python -m eval.xai_eval --split gold --backend bge
python -m eval.structured_eval --split gold --name B2_7b_seed42_gold     # trên máy lab
python -m eval.rationale_eval --split gold --name B2_7b_seed42_gold      # trên máy lab
python reports/make_tables.py
```

## Vì sao gold tách khỏi huấn luyện

CV gold chỉ lấy từ nhóm `holdout`. Một nửa số tin `holdout` để riêng cho người gán nhãn, kể cả dữ liệu dev cũng không chứa.
