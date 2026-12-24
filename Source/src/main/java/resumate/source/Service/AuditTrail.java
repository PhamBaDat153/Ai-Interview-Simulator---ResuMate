package resumate.source.Service;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import resumate.source.Model.UserAccount;

/**
 * Thông tin bổ sung cho dòng nhật ký của request hiện tại.
 */
public final class AuditTrail {

    private static final String ACTOR = AuditTrail.class.getName() + ".actor";
    private static final String DETAIL = AuditTrail.class.getName() + ".detail";

    private AuditTrail() {
    }

    /**
     * Người thực hiện, khi request không có phiên đăng nhập (ví dụ mở liên kết trong email).
     */
    public static void actor(UserAccount account) {
        set(ACTOR, account);
    }

    public static void detail(String detail) {
        set(DETAIL, detail);
    }

    public static UserAccount actor() {
        return (UserAccount) get(ACTOR);
    }

    public static String detail() {
        return (String) get(DETAIL);
    }

    private static void set(String name, Object value) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();

        if (request != null && value != null) {
            request.setAttribute(name, value, RequestAttributes.SCOPE_REQUEST);
        }
    }

    private static Object get(String name) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        return request == null ? null : request.getAttribute(name, RequestAttributes.SCOPE_REQUEST);
    }
}
