package resumate.source.Controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.UserAccount;
import resumate.source.Service.AccountService;
import resumate.source.Service.SettingsService;

/**
 * Những gì mọi trang đều cần: tài khoản đang đăng nhập ("account", null nếu là khách), nơi AI xử lý dữ liệu
 * và địa chỉ của trang web.
 */
@ControllerAdvice(annotations = Controller.class)
public class AccountModelAdvice {

    private final AccountService accountService;
    private final SettingsService settings;
    private final boolean localModel;
    private final String siteUrl;

    public AccountModelAdvice(AccountService accountService, SettingsService settings,
                              @Value("${llm.provider:gemini}") String provider,
                              @Value("${resumate.base-url}") String baseUrl) {
        this.accountService = accountService;
        this.settings = settings;
        this.localModel = "local".equalsIgnoreCase(provider.trim());
        this.siteUrl = withoutTrailingSlash(baseUrl);
    }

    /**
     * Đánh giá CV và phỏng vấn nhắn tin chạy bằng mô hình của nhóm (true) hay gửi dữ liệu tới Google (false).
     */
    @ModelAttribute("localModel")
    public boolean localModel() {
        return localModel;
    }

    /**
     * Địa chỉ lấy từ cấu hình, vì địa chỉ trong request có thể bị giả.
     */
    @ModelAttribute("siteUrl")
    public String siteUrl() {
        return siteUrl;
    }

    static String withoutTrailingSlash(String url) {
        return url.trim().replaceAll("/+$", "");
    }

    /**
     * Thông báo của quản trị viên, hiện đầu mọi trang; rỗng thì không hiện.
     */
    @ModelAttribute("siteNotice")
    public String siteNotice() {
        return settings.siteNotice();
    }

    /**
     * Không gán tham số của request vào tài khoản, nếu không ai cũng đổi được email hay quyền bằng cách thêm tham số vào URL.
     */
    @ModelAttribute(name = "account", binding = false)
    public UserAccount account() {
        return AccountPrincipal.current()
                .flatMap(principal -> accountService.find(principal.getUserId()))
                .orElse(null);
    }
}
