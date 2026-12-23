package resumate.source.Controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.UserAccount;
import resumate.source.Service.AccountService;

/**
 * Đưa tài khoản đang đăng nhập vào model "account" của mọi trang (null nếu là khách).
 */
@ControllerAdvice(annotations = Controller.class)
public class AccountModelAdvice {

    private final AccountService accountService;

    public AccountModelAdvice(AccountService accountService) {
        this.accountService = accountService;
    }

    @ModelAttribute("account")
    public UserAccount account() {
        return AccountPrincipal.current()
                .flatMap(principal -> accountService.find(principal.getUserId()))
                .orElse(null);
    }
}
