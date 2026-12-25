package resumate.source.DTO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MatchViewTest {

    private static final TextSpanView WORD = TextSpanView.builder().text("Java").build();
    private static final TextSpanView SENTENCE = TextSpanView.builder().text("Xây dựng REST API bằng Java cho 200 cửa hàng").build();

    private static MatchView.Requirement row(double coverage, TextSpanView sentence, RequirementCoverage.Years years) {
        RequirementCoverage item = RequirementCoverage.builder().kind("MUST").coverage(coverage).bestCvSpan(WORD).sentence(sentence).years(years)
                .requirement(TextSpanView.builder().text("Từ 2 năm kinh nghiệm Java").build()).build();
        return MatchView.of(ExplanationView.builder().coverage(List.of(item)).build()).requirements().getFirst();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            4.2 | 1.0   | true  | CV cho thấy tổng cộng khoảng 4 năm kinh nghiệm
            1.8 | 0.95  | true  | CV cho thấy tổng cộng khoảng 2 năm kinh nghiệm
            1.2 | 0.8   | false | CV cho thấy tổng cộng khoảng 1 năm kinh nghiệm
            0   | 0.5   | false | CV chưa cho thấy kinh nghiệm làm việc
            -   | 1.0   | true  | Chưa đọc được số năm kinh nghiệm trong CV
            """)
    void aSkillWithoutEnoughYearsIsQuotedButNotCounted(Double shown, double factor, boolean covered, String note) {
        MatchView.Requirement row = row(0.9 * factor, null, new RequirementCoverage.Years(2, shown, factor));

        assertThat(row.covered()).isEqualTo(covered);
        assertThat(row.notes()).containsExactly(note);
        assertThat(row.quote()).isEqualTo("Java");
    }

    @Test
    void theSentenceIsQuotedInsteadOfAWordFromAList() {
        assertThat(row(0.9, SENTENCE, null).quote()).isEqualTo(SENTENCE.getText());
        assertThat(row(0.3, SENTENCE, new RequirementCoverage.Years(2, 4.0, 1.0))).isEqualTo(
                new MatchView.Requirement("Từ 2 năm kinh nghiệm Java", true, 30, false, null, List.of("Chưa thấy trong CV")));
    }
}
