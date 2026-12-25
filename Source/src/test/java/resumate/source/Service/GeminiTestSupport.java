package resumate.source.Service;

import com.fasterxml.jackson.databind.ObjectMapper;

import resumate.source.Repository.AiCallRepository;

import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;

/**
 * Tạo phản hồi generateContent giả lập cho các bài test.
 */
final class GeminiTestSupport {

    static final String BASE_URL = "https://generativelanguage.googleapis.com";

    static final AiCallRecorder CALLS = new AiCallRecorder(mock(AiCallRepository.class));

    private GeminiTestSupport() {
    }

    static String generateContentResponse(String text) {
        try {
            return new ObjectMapper().writeValueAsString(Map.of(
                    "candidates", List.of(Map.of(
                            "content", Map.of(
                                    "role", "model",
                                    "parts", List.of(Map.of("text", text))),
                            "finishReason", "STOP"))));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
