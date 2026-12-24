package resumate.source.Service;

import org.junit.jupiter.api.Test;
import resumate.source.Model.PlannedQuestion;
import resumate.source.Model.TranscriptTurn;
import resumate.source.Model.TurnRole;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QuestionTrackerTest {

    private final List<PlannedQuestion> questions = List.of(
            LiveInterviewTestData.question("q1", "Hãy kể về phần khó nhất khi bạn xây dựng API đặt lịch khám và cách bạn giải quyết."),
            LiveInterviewTestData.question("q2", "Bạn đã tối ưu truy vấn MySQL chậm như thế nào? Kết quả đo được ra sao?"),
            LiveInterviewTestData.question("q3", "Khi nào bạn chọn dùng transaction, và mức cô lập nào phù hợp với bài toán đặt lịch?"),
            LiveInterviewTestData.question("q4", "Kể về một lần bạn bất đồng với đồng đội về giải pháp kỹ thuật."));

    @Test
    void nothingIsAskedBeforeTheInterviewerSpeaks() {
        assertThat(index(-1)).isEqualTo(-1);
        assertThat(index(-1, candidate("Alo, có ai không ạ?"))).isEqualTo(-1);
    }

    @Test
    void greetingStartsTheFirstQuestion() {
        assertThat(index(-1, interviewer("Chào bạn, mời bạn giới thiệu đôi chút về bản thân."))).isZero();
    }

    @Test
    void rephrasedQuestionMovesProgressForward() {
        assertThat(index(0, interviewer("Cảm ơn bạn. Với MySQL, có truy vấn nào từng chạy chậm mà bạn đã tối ưu không?")))
                .isEqualTo(1);
    }

    @Test
    void followUpKeepsTheCurrentQuestion() {
        assertThat(index(0, interviewer("Nếu hai bệnh nhân cùng đặt một khung giờ thì API đặt lịch của bạn xử lý ra sao?")))
                .isZero();
    }

    @Test
    void progressNeverGoesBack() {
        assertThat(index(2, interviewer("Quay lại một chút, bạn đã tối ưu truy vấn MySQL chậm như thế nào?")))
                .isEqualTo(2);
    }

    @Test
    void candidateWordsAreIgnored() {
        assertThat(index(0, candidate("Em từng bất đồng với đồng đội về giải pháp kỹ thuật."))).isZero();
    }

    @Test
    void wholeInterviewIsFollowedFromTheTranscriptAlone() {
        assertThat(index(-1,
                interviewer("Chào bạn. Phần khó nhất khi xây dựng API đặt lịch khám là gì?"),
                candidate("Dạ là trùng lịch."),
                interviewer("Bạn đã tối ưu truy vấn MySQL chậm như thế nào?"),
                candidate("Em thêm index."),
                interviewer("Khi nào bạn dùng transaction, và chọn mức cô lập nào?"))).isEqualTo(2);
    }

    private int index(int known, TranscriptTurn... turns) {
        return QuestionTracker.currentIndex(questions, List.of(turns), known);
    }

    private TranscriptTurn interviewer(String text) {
        return new TranscriptTurn(TurnRole.INTERVIEWER, text, null);
    }

    private TranscriptTurn candidate(String text) {
        return new TranscriptTurn(TurnRole.CANDIDATE, text, null);
    }
}
