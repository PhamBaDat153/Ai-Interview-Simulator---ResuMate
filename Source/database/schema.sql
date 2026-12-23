-- ResuMate: cấu trúc cơ sở dữ liệu cho MySQL 8.
--
-- Ứng dụng tự tạo bảng khi khởi động (spring.jpa.hibernate.ddl-auto=update), nên file này chỉ cần
-- khi bạn muốn tạo bảng bằng tay. Cách chạy:
--   mysql -u root -p --default-character-set=utf8mb4 -e "source database/schema.sql"
--
-- SchemaSqlTest kiểm tra file này khớp với các entity trong resumate.source.Model.

CREATE DATABASE IF NOT EXISTS resumate CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE resumate;

-- Tài khoản và thông tin cá nhân.
CREATE TABLE IF NOT EXISTS users (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    email            VARCHAR(254)  NOT NULL,                -- luôn là chữ thường
    display_name     VARCHAR(80)   NOT NULL,
    password_hash    VARCHAR(255),                          -- NULL nếu chỉ đăng nhập bằng Google
    google_subject   VARCHAR(255),                          -- NULL nếu chưa liên kết Google
    email_verified   BIT           NOT NULL DEFAULT 0,
    phone            VARCHAR(20),
    desired_position VARCHAR(120),
    avatar_url       VARCHAR(1000),                         -- ảnh trên Cloudinary hoặc của Google
    avatar_public_id VARCHAR(255),                          -- mã file trên Cloudinary
    cv_public_id     VARCHAR(255),                          -- CV mặc định trên Cloudinary
    cv_file_name     VARCHAR(255),
    cv_uploaded_at   DATETIME(6),
    created_at       DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email),
    CONSTRAINT uk_users_google_subject UNIQUE (google_subject)
);

-- Liên kết xác nhận gửi qua email: VERIFY_EMAIL, RESET_PASSWORD, CHANGE_PASSWORD.
CREATE TABLE IF NOT EXISTS account_tokens (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    user_id           BIGINT       NOT NULL,
    type              VARCHAR(20)  NOT NULL,
    token_hash        VARCHAR(64)  NOT NULL,                -- SHA-256 của mã trong liên kết
    new_password_hash VARCHAR(255),                         -- mật khẩu mới đang chờ xác nhận
    created_at        DATETIME(6)  NOT NULL,
    expires_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_account_token_hash UNIQUE (token_hash),
    CONSTRAINT uk_account_token_user_type UNIQUE (user_id, type),
    CONSTRAINT fk_account_token_user FOREIGN KEY (user_id) REFERENCES users (id)
);

-- Lịch sử phỏng vấn thử.
CREATE TABLE IF NOT EXISTS interview_records (
    id         VARCHAR(36)  NOT NULL,
    user_id    BIGINT       NOT NULL,
    position   VARCHAR(255) NOT NULL,
    detail     VARCHAR(255) NOT NULL,
    score      INT,                                         -- NULL nếu chưa có báo cáo
    created_at DATETIME(6)  NOT NULL,
    snapshot   LONGTEXT     NOT NULL,                       -- toàn bộ buổi phỏng vấn (JSON)
    PRIMARY KEY (id),
    KEY idx_interview_user_created (user_id, created_at),
    CONSTRAINT fk_interview_record_user FOREIGN KEY (user_id) REFERENCES users (id)
);

-- Lịch sử đánh giá CV.
CREATE TABLE IF NOT EXISTS cv_evaluation_records (
    id         VARCHAR(36)  NOT NULL,
    user_id    BIGINT       NOT NULL,
    title      VARCHAR(255) NOT NULL,
    detail     VARCHAR(255) NOT NULL,
    score      INT          NOT NULL,
    created_at DATETIME(6)  NOT NULL,
    result     LONGTEXT     NOT NULL,                       -- kết quả đánh giá (JSON)
    PRIMARY KEY (id),
    KEY idx_cv_evaluation_user_created (user_id, created_at),
    CONSTRAINT fk_cv_evaluation_record_user FOREIGN KEY (user_id) REFERENCES users (id)
);
