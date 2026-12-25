# Dịch vụ ML không có mô hình (hồ sơ dev): đủ để trang web chạy trọn luồng, kết quả AI chỉ là mẫu.
# Bản có mô hình thật chạy trực tiếp trên máy GPU, xem README.md.
FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PYTHONUTF8=1
WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY . .
RUN useradd --system resumate && mkdir -p indexes && chown resumate indexes
USER resumate

EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s \
    CMD ["python", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/health', timeout=4)"]
# Ngoài 127.0.0.1 dịch vụ chỉ chịu khởi động khi có INTERNAL_ML_TOKEN.
CMD ["python", "-m", "serve", "--host", "0.0.0.0", "--port", "8000"]
