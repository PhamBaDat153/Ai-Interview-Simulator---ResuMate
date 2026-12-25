package resumate.source.Service.ml;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import resumate.source.DTO.JdStructure;
import resumate.source.DTO.JobHitView;
import resumate.source.DTO.JobIndexDocument;
import resumate.source.DTO.JobRecommendResponse;
import resumate.source.DTO.JobSearchFilter;
import resumate.source.DTO.MatchView;
import resumate.source.DTO.MlIndexStats;
import resumate.source.DTO.RankedCandidatesResponse;
import resumate.source.DTO.SecurityScanResult;
import resumate.source.Model.AiServiceException;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Các file trong test/resources/ml là phản hồi thật, do ml/tests/test_api_v2_contract.py ghi ra và luôn đối chiếu lại.
 * Nhờ vậy đổi API ở một bên mà quên bên kia thì có test báo lỗi.
 */
class MlClientTest {

    private static final JobIndexDocument JOB = new JobIndexDocument("7", "Backend", "Công ty Mẫu", "Hà Nội", "SENIOR", "vi", null, null,
            "Mô tả", List.of(new JobIndexDocument.Requirement("MUST", "Java")), "platform", true, null, "2026-12-24T00:00:00Z");

    private final MutableClock clock = new MutableClock();
    private MlTestSupport ml;

    @BeforeEach
    void setUp() {
        ml = MlTestSupport.create(clock);
    }

    // ===================== Phản hồi thật =====================

    @Test
    void recommendationsArriveWithTheirExplanation() throws IOException {
        answer("/v2/jobs/recommend", "jobs_recommend");

        JobRecommendResponse response = ml.client.recommend("CV", "vi", 5);
        JobHitView first = response.getJobs().getFirst();
        MatchView match = MatchView.of(first.getExplanation());

        assertThat(response.getJobs()).hasSize(response.getCount()).allMatch(job -> !job.getJobId().isBlank() && job.isActive());
        assertThat(first.getScore()).isBetween(0.5, 1.0);
        assertThat(first.getScores().getCoverage()).isPositive();
        assertThat(first.getExplanation().getGaps()).allMatch(gap -> gap.getCoverage() < 0.6);
        assertThat(match.requirements()).anyMatch(item -> !item.covered())
                .anyMatch(item -> item.covered() && "Xây dựng REST API bằng Java và Spring Boot".equals(item.quote()));
        assertThat(response.getJobs()).anyMatch(job -> !MatchView.of(job.getExplanation()).suggestions().isEmpty());
        assertThat(response.getSecurity().getInjectionFlags()).isEmpty();
        assertThat(response.getTimingMs().getRetrieve()).isNotNull();
    }

    @Test
    void searchResultsKeepTheirOrder() throws IOException {
        answer("/v2/jobs/search", "jobs_search");

        List<JobHitView> jobs = ml.client.search("java", JobSearchFilter.none(), 3).getJobs();

        assertThat(jobs).isNotEmpty().extracting(JobHitView::getScore).isSortedAccordingTo((a, b) -> Double.compare(b, a));
    }

    @Test
    void applicantsWhoAddressTheAiOrCopyThePostingAreReported() throws IOException {
        answer("/v2/candidates/rank", "candidates_rank");

        RankedCandidatesResponse response = ml.client.rank(JOB, Map.of("1", "CV", "2", "CV"));

        assertThat(response.candidates()).extracting(RankedCandidatesResponse.Item::candidateId).containsExactly("1", "2");
        assertThat(response.candidates().getFirst().warnings()).isEmpty();
        assertThat(response.candidates().getLast().warnings()).hasSize(2);
        assertThat(MatchView.of(response.candidates().getFirst().explanation()).requirements())
                .filteredOn(item -> item.text().equals("Từ 5 năm kinh nghiệm Java")).singleElement()
                .satisfies(item -> assertThat(item.covered()).isFalse())
                .satisfies(item -> assertThat(item.quote()).contains("bằng Java"))
                .satisfies(item -> assertThat(item.notes()).containsExactly("CV cho thấy tổng cộng khoảng 3 năm kinh nghiệm"));
        assertThat(MatchView.of(response.candidates().getFirst().explanation()).level()).as("3 năm kinh nghiệm cho tin Senior là gần đủ").isNull();
        assertThat(MatchView.of(response.candidates().getLast().explanation()).level()).isEqualTo(new MatchView.Level("Senior", 1, 15));
    }

    @Test
    void scanHidesPeopleAndFlagsInstructions() throws IOException {
        answer("/v2/security/scan", "security_scan");

        SecurityScanResult result = ml.client.scan("CV", "CV");

        assertThat(result.scrubbedText()).contains("[NAME_1]", "[EMAIL_1]").doesNotContain("an@mail.com");
        assertThat(result.counts()).containsEntry("EMAIL", 1);
        assertThat(result.injectionFlagged()).isTrue();
        assertThat(result.injectionFlags()).isNotEmpty();
    }

    @Test
    void statsAndGeneratedContentAreRead() throws IOException {
        answer("/v2/index/stats", "index_stats");
        answer("/v2/generate", "generate");

        MlIndexStats stats = ml.client.stats();
        JdStructure structure = MlTestSupport.MAPPER.treeToValue(ml.client.generate(null, List.of(), "jd_structure"), JdStructure.class);

        assertThat(stats.total()).isPositive();
        assertThat(stats.checksum()).hasSize(16);
        assertThat(stats.pipelineVersion()).isNotBlank();
        assertThat(structure.requirements()).isNotEmpty();
    }

    // ===================== Lỗi =====================

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "401; tạm thời không khả dụng", "429; đang quá tải", "500; tạm thời không khả dụng", "503; tạm thời không khả dụng",
            "413; quá dài", "422; chỉ dẫn dành cho AI"})
    void errorsBecomeSentencesPeopleUnderstand(int status, String message) {
        ml.server.expect(anything()).andRespond(withStatus(HttpStatus.valueOf(status)));

        assertThatThrownBy(() -> ml.client.scan("CV", "CV"))
                // 4xx là do nội dung người dùng gửi nên trang web hiện lại form.
                .isInstanceOf(status == 413 || status == 422 ? IllegalArgumentException.class : AiServiceException.class)
                .hasMessageContaining(message);
    }

    @Test
    void afterThreeFailuresPagesNoLongerWaitUntilTheServiceIsBack() throws IOException {
        ml.server.expect(ExpectedCount.times(3), anything()).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        ml.server.expect(ExpectedCount.twice(), requestTo("http://ml.test/v2/index/stats")).andRespond(withSuccess(example("index_stats"), MediaType.APPLICATION_JSON));

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(ml.client::stats).isInstanceOf(AiServiceException.class);
        }

        clock.now = clock.now.plus(Duration.ofSeconds(31));
        assertThat(ml.client.stats().total()).isPositive();
        assertThat(ml.client.stats().total()).isPositive();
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
