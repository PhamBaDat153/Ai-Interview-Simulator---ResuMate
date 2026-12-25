package resumate.source.DTO;

/**
 * Số ngày giữ từng loại dữ liệu cá nhân, 0 là không tự xóa. Hiện ở trang quyền riêng tư.
 */
public record RetentionDays(long history, long auditLog, long feedback, long stats) {
}
