# ResuMate

Trang web giúp người tìm việc và nhà tuyển dụng, song ngữ Việt – Anh:

- **Tìm việc:** tìm theo nghĩa, gợi ý việc hợp với CV, chỉ rõ yêu cầu nào khớp với đoạn nào trong CV và còn thiếu gì.
- **Đánh giá CV** với một tin tuyển dụng, có trích dẫn đã kiểm tra.
- **Phỏng vấn thử** bằng giọng nói hoặc nhắn tin, có báo cáo từng câu.
- **Nhà tuyển dụng:** đăng tin, xem hồ sơ đã ẩn danh kèm lý do xếp hạng. Người quyết định, hệ thống không tự loại ai.

| Thư mục | Nội dung |
|---|---|
| [Source/](Source) | Trang web: Java 25, Spring Boot, Thymeleaf |
| [ml/](ml) | Dịch vụ ML: tìm và so khớp việc, giải thích, ẩn thông tin cá nhân, Qwen. Kèm dữ liệu, huấn luyện và đánh giá |
| [docs/engineering/api_v2.yaml](docs/engineering/api_v2.yaml) | API giữa trang web và dịch vụ ML |

## Chạy trên máy cá nhân

Cần JDK 25 và Python 3.12. Lệnh cho Windows; trên Linux hoặc macOS dùng `./mvnw` và `source .venv/bin/activate`.

**1. Dịch vụ ML** (thư mục `ml`):

```powershell
py -3.12 -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
python -m serve
```

**2. Trang web** (thư mục `Source`, cửa sổ khác):

```powershell
copy .env.example .env
```

Mở `.env`, điền `ADMIN_EMAIL` bằng email của bạn. Chưa có khóa Gemini thì đặt `LLM_PROVIDER=local` để dùng câu trả lời mẫu. Rồi chạy:

```powershell
.\mvnw.cmd spring-boot:run
```

Mở http://localhost:8080. Dữ liệu nằm trong thư mục `Source/data/`, không cần cài cơ sở dữ liệu.

**3. Quản trị viên và dữ liệu mẫu.** Đăng ký bằng email vừa điền. Khi chưa cấu hình gửi email, liên kết xác nhận được in trong cửa sổ đang chạy trang web. Đăng nhập, mở menu tài khoản, vào **Trang quản trị → Chỉ mục** rồi bấm **Nạp dữ liệu** để có 3.060 tin mô phỏng.

Ba bước trên đủ để đi hết các trang với câu trả lời mẫu. Muốn AI trả lời thật:

| Phần | Cần thêm |
|---|---|
| Đánh giá CV, phỏng vấn | `LLM_PROVIDER=gemini` và `GEMINI_API_KEY` trong `Source/.env`, hoặc Qwen trên máy có GPU ([ml/README.md](ml/README.md#huấn-luyện-qwen)). Phỏng vấn giọng nói luôn cần khóa Gemini |
| Tìm và gợi ý việc theo nghĩa | `pip install -r requirements-gpu.txt`, `python scripts/download_models.py retrieval`, và `ML_PROFILE=retrieval` trong `ml/.env` |
| Đăng nhập Google, gửi email, lưu ảnh và CV | Các mục tương ứng trong `Source/.env` |

Cách so khớp việc làm, tải mô hình, huấn luyện và đánh giá: [ml/README.md](ml/README.md).

## Kiểm tra

```powershell
cd Source; .\mvnw.cmd test
cd ml; python -m pytest -q
```
