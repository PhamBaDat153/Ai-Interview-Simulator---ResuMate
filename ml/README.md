# Dịch vụ ML của ResuMate

Tìm và so khớp việc làm, giải thích kết quả, ẩn thông tin cá nhân, chống chèn lệnh và chạy Qwen. Trang web Spring gọi sang qua HTTP nội bộ.

```powershell
py -3.12 -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
python -m pytest -q
python -m serve                    # http://127.0.0.1:8000/health
```

## Hồ sơ chạy

Đặt `ML_PROFILE` trong `ml/.env` (chép từ `.env.example`).

| `ML_PROFILE` | Tìm việc | Sinh nội dung | Máy |
|---|---|---|---|
| `dev` | So theo từ | Câu trả lời mẫu | Bất kỳ |
| `retrieval` | BGE-M3 + reranker | Câu trả lời mẫu, để trang web dùng Gemini | Cá nhân, GPU 4 GB trở lên; CPU cũng chạy được nhưng chậm |
| `p7b` | BGE-M3 + reranker | Qwen2.5-7B | GPU 16 GB |
| `p3b` | BGE-M3 + reranker | Qwen2.5-3B | GPU 8 GB |

Ba hồ sơ sau cần `requirements-gpu.txt` và mô hình tải bằng `scripts/download_models.py`. `python scripts/env_check.py` cho biết máy còn thiếu gì. Qwen chỉ tải và huấn luyện trên máy lab, xem [Huấn luyện Qwen](#huấn-luyện-qwen).

## Một CV được so với tin tuyển dụng thế nào

1. **R1:** BGE-M3 lấy ra tối đa 1.000 tin gần nghĩa nhất trong số tin còn hạn.
2. **R2:** từng yêu cầu của tin được so với từng cụm trong CV. Mỗi yêu cầu có xác suất được đáp ứng, cụm làm bằng chứng và câu có dùng cụm đó. Yêu cầu nói số năm kinh nghiệm thì số năm chiếm một nửa. Đây là phần quyết định thứ hạng.
3. **R3:** cross-encoder đọc lại 20 tin đầu, chiếm 20% điểm. Tắt được bằng `use_r3: false`.
4. Lệch cấp độ kinh nghiệm thì trừ điểm, 15% cho mỗi bậc.

CV và tin khác ngôn ngữ thì cả ba tầng được cộng một khoảng bù (`*other_language`), vì mô hình thấy cùng một kỹ năng kém giống nhau hơn khi viết bằng hai ngôn ngữ.

Tham số nằm trong `retrieval/config_default.yaml`, hiệu chỉnh bằng `python -m eval.tune`. BM25 chỉ có trong `baselines/` để so sánh.

## Thư mục

| | |
|---|---|
| `serve/` | API ([api_v2.yaml](../docs/engineering/api_v2.yaml)), giới hạn kích thước, token nội bộ |
| `retrieval/` | Mã hoá, chỉ mục, độ phủ yêu cầu, cấp độ, xếp hạng |
| `xai/` | L1 độ phủ, L2 Integrated Gradients, L3 kiểm tra trích dẫn, L4 gợi ý bổ sung |
| `security/` | Ẩn thông tin cá nhân, phát hiện câu lệnh nhắm vào AI |
| `llm/` | Prompt, ép JSON đúng định dạng, Qwen trong tiến trình hoặc qua Ollama, vLLM |
| `data/` | Dữ liệu mô phỏng, dữ liệu huấn luyện, gán nhãn ([DATASET_CARD.md](data/DATASET_CARD.md)) |
| `train/` | QLoRA |
| `eval/`, `reports/` | Đánh giá; kết quả ghi vào `reports/` trên máy chạy, không commit |

## Huấn luyện Qwen

Cần GPU NVIDIA 16 GB cho Qwen 7B hoặc 8 GB cho Qwen 3B, JDK 25, và [Ollama](https://ollama.com) để chạy mô hình thầy.

```powershell
pip install torch==2.11.0 --index-url https://download.pytorch.org/whl/cu128
pip install -r requirements-gpu.txt
python scripts/env_check.py                        # máy còn thiếu gì
python scripts/download_models.py retrieval
python scripts/download_models.py llm-7b           # GPU 8 GB: llm-3b
python scripts/vram_probe.py                       # mô hình nào vừa card
ollama pull qwen2.5:14b
python data/sft/run_all.py --model qwen2.5:14b     # tạo dữ liệu huấn luyện, chạy qua đêm
python -m train.sft_qlora --config train/configs/sft_default.yaml --smoke     # thử nhanh; GPU 8 GB: sft_3b_fallback.yaml
python -m train.sft_qlora --config train/configs/sft_default.yaml --seed 42
```

- Ollama mặc định cắt mất đầu prompt dài. Đặt biến môi trường `OLLAMA_CONTEXT_LENGTH=16384` rồi khởi động lại Ollama trước khi tạo dữ liệu.
- Lệnh nào bị ngắt thì chạy lại đúng lệnh đó, phần đã làm được giữ nguyên.
- Dùng adapter vừa huấn luyện: đặt `ML_PROFILE=p7b` và `ML_LLM_ADAPTER=checkpoints/b2_7b/seed42` trong `ml/.env`, `LLM_PROVIDER=local` trong `Source/.env`.

## Đánh giá

```powershell
python -m eval.retrieval_eval --backend bge            # RQ1: hệ thống A0 đến A4
python -m eval.fairness_eval --backend bge             # RQ1: điểm có đổi theo ngôn ngữ CV, giới tính, quê quán không
python -m eval.structured_eval --name B1_7b --shots 2  # RQ2: chất lượng câu trả lời của Qwen (máy lab)
python -m eval.xai_eval --backend bge --pairs 30       # RQ3: giải thích có trung thực không
python -m eval.rationale_eval --name B2_7b_seed42      # RQ3: câu Qwen trích có là lý do chấm điểm không (máy lab)
python -m eval.injection_eval --backend bge            # RQ4: chèn lệnh vào CV và tin
python -m eval.pii_eval                                # ẩn thông tin cá nhân
python -m retrieval.bench --n 5000                     # tốc độ
python reports/make_tables.py                          # gom vào reports/TABLES.md
```

Mặc định so với nhãn sinh từ dữ liệu mô phỏng, chỉ để theo dõi. Số liệu cho bài báo dùng `--split gold` sau khi có nhãn của người ([data/gold/README.md](data/gold/README.md)).
