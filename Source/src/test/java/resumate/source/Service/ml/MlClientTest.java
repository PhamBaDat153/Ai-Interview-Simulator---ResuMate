package resumate.source.Service.ml;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import resumate.source.DTO.CvMatchResponse;
import resumate.source.Model.AiServiceException;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Các file trong test/resources/ml là phản hồi thật, do ml/tests/test_api_v2_contract.py ghi ra và luôn đối chiếu lại.
 * Nhờ vậy đổi API ở một bên mà quên bên kia thì có test báo lỗi.
 */
class MlClientTest {

    private final MutableClock clock = new MutableClock();
    private MlTestSupport ml;

    @BeforeEach
    void setUp() {
        ml = MlTestSupport.create(clock);
    }

    // ===================== Phản hồi thật =====================

    @Test
    void theCvIsMatchedAgainstEachRequirement() throws IOException {
        ml.server.expect(requestTo("http://ml.test/v2/candidates/rank"))
                .andExpect(jsonPath("$.job.description").value("JD"))
                .andExpect(jsonPath("$.job.language").value("vi"))
                .andExpect(jsonPath("$.candidates[0].cv_text").value("CV"))
                .andRespond(withSuccess(example("candidates_rank"), MediaType.APPLICATION_JSON));

        List<CvMatchResponse.Requirement> requirements = ml.client.match("CV", "JD", "vi")
                .candidates().getFirst().explanation().coverage();

        assertThat(requirements).filteredOn(item -> item.must() && item.covered()).extracting(item -> item.requirement().text())
                .contains("Thành thạo Java và Spring Boot", "Có kinh nghiệm với PostgreSQL");
        // CV có Java nhưng chỉ 3 năm.
        assertThat(requirements).filteredOn(item -> item.must() && !item.covered()).extracting(item -> item.requirement().text())
                .containsExactly("Từ 5 năm kinh nghiệm Java");
    }

    @Test
    void generatedContentIsRead() throws IOException {
        answer("/v2/generate", "generate");

        assertThat(ml.client.generate(null, List.of(), "interview_plan").path("requirements")).isNotEmpty();
    }

    // ===================== Lỗi =====================

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "401; tạm thời không khả dụng", "429; đang quá tải", "500; tạm thời không khả dụng", "503; tạm thời không khả dụng",
            "413; quá dài", "422; chỉ dẫn dành cho AI"})
    void errorsBecomeSentencesPeopleUnderstand(int status, String message) {
        ml.server.expect(anything()).andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatThrownBy(() -> ml.client.match("CV", "JD", "vi"))
                // 4xx là do nội dung người dùng gửi nên trang web hiện lại form.
                .isInstanceOf(status == 413 || status == 422 ? IllegalArgumentException.class : AiServiceException.class)
                .hasMessageContaining(message);
    }

    @Test
    void afterThreeFailuresPagesNoLongerWaitUntilTheServiceIsBack() throws IOException {
        ml.server.expect(ExpectedCount.times(3), anything()).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        ml.server.expect(ExpectedCount.twice(), requestTo("http://ml.test/v2/candidates/rank")).andRespond(withSuccess(example("candidates_rank"), MediaType.APPLICATION_JSON));

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> ml.client.match("CV", "JD", "vi")).isInstanceOf(AiServiceException.class);
        }

        clock.now = clock.now.plus(Duration.ofSeconds(31));
        assertThat(ml.client.match("CV", "JD", "vi").candidates()).isNotEmpty();
        assertThat(ml.client.match("CV", "JD", "vi").candidates()).isNotEmpty();
        ml.server.verify();
    }

    private void answer(String path, String example) throws IOException {
        ml.server.expect(requestTo("http://ml.test" + path)).andRespond(withSuccess(example(example), MediaType.APPLICATION_JSON));
    }

    private static byte[] example(String name) throws IOException {
        return new ClassPathResource("ml/" + name + ".json").getContentAsByteArray();
    }

    private static final class MutableClock extends Clock {

        private Instant now = Instant.parse("2026-12-24T00:00:00Z");

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
