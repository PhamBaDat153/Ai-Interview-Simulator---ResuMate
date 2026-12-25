package resumate.source.Service.llm;

import resumate.source.DTO.GeminiMessage;

import java.util.List;
import java.util.Map;

/**
 * Abstraction so business services do not call GeminiClient directly.
 * Implementations: Gemini (current) and Local FastAPI (Phase 1+).
 */
public interface LlmProvider {

    <T> T generateJson(String systemInstruction,
                       List<GeminiMessage> contents,
                       Class<T> type);

    <T> T generateJson(String systemInstruction,
                       List<GeminiMessage> contents,
                       Map<String, Object> responseSchema,
                       Class<T> type);

    String name();

    /**
     * Có trả lời được theo khuôn của chế độ luyện tập hay không.
     */
    default boolean supportsCoaching() {
        return true;
    }
}
