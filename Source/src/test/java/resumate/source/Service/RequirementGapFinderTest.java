package resumate.source.Service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import resumate.source.DTO.CvMatchResponse;
import resumate.source.Model.AiServiceException;
import resumate.source.Service.ml.MlClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RequirementGapFinderTest {

    private final MlClient mlClient = mock(MlClient.class);
    private final RequirementGapFinder finder = new RequirementGapFinder(mlClient);

    private static CvMatchResponse.Requirement row(String kind, String text, double coverage) {
        return new CvMatchResponse.Requirement(kind, new CvMatchResponse.Text(text), coverage, null);
    }

    @Test
    void onlyRequiredSkillsWithoutEvidenceAreReportedWeakestFirst() {
        when(mlClient.match("CV", "Tuyển lập trình viên", "vi")).thenReturn(new CvMatchResponse(List.of(
                new CvMatchResponse.Candidate(new CvMatchResponse.Explanation(List.of(
                        row("MUST", "Java", 0.9), row("MUST", "Docker", 0.4), row("NICE", "Kafka", 0.1), row("MUST", "SQL", 0.2)))))));

        assertThat(finder.find("CV", "Tuyển lập trình viên")).containsExactly("SQL", "Docker");
    }

    @Test
    void thePlanIsStillMadeWhenTheMlServiceIsDown() {
        when(mlClient.match(anyString(), anyString(), anyString())).thenThrow(new AiServiceException(MlClient.UNAVAILABLE));

        assertThat(finder.find("CV", "JD")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"4.2, 1.0, true", "1.8, 0.95, true", "1.2, 0.8, false", "0, 0.5, false", "-, 1.0, true"})
    void aSkillWithoutEnoughYearsIsNotCounted(Double shown, double factor, boolean covered) {
        assertThat(new CvMatchResponse.Requirement("MUST", new CvMatchResponse.Text("Từ 2 năm Java"), 0.9 * factor,
                new CvMatchResponse.Years(2, shown, factor)).covered()).isEqualTo(covered);
    }

    @Test
    void theLanguageComesFromTheShareOfMarkedLetters() {
        assertThat(RequirementGapFinder.language("Xây dựng hệ thống thanh toán")).isEqualTo("vi");
        assertThat(RequirementGapFinder.language("Backend developer at Nguyễn Trãi university, building payment services")).isEqualTo("en");
    }
}
