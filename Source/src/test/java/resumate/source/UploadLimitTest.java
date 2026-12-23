package resumate.source;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Value;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Giới hạn dung lượng do Tomcat kiểm tra nên phải chạy máy chủ thật, MockMvc không tái hiện được.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UploadLimitTest {

    @Value("${local.server.port}")
    private int port;

    @Test
    void oversizedUploadReturnsToFormWithMessage() throws Exception {
        assertThat(upload("/cv-evaluation")).endsWith("/cv-evaluation?uploadError");
        assertThat(upload("/interview/live/setup")).endsWith("/interview/live/setup?uploadError");
    }

    private String upload(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .version(HttpClient.Version.HTTP_1_1)
                .header("Content-Type", "multipart/form-data; boundary=x")
                .POST(HttpRequest.BodyPublishers.ofByteArrays(List.of(
                        ("--x\r\nContent-Disposition: form-data; name=\"cvFile\"; filename=\"cv.pdf\"\r\n\r\n")
                                .getBytes(StandardCharsets.UTF_8),
                        new byte[6 * 1024 * 1024],
                        "\r\n--x--\r\n".getBytes(StandardCharsets.UTF_8))))
                .build();

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            assertThat(response.statusCode()).isEqualTo(302);
            return response.headers().firstValue("Location").orElseThrow();
        }
    }
}
