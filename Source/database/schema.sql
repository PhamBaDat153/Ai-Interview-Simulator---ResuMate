-- ResuMate: cấu trúc cơ sở dữ liệu cho MySQL 8.
--
-- Ứng dụng tự tạo bảng khi khởi động (spring.jpa.hibernate.ddl-auto=update), nên file này chỉ cần
-- khi bạn muốn tạo bảng bằng tay. Cách chạy:
--   mysql -u root -p --default-character-set=utf8mb4 -e "source database/schema.sql"
--
-- Tạo tài khoản quản trị: xem database/admin.sql.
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
    locked           BIT           NOT NULL DEFAULT 0,      -- bị quản trị viên khóa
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

-- Quyền hạn: ADMIN, RECRUITER, USER. Một tài khoản có thể có nhiều quyền và ngược lại.
CREATE TABLE IF NOT EXISTS roles (
    id   BIGINT      NOT NULL AUTO_INCREMENT,
    name VARCHAR(20) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_roles_name UNIQUE (name)
);

INSERT IGNORE INTO roles (name) VALUES ('USER'), ('RECRUITER'), ('ADMIN');

CREATE TABLE IF NOT EXISTS user_roles (
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, role_id),
    CONSTRAINT fk_user_role_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_user_role_role FOREIGN KEY (role_id) REFERENCES roles (id)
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

-- Nhật ký thao tác. Không có khóa ngoại tới users để còn nguyên sau khi tài khoản bị xóa.
CREATE TABLE IF NOT EXISTS audit_logs (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    created_at DATETIME(6)  NOT NULL,                       -- giờ UTC
    user_id    BIGINT,                                      -- NULL nếu là khách
    user_email VARCHAR(254),
    action     VARCHAR(40)  NOT NULL,                       -- xem resumate.source.Model.AuditAction
    detail     VARCHAR(255),
    success    BIT          NOT NULL,
    ip_address VARCHAR(45),
    PRIMARY KEY (id),
    KEY idx_audit_created (created_at)
);

-- ===================== Nền tảng tuyển dụng =====================

-- Công ty của nhà tuyển dụng: PENDING, APPROVED, REJECTED.
CREATE TABLE IF NOT EXISTS companies (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    owner_id    BIGINT        NOT NULL,
    name        VARCHAR(160)  NOT NULL,
    website     VARCHAR(255),
    description VARCHAR(4000),
    status      VARCHAR(20)   NOT NULL,
    review_note VARCHAR(500),                               -- lý do từ chối
    created_at  DATETIME(6)   NOT NULL,
    updated_at  DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_company_owner UNIQUE (owner_id),
    CONSTRAINT fk_company_owner FOREIGN KEY (owner_id) REFERENCES users (id)
);

-- Tin tuyển dụng: DRAFT, PENDING_REVIEW, PUBLISHED, REJECTED, CLOSED, EXPIRED.
CREATE TABLE IF NOT EXISTS job_postings (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    company_id        BIGINT,                               -- NULL với dữ liệu mô phỏng
    company_name      VARCHAR(160) NOT NULL,
    title             VARCHAR(200) NOT NULL,
    job_level         VARCHAR(20)  NOT NULL,
    employment_type   VARCHAR(20)  NOT NULL,
    work_mode         VARCHAR(20)  NOT NULL,
    location          VARCHAR(120) NOT NULL,
    salary_min        BIGINT,                               -- đồng mỗi tháng, NULL = thỏa thuận
    salary_max        BIGINT,
    description       LONGTEXT     NOT NULL,                -- đã ẩn thông tin cá nhân
    content_language  VARCHAR(10)  NOT NULL,
    status            VARCHAR(20)  NOT NULL,
    source            VARCHAR(20)  NOT NULL,                -- PLATFORM, SYNTHETIC_SEED
    external_seed_id  VARCHAR(80),
    injection_flagged BIT          NOT NULL DEFAULT 0,
    review_note       VARCHAR(500),
    ai_suggestion     LONGTEXT,                             -- gợi ý gốc của AI (JSON)
    published_at      DATETIME(6),
    expires_at        DATETIME(6),
    created_at        DATETIME(6)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_job_external_seed UNIQUE (external_seed_id),
    KEY idx_job_status_expires (status, expires_at),
    KEY idx_job_company (company_id),
    CONSTRAINT fk_job_company FOREIGN KEY (company_id) REFERENCES companies (id)
);

-- Yêu cầu của tin: MUST (bắt buộc), NICE (ưu tiên).
CREATE TABLE IF NOT EXISTS job_requirements (
    job_id   BIGINT       NOT NULL,
    position INT          NOT NULL,
    kind     VARCHAR(10)  NOT NULL,
    content  VARCHAR(500) NOT NULL,
    PRIMARY KEY (job_id, position),
    CONSTRAINT fk_requirement_job FOREIGN KEY (job_id) REFERENCES job_postings (id)
);

-- CV dùng để tìm việc: chỉ lưu bản chữ đã ẩn thông tin cá nhân.
CREATE TABLE IF NOT EXISTS candidate_cvs (
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    scrubbed_text       LONGTEXT     NOT NULL,
    content_language    VARCHAR(10)  NOT NULL,
    hidden_summary      VARCHAR(255),
    injection_flagged   BIT          NOT NULL DEFAULT 0,
    consent_at          DATETIME(6)  NOT NULL,
    research_consent_at DATETIME(6),                        -- NULL = không đồng ý dùng cho nghiên cứu
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_candidate_cv_user UNIQUE (user_id),
    CONSTRAINT fk_candidate_cv_user FOREIGN KEY (user_id) REFERENCES users (id)
);

-- Hồ sơ ứng tuyển: SUBMITTED, SHORTLISTED, DECLINED, WITHDRAWN.
CREATE TABLE IF NOT EXISTS job_applications (
    id             BIGINT      NOT NULL AUTO_INCREMENT,
    job_id         BIGINT      NOT NULL,
    candidate_id   BIGINT      NOT NULL,
    status         VARCHAR(20) NOT NULL,
    cv_text        LONGTEXT    NOT NULL,                    -- bản sao CV lúc nộp, đã ẩn thông tin cá nhân
    match_score    INT,
    match_snapshot LONGTEXT,                                -- kết quả đối chiếu (JSON)
    match_model    VARCHAR(120),                            -- phiên bản mô hình đã chấm
    created_at     DATETIME(6) NOT NULL,
    updated_at     DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_application_job_candidate UNIQUE (job_id, candidate_id),
    CONSTRAINT fk_application_job FOREIGN KEY (job_id) REFERENCES job_postings (id),
    CONSTRAINT fk_application_candidate FOREIGN KEY (candidate_id) REFERENCES users (id)
);

-- Thay đổi của tin đang chờ gửi sang chỉ mục tìm kiếm: PENDING, DONE, DEAD.
CREATE TABLE IF NOT EXISTS outbox_events (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    job_id          BIGINT       NOT NULL,
    status          VARCHAR(10)  NOT NULL,
    attempts        INT          NOT NULL,
    next_attempt_at DATETIME(6)  NOT NULL,
    last_error      VARCHAR(255),
    created_at      DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_outbox_status_next (status, next_attempt_at)
);
