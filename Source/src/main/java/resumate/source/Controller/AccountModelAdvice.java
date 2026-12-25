package resumate.source.Controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.UserAccount;
import resumate.source.Service.AccountService;

/**
 * Những gì mọi trang đều cần: tài khoản đang đăng nhập ("account", null nếu là khách) và nơi AI xử lý dữ liệu.
 */
@ControllerAdvice(annotations = Controller.class)
public class AccountModelAdvice {

    private final AccountService accountService;
    private final boolean localModel;

    public AccountModelAdvice(AccountService accountService, @Value("${llm.provider:gemini}") String provider) {
        this.accountService = accountService;
        this.localModel = "local".equalsIgnoreCase(provider.trim());
    }

    /**
     * Đánh giá CV và phỏng vấn nhắn tin chạy bằng mô hình của nhóm (true) hay gửi dữ liệu tới Google (false).
     */
    @ModelAttribute("localModel")
    public boolean localModel() {
        return localModel;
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
