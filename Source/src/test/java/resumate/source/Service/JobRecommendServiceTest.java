package resumate.source.Service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.MediaType;
import resumate.source.DTO.JobCard;
import resumate.source.DTO.JobSearchFilter;
import resumate.source.DTO.JobSearchResult;
import resumate.source.DTO.MatchView;
import resumate.source.DTO.RecommendedJob;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.JobPosting;
import resumate.source.Repository.JobPostingRepository;
import resumate.source.Service.ml.MlTestSupport;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class JobRecommendServiceTest {

    private final JobPostingRepository jobs = mock(JobPostingRepository.class);
    private MlTestSupport ml;
    private JobRecommendService service;

    @BeforeEach
    void setUp() {
        ml = MlTestSupport.create();
        service = new JobRecommendService(new DocumentInputService(), new JobBrowseService(jobs, ml.client), ml.client);
    }

    @Test
    void keepsTheMlOrderButOnlyShowsJobsThatAreStillOpen() {
        JobPosting closed = JobTestData.job(1L, "Đã đóng");
        closed.setExpiresAt(Instant.now().minus(Duration.ofDays(1)));
        when(jobs.findAllById(any())).thenReturn(List.of(closed, JobTestData.job(3L, "Java"), JobTestData.job(2L, "Go")));
        ml.server.expect(requestTo("http://ml.test/v2/jobs/recommend"))
                .andExpect(jsonPath("$.language").value("vi"))
                .andExpect(jsonPath("$.scrub_pii").value(true))
                .andExpect(jsonPath("$.only_active").value(true))
                .andRespond(withSuccess("""
                        {"pipeline_version":"A4", "security":{"pii_scrubbed":true,"injection_flags":[]}, "jobs":[
                          {"job_id":"2","score":0.81,"explanation":{
                            "coverage":[
                              {"kind":"NICE","requirement":{"text":"Docker"},"coverage":0.9,"best_cv_span":{"text":"dùng Docker"}},
                              {"kind":"MUST","requirement":{"text":"Java, Kotlin"},"coverage":0.5,"best_cv_span":{"text":"Java"},"missing":["Kotlin"]},
                              {"kind":"MUST","requirement":{"text":"Go"},"coverage":0.2,"best_cv_span":{"text":"Java"}}],
                            "counterfactuals":[
                              {"add":["Go"],"score_before":0.81,"score_after":0.9},
                              {"add":["Rust"],"score_before":0.81,"score_after":0.8}]}},
                          {"job_id":"1","score":0.8},
                          {"job_id":"seed-lạ","score":0.79},
                          {"job_id":"3","score":0.7},
                          {"job_id":"2","score":0.6}]}
                        """, MediaType.APPLICATION_JSON));

        RecommendedJob.Result result = service.recommend("Lập trình viên với kinh nghiệm phát triển phần mềm", null);

        assertThat(result.jobs()).extracting(job -> job.card().title()).containsExactly("Go", "Java");
        assertThat(result.piiScrubbed()).isTrue();
        assertThat(result.injectionFlagged()).isFalse();

        RecommendedJob first = result.jobs().getFirst();
        assertThat(first.score()).isEqualTo(81);
        // Yêu cầu bắt buộc còn thiếu đứng đầu và không kèm trích dẫn.
        assertThat(first.match().requirements()).containsExactly(
                new MatchView.Requirement("Go", true, 20, false, null, List.of("Chưa thấy trong CV")),
                new MatchView.Requirement("Java, Kotlin", true, 50, false, null, List.of("Chưa thấy trong CV: Kotlin")),
                new MatchView.Requirement("Docker", false, 90, true, "dùng Docker", List.of()));
        assertThat(first.match().suggestions()).containsExactly(new MatchView.Suggestion("Go", 81, 90));
    }

    @Test
    void mlFailureBecomesAFriendlyError() {
        ml.server.expect(requestTo("http://ml.test/v2/jobs/recommend")).andRespond(withServerError());

        assertThatThrownBy(() -> service.recommend("Java developer", null))
                .isInstanceOf(AiServiceException.class)
                .hasMessageContaining("tạm thời không khả dụng");
    }

    @Test
    void nothingFoundInAHalfBuiltIndexIsNotReportedAsNoSuitableJobs() {
        when(jobs.countActive(any())).thenReturn(2155L);
        nothingFound("/v2/jobs/recommend", 0);

        assertThatThrownBy(() -> service.recommend("Nhân viên kế toán", null))
                .isInstanceOf(AiServiceException.class)
                .hasMessageContaining("đang chuẩn bị lại");
    }

    @Test
    void nothingFoundInACompleteIndexIsAnEmptyResult() {
        when(jobs.countActive(any())).thenReturn(2155L);
        nothingFound("/v2/jobs/recommend", 2155);

        assertThat(service.recommend("Nhân viên kế toán", null).jobs()).isEmpty();
    }

    @Test
    void searchingAHalfBuiltIndexShowsTheNewestJobsInstead() {
        when(jobs.countActive(any())).thenReturn(2155L);
        when(jobs.browse(any(), any(), any(), any(), any())).thenReturn(new PageImpl<>(List.of(JobTestData.job(3L, "Java"))));
        nothingFound("/v2/jobs/search", 0);

        JobSearchResult result = new JobBrowseService(jobs, ml.client).search("kế toán", new JobSearchFilter(null, null, null), 0);

        assertThat(result.aiUnavailable()).isTrue();
        assertThat(result.jobs()).extracting(JobCard::title).containsExactly("Java");
    }

    private void nothingFound(String path, int indexed) {
        ml.server.expect(requestTo("http://ml.test" + path))
                .andRespond(withSuccess("{\"jobs\":[]}", MediaType.APPLICATION_JSON));
        ml.server.expect(requestTo("http://ml.test/v2/index/stats"))
                .andRespond(withSuccess("{\"count_total\":" + indexed + "}", MediaType.APPLICATION_JSON));
    }

    @Test
    void missingCvFails() {
        assertThatThrownBy(() -> service.recommend(" ", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CV");
    }
}
