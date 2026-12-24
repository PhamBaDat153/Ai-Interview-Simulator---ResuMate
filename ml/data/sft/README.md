# Dữ liệu huấn luyện (silver)

Mô hình thầy trả lời các câu hỏi do chính trang web viết ra, từ CV và tin tuyển dụng mô phỏng. Dữ liệu này chỉ dùng cho train và dev, không bao giờ dùng làm test.

```bash
python data/sft/run_all.py --stub                  # diễn tập, không cần mô hình
python data/sft/run_all.py --model qwen2.5:14b     # chạy thật trên máy lab
```

Lệnh này cần JDK 25 vì trang web (Java) là nơi viết prompt; nhờ vậy lúc huấn luyện và lúc chạy thật không bao giờ lệch nhau. Cài đặt: [ml/README.md](../../README.md#huấn-luyện-qwen).

## Các bước mà `run_all.py` chạy

| Bước | Tệp trong `work/` | Nội dung |
|---|---|---|
| `make_requests.py start` | `requests_start`, `answers_jd` | 900 cặp CV–tin để chấm, 395 kế hoạch phỏng vấn, 500 tin cần tách yêu cầu. Đáp án tách yêu cầu có sẵn, không cần thầy |
| Xuất từ Java | `prompts_*` | Đúng nội dung trang web gửi cho AI |
| `teach.py` | `answers_*` | Câu trả lời của thầy, đã qua kiểm tra định dạng |
| `make_requests.py interviews` | `prompts_interviews` | Nhờ thầy đóng cả hai vai trong một buổi phỏng vấn theo kế hoạch vừa có |
| `make_requests.py turns` | `requests_turns` | Từng lượt hỏi và báo cáo cuối của các buổi đó |
| `make_requests.py gold` | `requests_gold` | Những gì người sẽ gán nhãn, không vào dữ liệu huấn luyện |
| `build_sft.py` | | `silver_train.jsonl`, `silver_dev.jsonl`, `SILVER_STATS.md` |
| `data/check_leakage.py` | | Dữ liệu huấn luyện không được chứa CV hoặc tin dành cho test |

Mỗi câu trả lời gắn với đúng nội dung prompt đã hỏi. Khi trang web đổi prompt, chạy lại `run_all.py`: những câu có prompt mới sẽ được hỏi lại, phần còn lại giữ nguyên.

## Câu trả lời bị loại khi nào

- **Đánh giá CV:** ít hơn 2 trích dẫn đúng nguyên văn, hoặc dưới 60% trích dẫn đúng; điểm trái với mức phù hợp đã biết của cặp CV–tin.
- **Kế hoạch phỏng vấn:** thiếu câu, trùng câu, sai ngôn ngữ.
- **Lượt hỏi:** mã câu hỏi không có trong kế hoạch, có Markdown, quá dài, kết thúc quá sớm.
- **Báo cáo:** thiếu câu, điểm tổng lệch quá 25 so với trung bình từng câu.

Số mẫu bị loại theo từng lý do nằm trong `SILVER_STATS.md`.

## Chọn mô hình thầy

Mặc định là Qwen2.5-14B-Instruct (Apache-2.0) chạy trong Ollama, không gửi gì ra ngoài. `teach.py` dùng được mọi máy chủ kiểu OpenAI qua `--base-url` và `--key-env`.

[Điều khoản Gemini API](https://ai.google.dev/gemini-api/terms) cấm dùng dịch vụ để phát triển mô hình cạnh tranh với nó. Muốn dùng Gemini làm thầy thì nhóm phải chốt với giảng viên hướng dẫn trước.
