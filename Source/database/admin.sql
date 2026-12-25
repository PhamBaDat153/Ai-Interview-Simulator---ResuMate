-- ResuMate: tạo tài khoản quản trị (MySQL 8).
--
-- Chạy sau khi đã có bảng: khởi động ứng dụng một lần, hoặc chạy database/schema.sql. Cách chạy:
--   mysql -u root -p --default-character-set=utf8mb4 -e "source database/admin.sql"
--
-- 1. Sửa @admin_email thành email thật của bạn, vì đổi mật khẩu phải xác nhận qua email.
-- 2. Email chưa có tài khoản: tạo tài khoản mới với mật khẩu ban đầu là  ResuMate-Admin-2026
--    Mật khẩu này nằm trong mã nguồn nên ai cũng biết. ĐỔI NGAY sau lần đăng nhập đầu tiên.
--    Email đã có tài khoản: chỉ cấp thêm quyền ADMIN, giữ nguyên mật khẩu.
-- 3. Đang đăng nhập thì đăng xuất rồi đăng nhập lại để nhận quyền mới.
--
-- Chạy lại nhiều lần không tạo trùng.

USE resumate;

SET @admin_email = 'admin@resumate.local';
SET @admin_name = 'Quản trị viên';
SET @admin_password_hash = '{bcrypt}$2a$10$DruagSFZFGJ3f9caJDuS1O1FC.dX8a16VcpJjVjcUehvoT4JXCQH2';

INSERT IGNORE INTO roles (name) VALUES ('USER'), ('RECRUITER'), ('ADMIN');

INSERT INTO users (email, display_name, password_hash, email_verified, created_at)
SELECT LOWER(TRIM(@admin_email)), @admin_name, @admin_password_hash, 1, UTC_TIMESTAMP(6)
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM users
    WHERE email = CONVERT(LOWER(TRIM(@admin_email)) USING utf8mb4) COLLATE utf8mb4_unicode_ci
);

INSERT IGNORE INTO user_roles (user_id, role_id)
SELECT u.id, r.id
FROM users u CROSS JOIN roles r
WHERE u.email = CONVERT(LOWER(TRIM(@admin_email)) USING utf8mb4) COLLATE utf8mb4_unicode_ci
  AND r.name IN ('USER', 'ADMIN');

-- Kết quả: tài khoản và các quyền đang có.
SELECT u.id, u.email, u.display_name, r.name AS role
FROM users u
JOIN user_roles ur ON ur.user_id = u.id
JOIN roles r ON r.id = ur.role_id
WHERE u.email = CONVERT(LOWER(TRIM(@admin_email)) USING utf8mb4) COLLATE utf8mb4_unicode_ci;
