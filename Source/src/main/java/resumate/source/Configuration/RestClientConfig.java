package resumate.source.Configuration;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * HTTP client dùng cho Gemini. Dịch vụ ML nội bộ có client riêng với thời gian chờ ngắn hơn (xem MlClient).
 */
@Configuration
public class RestClientConfig {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    // Tạo báo cáo có thể mất hơn 30 giây nên để dư.
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(120);

    @Bean
    public RestClient.Builder restClientBuilder() {
        // Có giới hạn thời gian chờ để Gemini bị treo không giữ buổi phỏng vấn đứng mãi.
        return RestClient.builder().requestFactory(requestFactory(CONNECT_TIMEOUT, READ_TIMEOUT));
    }

    public static JdkClientHttpRequestFactory requestFactory(Duration connectTimeout, Duration readTimeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                // uvicorn chỉ nói HTTP/1.1; để mặc định thì mỗi request kèm một lần xin nâng cấp HTTP/2.
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .build());
        factory.setReadTimeout(readTimeout);
        return factory;
    }

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }
}
