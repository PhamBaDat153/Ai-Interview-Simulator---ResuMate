package resumate.source.DTO;

import resumate.source.Model.UserAccount;
import resumate.source.Ultilities.VietnamTime;

/**
 * Thông tin tài khoản mà quản trị viên được xem (không có mật khẩu và nội dung CV).
 */
public record AdminUserItem(Long id, String displayName, String email, String phone, String desiredPosition,
                            boolean admin, boolean locked, boolean emailVerified,
                            boolean hasPassword, boolean hasGoogle, boolean hasCv, String createdText) {

    public static AdminUserItem of(UserAccount account) {
        return new AdminUserItem(account.getId(), account.getDisplayName(), account.getEmail(),
                account.getPhone(), account.getDesiredPosition(),
                account.isAdmin(), account.isLocked(), account.isEmailVerified(),
                account.getPasswordHash() != null, account.getGoogleSubject() != null,
                account.getCvPublicId() != null, VietnamTime.format(account.getCreatedAt()));
    }
}
