package resumate.source.Model;

import lombok.Getter;

/**
 * Các thao tác được ghi vào nhật ký.
 */
@Getter
public enum AuditAction {
    REGISTER("Đăng ký tài khoản"),
    VERIFY_EMAIL("Xác nhận email"),
    RESEND_VERIFICATION("Gửi lại email xác nhận"),
    LOGIN("Đăng nhập"),
    LOGOUT("Đăng xuất"),
    FORGOT_PASSWORD("Yêu cầu đặt lại mật khẩu"),
    RESET_PASSWORD("Đặt lại mật khẩu"),
    REQUEST_PASSWORD_CHANGE("Yêu cầu đổi mật khẩu"),
    CONFIRM_PASSWORD_CHANGE("Xác nhận đổi mật khẩu"),

    UPDATE_PROFILE("Sửa thông tin cá nhân"),
    UPDATE_AVATAR("Đổi ảnh đại diện"),
    DELETE_AVATAR("Xóa ảnh đại diện"),
    UPDATE_CV("Lưu CV mặc định"),
    DELETE_CV("Xóa CV mặc định"),
    DOWNLOAD_CV("Tải CV mặc định"),
    PREVIEW_CV("Xem trước CV mặc định"),

    EVALUATE_CV("Đánh giá CV"),
    VIEW_EVALUATION("Xem kết quả đánh giá CV"),
    DELETE_EVALUATION("Xóa kết quả đánh giá CV"),
    CREATE_INTERVIEW("Tạo buổi phỏng vấn"),
    ENTER_INTERVIEW("Vào phòng phỏng vấn"),
    FINISH_INTERVIEW("Kết thúc phỏng vấn"),
    VIEW_REPORT("Xem báo cáo phỏng vấn"),
    DELETE_INTERVIEW("Xóa buổi phỏng vấn"),

    ADMIN_VIEW_USER("Quản trị: xem người dùng"),
    ADMIN_LOCK_USER("Quản trị: khóa tài khoản"),
    ADMIN_UNLOCK_USER("Quản trị: mở khóa tài khoản"),
    ADMIN_GRANT("Quản trị: cấp quyền admin"),
    ADMIN_REVOKE("Quản trị: gỡ quyền admin"),
    ADMIN_DELETE_USER("Quản trị: xóa tài khoản");

    private final String label;

    AuditAction(String label) {
        this.label = label;
    }
}
