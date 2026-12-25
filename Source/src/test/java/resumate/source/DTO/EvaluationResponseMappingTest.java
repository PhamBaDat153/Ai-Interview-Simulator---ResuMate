package resumate.source.DTO;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class EvaluationResponseMappingTest {

    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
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
