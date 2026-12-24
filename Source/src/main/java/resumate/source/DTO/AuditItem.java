package resumate.source.DTO;

import resumate.source.Model.AuditLog;
import resumate.source.Ultilities.VietnamTime;

/**
 * Một dòng nhật ký để hiển thị. hourText là nhóm ngày và giờ, timeText có đủ phút và giây.
 */
public record AuditItem(String hourText, String timeText, String dateTimeText, Long userId, String userEmail,
                        String action, String detail, boolean success, String ipAddress) {

    public static AuditItem of(AuditLog log) {
        return new AuditItem(
                VietnamTime.format(log.getCreatedAt(), "dd/MM/yyyy, H 'giờ'"),
                VietnamTime.format(log.getCreatedAt(), "HH:mm:ss"),
                VietnamTime.format(log.getCreatedAt()),
                log.getUserId(), log.getUserEmail(), log.getAction().getLabel(),
                log.getDetail(), log.isSuccess(), log.getIpAddress());
    }
}
