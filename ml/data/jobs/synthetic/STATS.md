# Thống kê dữ liệu mô phỏng v2

Sinh bởi `data/build_dataset.py` (seed 20261224, ngày mốc 2026-12-24). Không thu thập từ trang tuyển dụng nào.

| | Số lượng |
|---|---|
| Tin tuyển dụng | 3060 |
| Còn hạn tại ngày mốc | 2154 (70%) |
| Tiếng Việt / tiếng Anh | 1530 / 1530 |
| Có ghi mức lương | 2444 |
| Nhóm nghề / cấp độ | 15 / 6 |
| Kỹ năng trong danh mục | 134 |
| CV | 600 (train 405, dev 105, holdout 90) |
| Nhãn liên quan mức 2 / mức 1, dev | 3808 / 9476 |
| Nhãn liên quan mức 2 / mức 1, holdout | 2628 / 7549 |

Nhãn liên quan suy ra từ kỹ năng đã cài sẵn khi sinh dữ liệu, chỉ dùng để hiệu chỉnh và kiểm tra hồi quy.
Số liệu trong bài báo phải lấy từ bộ gold do người gán nhãn (`data/gold/`).
