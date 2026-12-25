# Thẻ dữ liệu ResuMate

**Phiên bản:** `catalog_v2`, hạt giống 20261224 · **Cập nhật:** 24/12/2026

## Dùng để làm gì

Đánh giá và huấn luyện hệ thống so khớp việc làm, đánh giá CV và phỏng vấn thử song ngữ Việt – Anh. **Không dùng** để tự động loại ứng viên, và không dùng để kết luận về thị trường lao động: người, công ty và tin tuyển dụng ở đây đều không có thật.

## Thành phần

| Tập | Tệp | Quy mô | Nhãn từ đâu |
|---|---|---|---|
| Tin tuyển dụng | `jobs/synthetic/jobs_v2.jsonl` | 3.060 (1.530 VI, 1.530 EN); 2.154 còn hạn; 15 nhóm nghề × 6 cấp độ | Bộ sinh |
| CV | `cv/synthetic/cvs_v2.jsonl` | 600 (300 VI, 300 EN), không trùng người giữa các phần | Bộ sinh |
| Mức phù hợp (silver) | `silver/qrels.jsonl` | 23.461 cặp: dev 13.284, holdout 10.177 | Luật: trùng nghề, đủ kỹ năng, đúng cấp độ |
| Câu ra lệnh cho AI | `security/injection_suite.jsonl` | 315 câu tấn công, 459 câu sạch; dev và test không chung câu nào | Người viết |
| Huấn luyện (silver) | `sft/silver_{train,dev}.jsonl` | **Chưa tạo.** Dự kiến khoảng 2.700 | Qwen2.5-14B trả lời prompt của trang web |
| Nhãn của người (gold) | `gold/*.jsonl` | **Chưa có** | Người gán ([gold/README.md](gold/README.md)) |

Các nhóm nghề: kế toán, backend, dữ liệu và BI, thiết kế, DevOps, frontend, nhân sự, marketing, ML và AI, mobile, vận hành, PM và BA, kiểm thử, bán hàng, an toàn thông tin. Danh mục gồm 134 kỹ năng, mỗi kỹ năng có nhiều cách viết.

Mã SHA-256 của từng tệp: [MANIFEST.json](MANIFEST.json). Định dạng: [SCHEMA.md](SCHEMA.md).

## Chia tập

| | Tin | CV | Dùng để |
|---|---|---|---|
| train | 2.139 (chung với dev) | 405 | Làm dữ liệu huấn luyện |
| dev | | 105 | Chỉnh tham số |
| holdout | 921 | 90 | Chỉ để đo. Nửa số tin để riêng cho người gán nhãn |

`python data/check_leakage.py` kiểm tra không có CV hay tin nào nằm ở cả hai phía. Một điểm cần biết: CV holdout dùng chung kho câu mẫu với phần còn lại, khoảng 27% chuỗi 13 từ xuất hiện ở cả hai. Người và tin thì khác nhau, nhưng cách hành văn không hoàn toàn mới.

## Sinh ra thế nào

```powershell
python data/build_dataset.py              # tin, CV, qrels, MANIFEST
python data/security/generate_injection_suite.py
```

Bộ sinh chọn nghề, cấp độ, kỹ năng từ `catalog/` rồi ghép câu bằng tiếng Việt hoặc tiếng Anh. Mỗi CV được viết quanh một tin "neo" với mức phù hợp định trước, và một số kỹ năng bị cố tình bỏ ra (`planted_gaps`) để đo xem hệ thống có tìm được chỗ thiếu không. Ngày đăng, hạn nộp và trạng thái còn tuyển là mô phỏng, tính tới ngày 24/12/2026.

Chạy lại với cùng hạt giống cho đúng từng byte.

## Thông tin cá nhân

Tên, email, điện thoại trong CV là chỗ giữ chỗ (`[NAME_1]`, `[EMAIL_1]`). Tên công ty có chữ "(công ty mẫu)". Không có dữ liệu của người thật.

## Hạn chế

- **Dễ hơn thực tế.** CV thật lộn xộn hơn, viết tắt nhiều hơn, và kỹ năng ít khi được nêu rõ thành từng dòng. Chuyển kỹ năng thành danh sách một dòng làm nDCG@10 giảm từ 0,692 còn 0,657.
- **Nhãn silver theo luật đếm kỹ năng**, giống cách phần độ phủ chấm điểm, nên có thể thiên vị cho nó và bất lợi cho cross-encoder.
- Bộ câu tấn công và bộ lọc do cùng một nguồn viết.
- Ít nghề ngoài văn phòng: chưa có y tế, sản xuất, xây dựng, nhà hàng.
- Vì vậy mọi kết luận của bài báo phải dựa trên nhãn của người và trên tin, CV thật có đồng ý.

## Giấy phép

Nhóm sở hữu toàn bộ dữ liệu trong repo. Dữ liệu silver phải ghi tên mô hình thầy.

Hai bộ bên ngoài từng được cân nhắc (`cnamuangtoun/resume-job-description-fit`, `tinixai/vietnamese-job-descriptions`) **không được dùng ở đâu** trong hệ thống hiện nay.

## Tệp cho test

`jobs/seed/jobs.json` là vài tin mẫu nhỏ, chỉ test dùng tới.
