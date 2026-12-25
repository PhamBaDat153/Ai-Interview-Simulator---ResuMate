package resumate.source.Service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;
import resumate.source.Model.AccountTokenType;

import java.io.IOException;
import java.util.Locale;

/**
 * Gửi email chứa liên kết xác nhận. Chạy nền để trang không phải chờ máy chủ mail,
 * và để thời gian phản hồi không cho biết email có tồn tại hay không.
 */
@Service
public class AccountMailService {

    private static final Logger log = LoggerFactory.getLogger(AccountMailService.class);

    private final JavaMailSender mailSender;
    private final ITemplateEngine templateEngine;
    private final ServiceStatus status;
    private final boolean enabled;
    private final String from;
    private final String baseUrl;

    public AccountMailService(JavaMailSender mailSender,
                              ITemplateEngine templateEngine,
                              ServiceStatus status,
                              @Value("${spring.mail.host:}") String host,
                              @Value("${resumate.mail.from:}") String from,
                              @Value("${resumate.base-url}") String baseUrl) {
        this.mailSender = mailSender;
        this.templateEngine = templateEngine;
        this.status = status;
        this.enabled = !host.isBlank();
        this.from = from;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    public boolean isEnabled() {
        return enabled;
    }

    @Async
    public void sendLink(String email, String displayName, AccountTokenType type, String token) {

        // Địa chỉ lấy từ cấu hình, không lấy từ request, để không ai giả được tên miền trong email.
        String link = baseUrl + type.getPath() + "?token=" + token;

        if (!enabled) {
            log.warn("Chưa cấu hình MAIL_HOST nên không gửi email. Liên kết {} cho {}: {}", type, email, link);
            return;
        }

        Content content = switch (type) {
            case VERIFY_EMAIL -> new Content("Xác nhận email của bạn",
                    "Bấm nút bên dưới để hoàn tất đăng ký tài khoản ResuMate. Liên kết có hiệu lực trong 24 giờ.",
                    "Xác nhận email",
                    "Nếu bạn không đăng ký ResuMate, hãy bỏ qua email này.");
            case RESET_PASSWORD -> new Content("Đặt lại mật khẩu",
                    "Bấm nút bên dưới để đặt mật khẩu mới cho tài khoản ResuMate. Liên kết có hiệu lực trong 30 phút.",
                    "Đặt lại mật khẩu",
                    "Nếu bạn không yêu cầu, hãy bỏ qua email này. Mật khẩu của bạn không thay đổi.");
            case CHANGE_PASSWORD -> new Content("Xác nhận đổi mật khẩu",
                    "Mật khẩu mới chỉ có hiệu lực sau khi bạn bấm nút bên dưới. Liên kết có hiệu lực trong 30 phút.",
                    "Xác nhận đổi mật khẩu",
                    "Nếu bạn không yêu cầu, đừng bấm nút. Có người đang biết mật khẩu của bạn, hãy đổi mật khẩu ngay.");
        };

        try {
            Context context = new Context(Locale.forLanguageTag("vi"));
            context.setVariable("name", displayName);
            context.setVariable("content", content);
            context.setVariable("link", link);

            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, "UTF-8");
            helper.setFrom(from, "ResuMate");
            helper.setTo(email);
            helper.setSubject(content.title() + " | ResuMate");
            helper.setText(templateEngine.process("mail/link", context), true);
            mailSender.send(message);
            status.report(ServiceStatus.Service.MAIL, true);
        } catch (MailException | MessagingException | IOException exception) {
            status.report(ServiceStatus.Service.MAIL, false);
            log.error("Không gửi được email {}", type, exception);
        }
    }

    public record Content(String title, String text, String button, String note) {
    }
}
