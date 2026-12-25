package resumate.source.Service.llm;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import resumate.source.DTO.GeminiMessage;
import resumate.source.Service.GeminiClient;

import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(name = "llm.provider", havingValue = "gemini", matchIfMissing = true)
public class GeminiLlmProvider implements LlmProvider {

    private final GeminiClient geminiClient;

    public GeminiLlmProvider(GeminiClient geminiClient) {
        this.geminiClient = geminiClient;
    }

    @Override
    public <T> T generateJson(String systemInstruction,
                              List<GeminiMessage> contents,
                              Class<T> type) {
        return geminiClient.generateJson(systemInstruction, contents, type);
    }

    @Override
    public <T> T generateJson(String systemInstruction,
                              List<GeminiMessage> contents,
                              Map<String, Object> responseSchema,
                              Class<T> type) {
        return geminiClient.generateJson(systemInstruction, contents, responseSchema, type);
    }

    @Override
    public String name() {
        return "gemini";
    }
}
