package resumate.source.Service.llm;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import resumate.source.DTO.GeminiMessage;
import resumate.source.Model.AiCall;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.AiTask;
import resumate.source.Service.AiCallRecorder;
import resumate.source.Service.ml.MlClient;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Mô hình local (Qwen + LoRA) qua dịch vụ ml/serve. Bật bằng llm.provider=local.
 * Buổi phỏng vấn bằng giọng nói vẫn cần Gemini Live, các tác vụ còn lại dùng được mô hình local.
 */
@Component
@ConditionalOnProperty(name = "llm.provider", havingValue = "local")
public class LocalLlmProvider implements LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(LocalLlmProvider.class);

    private final MlClient mlClient;
    private final ObjectMapper mapper;
    private final AiCallRecorder calls;

    public LocalLlmProvider(MlClient mlClient, ObjectMapper mapper, AiCallRecorder calls) {
        this.mlClient = mlClient;
        this.mapper = mapper;
        this.calls = calls;
    }

    @Override
    public <T> T generateJson(String systemInstruction, List<GeminiMessage> contents, Class<T> type) {
        return generateJson(systemInstruction, contents, null, type);
    }

    @Override
    public <T> T generateJson(String systemInstruction,
                              List<GeminiMessage> contents,
                              Map<String, Object> responseSchema,
                              Class<T> type) {
        List<Map<String, String>> messages = contents.stream()
                .map(message -> Map.of(
                        "role", "model".equals(message.getRole()) ? "assistant" : "user",
                        "text", message.getText() == null ? "" : message.getText()))
                .toList();

        String task = resolveTask(type);
        return calls.measure(AiTask.of(type), AiCall.LOCAL_MODEL, usage -> generate(systemInstruction, messages, task, type));
    }

    private <T> T generate(String systemInstruction, List<Map<String, String>> messages, String task, Class<T> type) {
        // Schema của từng tác vụ nằm trong ml/schemas nên responseSchema (định dạng của Gemini) không cần gửi.
        JsonNode content = mlClient.generate(systemInstruction, messages, task);

        try {
            // Giống GeminiClient: giá trị enum lạ thành null để service tự chuẩn hóa.
            return mapper.readerFor(type)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .with(DeserializationFeature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
                    .readValue(content);
        } catch (IOException exception) {
            log.warn("Không thể chuyển JSON của mô hình local thành {}", type.getSimpleName());
            throw new AiServiceException("Kết quả AI trả về không đúng định dạng. Vui lòng thử lại.", exception);
        }
    }

    @Override
    public String name() {
        return "local";
    }

    // ml/schemas chưa có khuôn cho người hướng dẫn và sổ tay.
    @Override
    public boolean supportsCoaching() {
        return false;
    }

    /**
     * Tên tác vụ của ml/serve ứng với kiểu kết quả.
     */
    static String resolveTask(Class<?> type) {
        return switch (type.getSimpleName()) {
            case "EvaluationResponse" -> "cv_jd_eval";
            case "InterviewPlan" -> "interview_plan";
            case "TextTurnResult" -> "interview_turn";
            case "InterviewReport" -> "interview_report";
            default -> throw new IllegalArgumentException("Mô hình local chưa hỗ trợ " + type.getSimpleName());
        };
    }
}
