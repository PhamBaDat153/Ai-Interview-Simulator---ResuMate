package resumate.source.Service;

import resumate.source.Model.InterviewOwner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import resumate.source.DTO.CreateInterviewSessionRequest;
import resumate.source.Model.InterviewPlan;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStatus;
import resumate.source.Model.InterviewStyle;
import resumate.source.Service.llm.LlmProvider;
import resumate.source.Model.PlannedQuestion;
import resumate.source.Repository.InterviewSessionRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LiveInterviewSetupServiceTest {

    private static final InterviewOwner GUEST = new InterviewOwner("s", null);

    private InterviewPlanService planService;
    private InterviewSessionRepository repository;
    private LlmProvider llmProvider;
    private SettingsService settings;
    private LiveInterviewSetupService service;

    @BeforeEach
    void setUp() {
        settings = mock(SettingsService.class);
        when(settings.isVoiceEnabled()).thenReturn(true);
        when(settings.isCoachingEnabled()).thenReturn(true);
        planService = mock(InterviewPlanService.class);
        repository = new InterviewSessionRepository();
        llmProvider = mock(LlmProvider.class);
        service = new LiveInterviewSetupService(new DocumentInputService(),
                new InterviewConfigMapper(), planService, repository, llmProvider, mock(PracticeService.class),
                mock(InterviewStatService.class), settings);
    }

    @Test
    void createStoresSessionOwnedByHttpSession() {
        InterviewPlan plan = InterviewPlan.builder()
                .position("Dev")
                .questions(List.of(PlannedQuestion.builder().id("q1").question("Q1").build()))
                .build();
        when(planService.generate(eq("CV text"), eq("JD text"), any())).thenReturn(plan);

        CreateInterviewSessionRequest form = CreateInterviewSessionRequest.withDefaults();
        form.setCvText("  CV text  ");
        form.setJdText("JD text");

        InterviewSession session = service.create(form, new InterviewOwner("http-session-1", null));

        assertThat(session.getStatus()).isEqualTo(InterviewStatus.CREATED);
        assertThat(session.getPlan()).isSameAs(plan);
        assertThat(session.getTranscript()).isEmpty();
        assertThat(repository.findOwned(session.getId(), new InterviewOwner("http-session-1", null))).isPresent();
        assertThat(repository.findOwned(session.getId(), GUEST)).isEmpty();
    }

    @Test
    void contactDetailsReachNeitherTheAiNorTheStoredSession() {
        when(planService.generate(any(), any(), any())).thenReturn(InterviewPlan.builder().questions(List.of()).build());
        CreateInterviewSessionRequest form = CreateInterviewSessionRequest.withDefaults();
        form.setCvText("An, an@mail.com, 0912345678");
        form.setJdText("Liên hệ hr@congty.vn");

        InterviewSession session = service.create(form, GUEST);

        verify(planService).generate(eq("An, [EMAIL_1], [PHONE_1]"), eq("Liên hệ [EMAIL_1]"), any());
        assertThat(session.getCvText()).isEqualTo("An, [EMAIL_1], [PHONE_1]");
        assertThat(form.getCvText()).as("form trả lại cho người dùng khi có lỗi").isEqualTo("An, an@mail.com, 0912345678");
    }

    @Test
    void coachingIsRejectedWhenTheModelCannotCoach() {
        CreateInterviewSessionRequest form = CreateInterviewSessionRequest.withDefaults();
        form.setStyle(InterviewStyle.COACHING);
        form.setCvText("CV");
        form.setJdText("JD");

        assertThatThrownBy(() -> service.create(form, GUEST))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("chưa hỗ trợ luyện tập");
        verifyNoInteractions(planService);
    }

    @Test
    void tooLongCvIsRejectedBeforeCallingAi() {
        CreateInterviewSessionRequest form = CreateInterviewSessionRequest.withDefaults();
        form.setCvText("a".repeat(LiveInterviewSetupService.MAX_DOCUMENT_CHARS + 1));
        form.setJdText("JD");

        assertThatThrownBy(() -> service.create(form, GUEST))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CV quá dài");
        verifyNoInteractions(planService);
    }

    @Test
    void invalidConfigIsRejectedBeforeReadingDocuments() {
        CreateInterviewSessionRequest form = CreateInterviewSessionRequest.withDefaults();
        form.setQuestionCount(2);

        assertThatThrownBy(() -> service.create(form, GUEST))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Số câu hỏi phải từ 3 đến 10");
        verifyNoInteractions(planService);
    }

    @Test
    void windowsLineBreaksDoNotCountTowardsTheLimit() {
        when(planService.generate(any(), any(), any())).thenReturn(InterviewPlan.builder()
                .questions(List.of()).build());
        CreateInterviewSessionRequest form = CreateInterviewSessionRequest.withDefaults();
        // 19.999 ký tự theo bộ đếm trên trình duyệt, nhưng 20.498 ký tự khi gửi dạng CRLF.
        form.setCvText(("x".repeat(39) + "\r\n").repeat(500));
        form.setJdText("JD");

        assertThat(service.create(form, GUEST).getCvText()).hasSize(19_999).doesNotContain("\r");
    }
}
