package resumate.source.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import resumate.source.Model.AiCall;
import resumate.source.Model.AiOutcome;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.AiTask;
import resumate.source.Repository.AiCallRepository;
import resumate.source.Service.ml.MlClient;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Function;

/**
 * Ghi thời gian, token và kết quả của mỗi lần gọi AI cho trang quản trị. Không ghi nội dung và người gọi.
 */
@Service
public class AiCallRecorder {

    private static final Logger log = LoggerFactory.getLogger(AiCallRecorder.class);

    private final AiCallRepository calls;

    public AiCallRecorder(AiCallRepository calls) {
        this.calls = calls;
    }

    /**
     * Số token của lần gọi, do bên gọi điền khi có phản hồi.
     */
    public static final class Usage {
        private Integer input;
        private Integer output;

        public void set(Integer input, Integer output) {
            this.input = input;
            this.output = output;
        }
    }

    /**
     * Chạy lần gọi rồi ghi lại. Dữ liệu người dùng bị từ chối (IllegalArgumentException) không phải lỗi của AI nên không ghi.
     */
    public <T> T measure(AiTask task, String model, Function<Usage, T> call) {
        long start = System.nanoTime();
        Usage usage = new Usage();

        try {
            T result = call.apply(usage);
            save(task, model, AiOutcome.SUCCESS, start, usage);
            return result;
        } catch (AiServiceException exception) {
            save(task, model, outcome(exception), start, usage);
            throw exception;
        }
    }

    static AiOutcome outcome(AiServiceException exception) {
        return switch (exception.getCause()) {
            case RestClientResponseException response -> response.getStatusCode().value() == 429
                    ? AiOutcome.RATE_LIMITED : AiOutcome.SERVICE_ERROR;
            case RestClientException ignored -> AiOutcome.UNREACHABLE;
            // Dịch vụ ML vừa hỏng nên yêu cầu bị từ chối ngay, không gửi đi.
            case null -> MlClient.UNAVAILABLE.equals(exception.getMessage())
                    ? AiOutcome.UNREACHABLE : AiOutcome.BAD_RESPONSE;
            default -> AiOutcome.BAD_RESPONSE;
        };
    }

    /**
     * Không ghi được số liệu thì chỉ báo trong log, người dùng vẫn nhận kết quả.
     */
    private void save(AiTask task, String model, AiOutcome outcome, long start, Usage usage) {
        try {
            AiCall entry = new AiCall();
            entry.setCreatedAt(Instant.now());
            entry.setTask(task);
            entry.setModel(model);
            entry.setOutcome(outcome);
            entry.setDurationMs((int) Duration.ofNanos(System.nanoTime() - start).toMillis());
            entry.setInputTokens(usage.input);
            entry.setOutputTokens(usage.output);
            calls.save(entry);
        } catch (RuntimeException exception) {
            log.error("Không ghi được số liệu gọi AI", exception);
        }
    }
}
