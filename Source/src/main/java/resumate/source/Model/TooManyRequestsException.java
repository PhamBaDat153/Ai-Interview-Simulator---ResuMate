package resumate.source.Model;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Người dùng đã hết lượt của một chức năng. Message hiện thẳng cho người dùng.
 */
@ResponseStatus(HttpStatus.TOO_MANY_REQUESTS)
public class TooManyRequestsException extends IllegalStateException {
    public TooManyRequestsException(String message) {
        super(message);
    }
}
