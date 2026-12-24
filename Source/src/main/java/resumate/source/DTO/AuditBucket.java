package resumate.source.DTO;

/**
 * Một cột trong biểu đồ số thao tác theo ngày, giờ hoặc phút. Bấm vào để xem chi tiết khoảng đó.
 */
public record AuditBucket(String label, String title, long count, long percent, boolean selected, String url) {
}
