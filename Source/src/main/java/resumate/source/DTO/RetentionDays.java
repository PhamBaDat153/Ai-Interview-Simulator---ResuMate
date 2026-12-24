package resumate.source.DTO;

/**
 * Số ngày giữ từng loại dữ liệu cá nhân, 0 là không tự xóa. Hiện ở trang quyền riêng tư và những nơi xin đồng ý.
 */
public record RetentionDays(long cvs, long declined, long history, long auditLog) {
}
