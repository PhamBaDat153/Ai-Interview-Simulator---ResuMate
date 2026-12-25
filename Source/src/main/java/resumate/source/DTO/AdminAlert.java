package resumate.source.DTO;

/**
 * Một việc quản trị viên nên xem ngay. serious: đang ảnh hưởng tới người dùng hoặc chi phí.
 */
public record AdminAlert(boolean serious, String text, String url, String action) {
}
