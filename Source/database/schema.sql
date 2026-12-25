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

-- Quyền hạn: ADMIN, USER. RECRUITER của phần tuyển dụng đã bỏ chỉ giữ lại cho tài khoản cũ. Một tài khoản có thể có nhiều quyền và ngược lại.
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
    style      VARCHAR(20),                                 -- SIMULATION, COACHING; NULL ở các buổi cũ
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

-- Thiết lập luyện tập mặc định, mỗi tài khoản tối đa một dòng.
CREATE TABLE IF NOT EXISTS practice_settings (
    user_id            BIGINT      NOT NULL,
    style              VARCHAR(20) NOT NULL,                -- SIMULATION, COACHING
    mode               VARCHAR(20) NOT NULL,                -- VOICE, TEXT
    candidate_level    VARCHAR(20) NOT NULL,
    interview_type     VARCHAR(20) NOT NULL,
    difficulty         VARCHAR(20) NOT NULL,
    interview_language VARCHAR(20) NOT NULL,
    persona            VARCHAR(20) NOT NULL,
    voice_name         VARCHAR(30),                         -- NULL là giọng mặc định
    PRIMARY KEY (user_id),
    CONSTRAINT fk_practice_settings_user FOREIGN KEY (user_id) REFERENCES users (id)
);

-- Điểm cần luyện, do người dùng tự ghi hoặc lưu từ sổ tay và báo cáo.
CREATE TABLE IF NOT EXISTS practice_points (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    user_id    BIGINT       NOT NULL,
    content    VARCHAR(300) NOT NULL,
    mastered   BIT          NOT NULL,                       -- 1: đã ổn, không đưa vào buổi tập nữa
    created_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_practice_point_user (user_id),
    CONSTRAINT fk_practice_point_user FOREIGN KEY (user_id) REFERENCES users (id)
);

-- Câu trả lời giữ lại từ sổ tay. interview_id không có khóa ngoại vì buổi tập có thể đã bị xóa.
CREATE TABLE IF NOT EXISTS saved_answers (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    user_id      BIGINT       NOT NULL,
    interview_id VARCHAR(36)  NOT NULL,
    question_id  VARCHAR(20)  NOT NULL,
    job_position VARCHAR(255) NOT NULL,
    question     LONGTEXT     NOT NULL,
    answer       LONGTEXT     NOT NULL,
    outline      LONGTEXT,                                  -- mỗi dòng là một bước
    takeaway     LONGTEXT,
    created_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_saved_answer_source UNIQUE (user_id, interview_id, question_id),
    CONSTRAINT fk_saved_answer_user FOREIGN KEY (user_id) REFERENCES users (id)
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

-- Số liệu của mỗi lần gọi AI. Không có người dùng và không có nội dung.
CREATE TABLE IF NOT EXISTS ai_calls (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    created_at    DATETIME(6) NOT NULL,                     -- giờ UTC
    task          VARCHAR(30) NOT NULL,                     -- xem resumate.source.Model.AiTask
    model         VARCHAR(80) NOT NULL,                     -- local là mô hình chạy trên máy chủ của nhóm
    outcome       VARCHAR(20) NOT NULL,                     -- xem resumate.source.Model.AiOutcome
    duration_ms   INT         NOT NULL,
    input_tokens  INT,                                      -- NULL nếu nhà cung cấp không cho biết
    output_tokens INT,
    PRIMARY KEY (id),
    KEY idx_ai_call_created (created_at)
);

-- Số liệu của mỗi buổi phỏng vấn hoặc luyện tập, tính cả khách. Không có mã tài khoản và mã buổi.
CREATE TABLE IF NOT EXISTS interview_stats (
    id               BIGINT      NOT NULL AUTO_INCREMENT,
    created_at       DATETIME(6) NOT NULL,                  -- làm tròn tới phút, giờ UTC
    style            VARCHAR(20) NOT NULL,                  -- SIMULATION, COACHING
    mode             VARCHAR(20) NOT NULL,                  -- VOICE, TEXT
    candidate_level  VARCHAR(20) NOT NULL,
    question_count   INT         NOT NULL,
    reached_question INT         NOT NULL,                  -- câu xa nhất đã tới, tính từ 1
    answer_count     INT         NOT NULL,
    duration_seconds INT         NOT NULL,
    entered_at       DATETIME(6),
    ended_at         DATETIME(6),
    result_at        DATETIME(6),                           -- báo cáo hoặc sổ tay soạn xong
    PRIMARY KEY (id),
    KEY idx_interview_stat_created (created_at)
);

-- Đánh giá của người dùng về kết quả AI, không gắn với tài khoản.
CREATE TABLE IF NOT EXISTS feedback (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    created_at DATETIME(6)  NOT NULL,
    feature    VARCHAR(30)  NOT NULL,                       -- CV_EVALUATION, INTERVIEW_REPORT, COACHING_NOTEBOOK
    helpful    BIT          NOT NULL,
    message    VARCHAR(500),
    handled_at DATETIME(6),                                 -- NULL là chưa xử lý
    admin_note VARCHAR(500),                                -- ghi chú nội bộ của quản trị viên
    PRIMARY KEY (id),
    KEY idx_feedback_created (created_at)
);

-- Cài đặt quản trị viên đã đổi trên web. Không có dòng nào thì dùng giá trị trong .env.
CREATE TABLE IF NOT EXISTS app_settings (
    setting_key   VARCHAR(40)  NOT NULL,                    -- xem resumate.source.Model.SettingKey
    setting_value VARCHAR(300) NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (setting_key)
);
