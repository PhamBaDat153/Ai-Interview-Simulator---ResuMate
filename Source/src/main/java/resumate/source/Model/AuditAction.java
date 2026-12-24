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

    RECOMMEND_JOBS("Tìm việc theo CV"),
    SAVE_CANDIDATE_CV("Lưu CV tìm việc"),
    DELETE_CANDIDATE_CV("Xóa CV tìm việc"),
    CHANGE_RESEARCH_CONSENT("Đổi đồng ý dùng dữ liệu nghiên cứu"),
    APPLY_JOB("Ứng tuyển"),
    WITHDRAW_APPLICATION("Rút hồ sơ ứng tuyển"),
    DELETE_MY_DATA("Xóa dữ liệu của mình"),
    DELETE_ACCOUNT("Tự xóa tài khoản"),

    SAVE_COMPANY("Lưu thông tin công ty"),
    SAVE_JOB("Lưu tin tuyển dụng"),
    PUBLISH_JOB("Đăng tin tuyển dụng"),
    CLOSE_JOB("Đóng tin tuyển dụng"),
    DELETE_JOB("Xóa tin tuyển dụng"),
    VIEW_APPLICANTS("Xem danh sách hồ sơ ứng tuyển"),
    VIEW_APPLICANT("Xem hồ sơ ứng viên"),
    DECIDE_APPLICATION("Đổi trạng thái hồ sơ ứng viên"),

    ADMIN_VIEW_USER("Quản trị: xem người dùng"),
    ADMIN_LOCK_USER("Quản trị: khóa tài khoản"),
    ADMIN_UNLOCK_USER("Quản trị: mở khóa tài khoản"),
    ADMIN_GRANT("Quản trị: cấp quyền admin"),
    ADMIN_REVOKE("Quản trị: gỡ quyền admin"),
    ADMIN_DELETE_USER("Quản trị: xóa tài khoản"),
    ADMIN_APPROVE_COMPANY("Quản trị: duyệt công ty"),
    ADMIN_REJECT_COMPANY("Quản trị: từ chối công ty"),
    ADMIN_APPROVE_JOB("Quản trị: duyệt tin tuyển dụng"),
    ADMIN_REJECT_JOB("Quản trị: từ chối tin tuyển dụng"),
    ADMIN_REBUILD_INDEX("Quản trị: dựng lại chỉ mục"),
    ADMIN_RETRY_INDEX("Quản trị: gửi lại tin lỗi sang chỉ mục"),
    ADMIN_IMPORT_SEED("Quản trị: nạp dữ liệu mô phỏng");

    private final String label;

    AuditAction(String label) {
        this.label = label;
    }
}
