# ResuMate

Trang web giúp người tìm việc luyện phỏng vấn, song ngữ Việt – Anh:

- **Phỏng vấn thử** bằng giọng nói hoặc nhắn tin, câu hỏi bám theo CV và mô tả công việc, có báo cáo từng câu.
- **Đánh giá CV** so với một mô tả công việc, có trích dẫn đã kiểm tra.
- **Luyện tập có hướng dẫn:** AI chỉ cách trả lời từng câu, gợi ý khi bí và để bạn trả lời lại; cuối buổi có sổ tay thay cho điểm. Hiện chỉ dùng được với Gemini.
- **Hồ sơ luyện tập:** thiết lập mặc định, điểm cần luyện để AI bám theo ở buổi sau, và câu trả lời đã lưu để ôn.
- **Tài khoản và lịch sử:** lưu CV mặc định, xem lại các lần phỏng vấn và đánh giá. Người dùng góp ý được ở mỗi trang kết quả.
- **Quản trị:** việc cần xử lý, biểu đồ sử dụng, lỗi và chi phí AI, phản hồi, người dùng, nhật ký; đổi giới hạn lượt AI, bật tắt giọng nói và luyện tập, đặt thông báo ngay trên web. Quản trị viên không đọc được CV và nội dung buổi tập.

| Thư mục | Nội dung |
|---|---|
| [Source/](Source) | Trang web: Java 25, Spring Boot, Thymeleaf |
| [ml/](ml) | Dịch vụ ML: trang web dùng để đối chiếu CV với mô tả công việc và chạy Qwen. Kèm phần tìm và so khớp việc, dữ liệu, huấn luyện và đánh giá |
| [docs/engineering/api_v2.yaml](docs/engineering/api_v2.yaml) | API giữa trang web và dịch vụ ML |

## Chạy trên máy cá nhân

Cần JDK 25 và Python 3.12. Lệnh cho Windows; trên Linux hoặc macOS dùng `./mvnw` và `source .venv/bin/activate`.

**1. Dịch vụ ML** (thư mục `ml`). Bỏ qua được nếu dùng Gemini; khi đó câu hỏi phỏng vấn chỉ thiếu gợi ý về phần CV chưa đáp ứng:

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

Mở `.env`, điền `ADMIN_EMAIL` bằng email của bạn. Chưa có khóa Gemini thì đặt `LLM_PROVIDER=local` để dùng câu trả lời mẫu của dịch vụ ML. Rồi chạy:

```powershell
.\mvnw.cmd spring-boot:run
```

Mở http://localhost:8080. Dữ liệu nằm trong thư mục `Source/data/`, không cần cài cơ sở dữ liệu.

**3. Quản trị viên.** Đăng ký bằng email vừa điền. Khi chưa cấu hình gửi email, liên kết xác nhận được in trong cửa sổ đang chạy trang web. Đăng nhập, mở menu tài khoản để vào **Trang quản trị**.

Ba bước trên đủ để đi hết các trang với câu trả lời mẫu. Muốn AI trả lời thật:

| Phần | Cần thêm |
|---|---|
| Đánh giá CV, phỏng vấn | `LLM_PROVIDER=gemini` và `GEMINI_API_KEY` trong `Source/.env`, hoặc Qwen trên máy có GPU ([ml/README.md](ml/README.md#huấn-luyện-qwen)). Phỏng vấn giọng nói luôn cần khóa Gemini |
| Đối chiếu CV với mô tả công việc theo nghĩa | `pip install -r requirements-gpu.txt`, `python scripts/download_models.py retrieval`, và `ML_PROFILE=retrieval` trong `ml/.env` |
| Đăng nhập Google, gửi email, lưu ảnh và CV | Các mục tương ứng trong `Source/.env` |

Cách so khớp việc làm, tải mô hình, huấn luyện và đánh giá: [ml/README.md](ml/README.md).

## Kiểm tra

```powershell
cd Source; .\mvnw.cmd test
cd ml; python -m pytest -q
```
