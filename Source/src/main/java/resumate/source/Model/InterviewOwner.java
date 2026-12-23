package resumate.source.Model;

import jakarta.servlet.http.HttpSession;

/**
 * Người đang yêu cầu truy cập buổi phỏng vấn: tài khoản đã đăng nhập, hoặc khách (theo HttpSession).
 */
public record InterviewOwner(String httpSessionId, Long userId) {

    public static InterviewOwner current(HttpSession httpSession) {
        return new InterviewOwner(httpSession.getId(),
                AccountPrincipal.current().map(AccountPrincipal::getUserId).orElse(null));
    }

    /**
     * Buổi phỏng vấn đã gắn với tài khoản thì chỉ tài khoản đó xem được, kể cả trên cùng trình duyệt.
     */
    public boolean owns(InterviewSession session) {
        if (session.getOwnerUserId() != null) {
            return session.getOwnerUserId().equals(userId);
        }

        return session.getOwnerSessionId() != null && session.getOwnerSessionId().equals(httpSessionId);
    }
}
