package resumate.source.Model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.time.Duration;

/**
 * Loại liên kết xác nhận gửi qua email.
 */
@Getter
@RequiredArgsConstructor
public enum AccountTokenType {
    VERIFY_EMAIL("/verify-email", Duration.ofHours(24)),
    RESET_PASSWORD("/reset-password", Duration.ofMinutes(30)),
    CHANGE_PASSWORD("/confirm-password", Duration.ofMinutes(30));

    private final String path;
    private final Duration validity;
}
