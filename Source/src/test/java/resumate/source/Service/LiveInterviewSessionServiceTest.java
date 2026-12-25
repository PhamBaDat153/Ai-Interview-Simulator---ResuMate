package resumate.source.Service;

import java.util.Optional;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.InterviewMode;
import static org.mockito.Mockito.mock;
import resumate.source.Model.InterviewOwner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import resumate.source.DTO.InterviewProgress;
import resumate.source.DTO.LiveRoomState;
import resumate.source.DTO.TranscriptSyncRequest;
import resumate.source.Model.InterviewNotFoundException;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStatus;
import resumate.source.Model.TranscriptTurn;
import resumate.source.Model.TurnRole;
import resumate.source.Repository.InterviewSessionRepository;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LiveInterviewSessionServiceTest {

    private InterviewSessionRepository repository;
    private HistoryService historyService;
    private LiveInterviewTextService textService;
    private LiveInterviewSessionService service;
    private InterviewSession session;

    @BeforeEach
    void setUp() {
        repository = new InterviewSessionRepository();
        historyService = mock(HistoryService.class);
        textService = mock(LiveInterviewTextService.class);
        service = new LiveInterviewSessionService(repository, historyService, textService,
                mock(InterviewStatService.class));
        session = repository.save(LiveInterviewTestData.sampleSession());
    }

    @Test
    void getOwnedRejectsOtherHttpSessions() {
        assertThat(service.getOwned("session-1", new InterviewOwner("owner", null))).isSameAs(session);
        assertThatThrownBy(() -> service.getOwned("session-1", new InterviewOwner("intruder", 5L)))
                .isInstanceOf(InterviewNotFoundException.class);
    }

    @Test
    void startBeginsClockOnce() {
        LiveRoomState state = service.start(session);
        Instant startedAt = session.getStartedAt();

        assertThat(session.getStatus()).isEqualTo(InterviewStatus.IN_PROGRESS);
        assertThat(state.getRemainingSeconds()).isBetween(359L, 360L);
        assertThat(state.isEnded()).isFalse();

        service.start(session);
        assertThat(session.getStartedAt()).isEqualTo(startedAt);
    }

    @Test
    void onlyTextInterviewsAreGreetedByTheServer() {
        service.start(session);
        verify(textService, never()).greet(session);

        service.switchToText(session);
        service.start(session);

        verify(textService).greet(session);
        assertThat(session.getConfig().getMode()).isEqualTo(InterviewMode.TEXT);
        assertThatThrownBy(() -> service.syncTranscript(session,
                TranscriptSyncRequest.builder().turns(List.of()).build()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theClockOfATextInterviewWaitsForTheGreeting() {
        session.getConfig().setMode(InterviewMode.TEXT);
        doThrow(new AiServiceException("bận")).doNothing().when(textService).greet(session);

        assertThatThrownBy(() -> service.start(session)).isInstanceOf(AiServiceException.class);
        assertThat(session.getStartedAt()).isNull();

        service.start(session);
        assertThat(session.getStartedAt()).isNotNull();
        assertThat(session.getStatus()).isEqualTo(InterviewStatus.IN_PROGRESS);
    }

    @Test
    void finishedInterviewCannotSwitchToText() {
        service.finish(session);

        assertThatThrownBy(() -> service.switchToText(session)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void finishIsIdempotent() {
        service.finish(session);
        Instant endedAt = session.getEndedAt();
        service.finish(session);

        assertThat(session.getStatus()).isEqualTo(InterviewStatus.COMPLETED);
        assertThat(session.getEndedAt()).isEqualTo(endedAt);
    }

    @Test
    void voiceTranscriptReplacesStoredTurns() {

        service.syncTranscript(session, TranscriptSyncRequest.builder()
                .turns(List.of(
                        new TranscriptTurn(TurnRole.INTERVIEWER, "Xin chào", null),
                        new TranscriptTurn(TurnRole.CANDIDATE, "  ", null),
                        new TranscriptTurn(TurnRole.CANDIDATE, "Chào anh", Instant.now())))
                .currentQuestionId("q2")
                .build());

        assertThat(session.getTranscript()).hasSize(2);
        assertThat(session.getTranscript().get(0).getTimestamp()).isNotNull();
        assertThat(session.getCurrentQuestionId()).isEqualTo("q2");
    }

    @Test
    void progressFollowsTheConversationWhenTheAiForgetsToReportIt() {
        InterviewProgress progress = service.syncTranscript(session, TranscriptSyncRequest.builder()
                .turns(List.of(
                        new TranscriptTurn(TurnRole.INTERVIEWER, "Chào bạn, hãy kể về dự án Spring Boot gần nhất?", null),
                        new TranscriptTurn(TurnRole.CANDIDATE, "Em làm ShopX.", null),
                        new TranscriptTurn(TurnRole.INTERVIEWER, "Bạn tối ưu truy vấn SQL như thế nào?", null)))
                .build());

        assertThat(progress.getCurrent()).isEqualTo(2);
        assertThat(progress.getTotal()).isEqualTo(3);
        assertThat(session.getCurrentQuestionId()).isEqualTo("q2");
    }

    @Test
    void returningLateEndsInterviewAtItsDeadline() {
        Instant startedAt = Instant.now().minusSeconds(3600);
        session.setStartedAt(startedAt);
        session.setStatus(InterviewStatus.IN_PROGRESS);

        service.completeIfTimeUp(session);

        assertThat(session.getStatus()).isEqualTo(InterviewStatus.COMPLETED);
        assertThat(session.getEndedAt()).isEqualTo(startedAt.plusSeconds(360));
        verify(historyService).saveInterview(session);
    }

    @Test
    void runningInterviewIsNotCompletedEarly() {
        service.start(session);
        service.completeIfTimeUp(session);

        assertThat(session.getStatus()).isEqualTo(InterviewStatus.IN_PROGRESS);
        assertThat(session.getEndedAt()).isNull();
    }

    @Test
    void interviewOfAnAccountIsHiddenFromEveryoneElse() {
        session.setOwnerUserId(1L);

        assertThat(service.getOwned("session-1", new InterviewOwner("another-browser", 1L))).isSameAs(session);
        assertThatThrownBy(() -> service.getOwned("session-1", new InterviewOwner("owner", null)))
                .isInstanceOf(InterviewNotFoundException.class);
        assertThatThrownBy(() -> service.getOwned("session-1", new InterviewOwner("owner", 2L)))
                .isInstanceOf(InterviewNotFoundException.class);
    }

    @Test
    void missingInterviewIsRestoredFromHistory() {
        InterviewSession old = LiveInterviewTestData.sampleSession();
        when(historyService.restoreInterview("old", 1L)).thenReturn(Optional.of(old));

        assertThat(service.getOwned("old", new InterviewOwner("s", 1L))).isSameAs(old);
    }
}
