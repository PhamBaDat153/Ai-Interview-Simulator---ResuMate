package resumate.source.Controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import resumate.source.DTO.ApiError;
import resumate.source.Model.FeedbackFeature;
import resumate.source.Model.TooManyRequestsException;
import resumate.source.Service.FeedbackService;
import resumate.source.Service.UsageLimits;

/**
 * Nút "Hữu ích" và "Chưa hữu ích" ở trang kết quả. Trả về 204 nên khi không có JavaScript trang vẫn đứng yên.
 * Không ghi nhật ký thao tác, vì như vậy sẽ biết được phản hồi là của ai.
 */
@RestController
public class FeedbackController {

    private final FeedbackService feedback;
    private final UsageLimits limits;

    public FeedbackController(FeedbackService feedback, UsageLimits limits) {
        this.feedback = feedback;
        this.limits = limits;
    }

    @PostMapping("/feedback")
    public ResponseEntity<ApiError> send(@RequestParam FeedbackFeature feature, @RequestParam boolean helpful,
                                         @RequestParam(required = false) String message, HttpServletRequest request) {
        try {
            limits.sendFeedback(request.getRemoteAddr());
            feedback.send(feature, helpful, message);
            return ResponseEntity.noContent().build();
        } catch (TooManyRequestsException exception) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(new ApiError(exception.getMessage()));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(new ApiError(exception.getMessage()));
        }
    }
}
