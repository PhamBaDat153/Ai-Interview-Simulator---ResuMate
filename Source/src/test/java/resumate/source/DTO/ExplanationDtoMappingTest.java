package resumate.source.DTO;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class ExplanationDtoMappingTest {

    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    @Test
    void fullExplanationMapsSnakeCaseFields() throws Exception {
        String json = """
                {
                  "job_id": "tinix-01234",
                  "title": "Platform Engineer",
                  "company": "Tinix",
                  "is_active": true,
                  "score": 0.73,
                  "scores": {
                    "final": 0.73,
                    "dense": 0.61,
                    "sparse": 0.12,
                    "coverage": 0.68,
                    "cross_encoder": 0.81
                  },
                  "explanation": {
                    "coverage": [{
                      "requirement": { "text": "3+ năm Kubernetes", "start": 412, "end": 430 },
                      "best_cv_span": { "text": "Vận hành cụm K8s 20 node", "start": 1033, "end": 1056 },
                      "coverage": 0.82,
                      "contribution": 0.094
                    }],
                    "gaps": [{
                      "requirement": { "text": "Terraform", "start": 455, "end": 464 },
                      "coverage": 0.21
                    }],
                    "counterfactuals": [{
                      "add": ["Terraform"],
                      "hypothetical_text": "...",
                      "score_before": 0.58,
                      "score_after": 0.73,
                      "threshold": 0.70,
                      "crosses_threshold": true
                    }],
                    "token_attribution": null,
                    "method": { "coverage": "maxsim-jd2cv", "attribution": "layer-ig" },
                    "future_field": "ignored"
                  }
                }
                """;

        JobHitView hit = mapper.readValue(json, JobHitView.class);

        assertThat(hit.getJobId()).isEqualTo("tinix-01234");
        assertThat(hit.isActive()).isTrue();
        assertThat(hit.getScores().getFinalScore()).isEqualTo(0.73);
        assertThat(hit.getScores().getCrossEncoder()).isEqualTo(0.81);
        assertThat(hit.getExplanation().getCoverage()).hasSize(1);
        assertThat(hit.getExplanation().getCoverage().getFirst().getBestCvSpan().getStart()).isEqualTo(1033);
        assertThat(hit.getExplanation().getGaps().getFirst().getCoverage()).isEqualTo(0.21);
        assertThat(hit.getExplanation().getCounterfactuals().getFirst().getCrossesThreshold()).isTrue();
        assertThat(hit.getExplanation().getMethod()).containsEntry("coverage", "maxsim-jd2cv");
    }

    @Test
    void missingExplanationDoesNotFail() throws Exception {
        String json = """
                {
                  "job_id": "stub-1",
                  "title": "Backend",
                  "is_active": true,
                  "score": 12.5,
                  "reasons": ["keyword"]
                }
                """;

        JobHitView hit = mapper.readValue(json, JobHitView.class);

        assertThat(hit.getExplanation()).isNull();
        assertThat(hit.getScores()).isNull();
        assertThat(hit.getScore()).isEqualTo(12.5);
    }

    @Test
    void jobRecommendResponseMapsOptionalV2Envelope() throws Exception {
        String json = """
                {
                  "provider": "bge-m3+reranker-v2-m3",
                  "pipeline_version": "A4@abc",
                  "count": 1,
                  "jobs": [],
                  "security": { "pii_scrubbed": true, "injection_flags": [] },
                  "timing_ms": { "retrieve": 120, "rerank": 340, "explain": 900 }
                }
                """;

        JobRecommendResponse response = mapper.readValue(json, JobRecommendResponse.class);

        assertThat(response.getPipelineVersion()).isEqualTo("A4@abc");
        assertThat(response.getSecurity().getPiiScrubbed()).isTrue();
        assertThat(response.getTimingMs().getExplain()).isEqualTo(900.0);
    }

    @Test
    void evaluationResponseToleratesEvidenceSpansAndUnknownKeys() throws Exception {
        String json = """
                {
                  "evaluationScore": 88,
                  "summary": "Good fit",
                  "strengths": ["Java"],
                  "weaknesses": ["K8s"],
                  "improvements": ["Add K8s projects"],
                  "evidence_spans": [{
                    "source": "CV",
                    "start": 120,
                    "end": 168,
                    "text": "Spring Boot 3 years",
                    "supports": "strengths[0]",
                    "verified": true
                  }],
                  "grounding": { "verified": 1, "total": 1 },
                  "extra_model_field": true
                }
                """;

        assertThatCode(() -> mapper.readValue(json, EvaluationResponse.class))
                .doesNotThrowAnyException();

        EvaluationResponse eval = mapper.readValue(json, EvaluationResponse.class);
        assertThat(eval.getEvaluationScore()).isEqualTo(88);
        assertThat(eval.getEvidenceSpans()).hasSize(1);
        assertThat(eval.getEvidenceSpans().getFirst().getStart()).isEqualTo(120);
        assertThat(eval.getGrounding().getVerified()).isEqualTo(1);
    }

    @Test
    void evaluationWithoutEvidenceStillWorks() throws Exception {
        String json = """
                {
                  "evaluationScore": 70,
                  "summary": "ok",
                  "strengths": [],
                  "weaknesses": [],
                  "improvements": []
                }
                """;

        EvaluationResponse eval = mapper.readValue(json, EvaluationResponse.class);
        assertThat(eval.getEvidenceSpans()).isNull();
        assertThat(eval.getGrounding()).isNull();
    }
}
