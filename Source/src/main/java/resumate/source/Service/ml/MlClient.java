package resumate.source.Service.ml;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import resumate.source.Configuration.RestClientConfig;
import resumate.source.DTO.CvMatchResponse;
import resumate.source.Model.AiServiceException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Nơi duy nhất gọi dịch vụ ML nội bộ (thư mục ml/serve): đối chiếu CV với mô tả công việc
 * và sinh nội dung bằng mô hình local.
 * Mọi lỗi được đổi thành AiServiceException với thông báo chung; chi tiết chỉ ghi log, không kèm nội dung CV/JD.
 */
@Component
public class MlClient {

    public static final String UNAVAILABLE =
            "Dịch vụ AI tạm thời không khả dụng. Vui lòng thử lại sau ít phút.";

    private static final Logger log = LoggerFactory.getLogger(MlClient.class);

    private static final String TOKEN_HEADER = "X-Internal-Token";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

    private final ObjectMapper mapper;
    // Sinh nội dung chậm hơn đối chiếu nhiều nên có thời gian chờ và ngắt mạch riêng.
    private final Channel match;
    private final Channel generate;

    record Channel(RestClient client, CircuitBreaker breaker) {
    }

    @Autowired
    public MlClient(ObjectMapper mapper,
                    @Value("${resumate.ml.base-url}") String baseUrl,
                    @Value("${resumate.ml.token:}") String token,
                    @Value("${resumate.ml.match-timeout:10s}") Duration matchTimeout,
                    @Value("${resumate.ml.generate-timeout:120s}") Duration generateTimeout) {
        this(mapper, channel(baseUrl, token, matchTimeout), channel(baseUrl, token, generateTimeout));
    }

    MlClient(ObjectMapper mapper, Channel match, Channel generate) {
        this.mapper = mapper;
        this.match = match;
        this.generate = generate;
    }

    private static Channel channel(String baseUrl, String token, Duration timeout) {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(RestClientConfig.requestFactory(CONNECT_TIMEOUT, timeout));

        if (!token.isBlank()) {
            builder.defaultHeader(TOKEN_HEADER, token.trim());
        }

        return new Channel(builder.build(), new CircuitBreaker(3, Duration.ofSeconds(30), Clock.systemUTC()));
    }

    // ===================== Đối chiếu =====================

    /**
     * Đối chiếu nhanh một CV với một mô tả công việc, dùng làm gợi ý phụ nên không chờ lâu.
     */
    public CvMatchResponse match(String cvText, String jdText, String language) {
        // Dịch vụ ML nhận mô tả công việc dưới dạng một tin tuyển dụng.
        Map<String, Object> job = Map.of(
                "job_id", "jd", "title", "", "company", "", "location", "", "language", language,
                "description", jdText, "requirements", List.of(), "source", "PLATFORM", "is_active", true,
                "updated_at", Instant.now().toString());
        return post(match, "/v2/candidates/rank",
                Map.of("job", job, "candidates", List.of(Map.of("candidate_id", "cv", "cv_text", cvText)), "top_k", 1),
                CvMatchResponse.class);
    }

    // ===================== Mô hình ngôn ngữ =====================

    /**
     * Trả về trường content (JSON) do mô hình local sinh ra.
     */
    public JsonNode generate(String system, List<Map<String, String>> messages, String task) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("system", system);
        body.put("messages", messages);
        body.put("task", task);

        JsonNode content = post(generate, "/v2/generate", body, JsonNode.class).get("content");

        if (content == null || content.isNull()) {
            throw new AiServiceException("AI trả về kết quả rỗng. Vui lòng thử lại.");
        }

        return content;
    }

    /**
     * Dịch vụ ML có đang chạy không, dùng cho trang quản trị.
     */
    public boolean isRunning() {
        try {
            match.client().get().uri("/health").retrieve().toBodilessEntity();
            return true;
        } catch (RestClientException exception) {
            return false;
        }
    }

    // ===================== Gửi yêu cầu =====================

    private <T> T post(Channel channel, String uri, Object body, Class<T> type) {
        if (!channel.breaker().tryAcquire()) {
            throw new AiServiceException(UNAVAILABLE);
        }

        try {
            // Gửi và đọc bằng ObjectMapper của ứng dụng, không qua bộ chuyển đổi mặc định của RestClient.
            String raw = channel.client().post().uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.writeValueAsBytes(body))
                    .retrieve().body(String.class);
            channel.breaker().succeeded();

            T result = mapper.readValue(raw == null ? "null" : raw, type);

            if (result == null) {
                throw new AiServiceException(UNAVAILABLE);
            }

            return result;
        } catch (RestClientResponseException exception) {
            throw translate(channel, uri, exception);
        } catch (RestClientException exception) {
            // Mỗi lần dịch vụ ngừng chỉ báo một dòng.
            if (channel.breaker().failed() == 1) {
                log.warn("Không kết nối được dịch vụ ML ({}): {}", uri, exception.getClass().getSimpleName());
            }
            throw new AiServiceException(UNAVAILABLE, exception);
        } catch (JsonProcessingException exception) {
            log.warn("Phản hồi của dịch vụ ML không đúng định dạng ({}): {}", uri, exception.getOriginalMessage());
            throw new AiServiceException(UNAVAILABLE, exception);
        }
    }

    private RuntimeException translate(Channel channel, String uri, RestClientResponseException exception) {
        int status = exception.getStatusCode().value();
        log.warn("Dịch vụ ML trả về lỗi HTTP {} cho {}", status, uri);

        // 4xx nghĩa là dịch vụ vẫn sống nên không tính vào ngắt mạch.
        if (exception.getStatusCode().is5xxServerError()) {
            channel.breaker().failed();
        } else {
            channel.breaker().succeeded();
        }

        return switch (status) {
            case 401 -> {
                log.error("INTERNAL_ML_TOKEN của trang web và dịch vụ ML không khớp");
                yield new AiServiceException(UNAVAILABLE, exception);
            }
            case 413 -> new IllegalArgumentException("Nội dung quá dài. Vui lòng rút gọn rồi thử lại.");
            case 422 -> new IllegalArgumentException(
                    "Nội dung có đoạn trông như chỉ dẫn dành cho AI nên không xử lý được. Hãy bỏ đoạn đó rồi thử lại.");
            case 429 -> new AiServiceException("Dịch vụ AI đang quá tải. Vui lòng thử lại sau ít phút.", exception);
            default -> new AiServiceException(UNAVAILABLE, exception);
        };
    }
}
