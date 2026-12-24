package resumate.source.Configuration;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.support.RequestContextUtils;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.UserAccount;
import resumate.source.Service.AuditService;
import resumate.source.Service.AuditTrail;

import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Ghi nhật ký cho mọi phương thức có @Audited sau khi xử lý xong.
 * Đăng nhập và đăng xuất do Spring Security xử lý nên được ghi trong SecurityConfiguration.
 */
@Component
public class AuditInterceptor implements HandlerInterceptor {

    private static final String ERROR = AuditInterceptor.class.getName() + ".error";

    private final AuditService auditService;

    public AuditInterceptor(AuditService auditService) {
        this.auditService = auditService;
    }

    /**
     * Controller báo lỗi cho người dùng bằng thuộc tính "error" (trong model hoặc sau khi chuyển trang).
     */
    @Override
    public void postHandle(HttpServletRequest request, HttpServletResponse response,
                           Object handler, ModelAndView result) {
        Object error = result == null ? null : result.getModel().get("error");

        // Thông báo lỗi của request trước, được mang sang sau khi chuyển trang, không phải lỗi của thao tác này.
        Map<String, ?> previous = RequestContextUtils.getInputFlashMap(request);

        if (previous != null && error == previous.get("error")) {
            error = null;
        }

        if (error == null) {
            error = RequestContextUtils.getOutputFlashMap(request).get("error");
        }

        if (error == null && result != null && "invalidLink".equals(result.getViewName())) {
            error = "Liên kết không hợp lệ hoặc đã hết hạn";
        }

        request.setAttribute(ERROR, error);
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception exception) {
        Audited audited = handler instanceof HandlerMethod method ? method.getMethodAnnotation(Audited.class) : null;

        if (audited == null) {
            return;
        }

        Object error = request.getAttribute(ERROR);
        boolean success = error == null && exception == null && response.getStatus() < 400;

        if (!success && error == null) {
            error = "Lỗi " + (exception == null ? response.getStatus() : 500);
        }

        String detail = Stream.of(AuditTrail.detail() == null ? pathId(request) : AuditTrail.detail(), error)
                .filter(part -> part != null)
                .map(Object::toString)
                .collect(Collectors.joining(". "));

        UserAccount actor = AuditTrail.actor();
        Long userId = actor != null
                ? actor.getId()
                : AccountPrincipal.current().map(AccountPrincipal::getUserId).orElse(null);

        auditService.record(audited.value(), userId, detail, success, request.getRemoteAddr());
    }

    private static Object pathId(HttpServletRequest request) {
        return request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> variables
                ? variables.get("id")
                : null;
    }
}
