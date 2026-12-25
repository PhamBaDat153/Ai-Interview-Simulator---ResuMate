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
import resumate.source.DTO.JobIndexDocument;
import resumate.source.DTO.JobRecommendResponse;
import resumate.source.DTO.JobSearchFilter;
import resumate.source.DTO.MlIndexStats;
import resumate.source.DTO.RankedCandidatesResponse;
import resumate.source.DTO.SecurityScanResult;
import resumate.source.Model.AiServiceException;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Nơi duy nhất gọi dịch vụ ML nội bộ (thư mục ml/serve): tìm kiếm, gợi ý việc, xếp hạng, quét an toàn,
 * đồng bộ chỉ mục và sinh nội dung bằng mô hình local.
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
    // Sinh nội dung chậm hơn tìm kiếm nhiều nên có thời gian chờ và ngắt mạch riêng.
    private final Channel search;
    private final Channel generate;

    record Channel(RestClient client, CircuitBreaker breaker) {
    }

    @Autowired
    public MlClient(ObjectMapper mapper,
                    @Value("${resumate.ml.base-url}") String baseUrl,
                    @Value("${resumate.ml.token:}") String token,
                    @Value("${resumate.ml.search-timeout:10s}") Duration searchTimeout,
                    @Value("${resumate.ml.generate-timeout:120s}") Duration generateTimeout) {
        this(mapper, channel(baseUrl, token, searchTimeout), channel(baseUrl, token, generateTimeout));
    }

    MlClient(ObjectMapper mapper, Channel search, Channel generate) {
        this.mapper = mapper;
        this.search = search;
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

    // ===================== An toàn =====================

    /**
     * Ẩn thông tin cá nhân và tìm dấu hiệu chèn lệnh. kind là "CV" hoặc "JD".
     */
    public SecurityScanResult scan(String text, String kind) {
        return post(search, "/v2/security/scan", Map.of("text", text, "kind", kind), SecurityScanResult.class);
    }

    // ===================== Tìm việc =====================

    public JobRecommendResponse search(String query, JobSearchFilter filter, int topK) {
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("location", filter.location());
        filters.put("level", filter.level() == null ? null : filter.level().name());
        filters.put("salary_min", filter.salaryMin());
        filters.put("only_active", true);

        return post(search, "/v2/jobs/search",
                Map.of("query", query, "filters", filters, "top_k", topK), JobRecommendResponse.class);
    }

    public JobRecommendResponse recommend(String cvText, String language, int topK) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cv_text", cvText);
        body.put("language", language);
        body.put("top_k", topK);
        body.put("only_active", true);
        body.put("scrub_pii", true);
        body.put("explain", Map.of("coverage", true, "counterfactual", true, "token_attribution", false));
        return post(search, "/v2/jobs/recommend", body, JobRecommendResponse.class);
    }

    /**
     * Xếp hạng hồ sơ cho một tin tuyển dụng. candidates: mã hồ sơ và CV đã ẩn thông tin cá nhân.
     */
    public RankedCandidatesResponse rank(JobIndexDocument job, Map<String, String> candidates) {
        List<Map<String, String>> items = candidates.entrySet().stream()
                .map(entry -> Map.of("candidate_id", entry.getKey(), "cv_text", entry.getValue()))
                .toList();
        return post(generate, "/v2/candidates/rank",
                Map.of("job", job, "candidates", items, "top_k", items.size()), RankedCandidatesResponse.class);
    }

    /**
     * Đối chiếu nhanh một CV với một mô tả công việc, dùng làm gợi ý phụ nên không chờ lâu.
     */
    public RankedCandidatesResponse match(JobIndexDocument job, String cvText) {
        return post(search, "/v2/candidates/rank",
                Map.of("job", job, "candidates", List.of(Map.of("candidate_id", "cv", "cv_text", cvText)), "top_k", 1),
                RankedCandidatesResponse.class);
    }

    // ===================== Chỉ mục =====================

    public void upsert(JobIndexDocument job) {
        post(search, "/v2/index/upsert", Map.of("job", job), JsonNode.class);
    }

    public void delete(String jobId) {
        post(search, "/v2/index/delete", Map.of("job_id", jobId), JsonNode.class);
    }

    public void rebuild(List<JobIndexDocument> jobs) {
        post(generate, "/v2/index/rebuild", Map.of("jobs", jobs), JsonNode.class);
    }

    public MlIndexStats stats() {
        return send(search, "/v2/index/stats", null, MlIndexStats.class);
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

    // ===================== Gửi yêu cầu =====================

    private <T> T post(Channel channel, String uri, Object body, Class<T> type) {
        return send(channel, uri, body, type);
    }

    private <T> T send(Channel channel, String uri, Object body, Class<T> type) {
        if (!channel.breaker().tryAcquire()) {
            throw new AiServiceException(UNAVAILABLE);
        }

        try {
            // Gửi và đọc bằng ObjectMapper của ứng dụng, không qua bộ chuyển đổi mặc định của RestClient.
            String raw = body == null
                    ? channel.client().get().uri(uri).retrieve().body(String.class)
                    : channel.client().post().uri(uri)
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
            // Mỗi lần dịch vụ ngừng chỉ báo một dòng, vì việc chạy nền vẫn thử lại đều đặn.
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
