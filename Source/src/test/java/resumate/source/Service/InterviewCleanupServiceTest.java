package resumate.source.Service;

import org.junit.jupiter.api.Test;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStatus;
import resumate.source.Repository.InterviewSessionRepository;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class InterviewCleanupServiceTest {

    private final InterviewSessionRepository repository = new InterviewSessionRepository();
    private final HistoryService historyService = mock(HistoryService.class);
    private final InterviewCleanupService cleanup = new InterviewCleanupService(repository,
            new LiveInterviewSessionService(repository, historyService, mock(LiveInterviewTextService.class),
                    mock(InterviewStatService.class)),
            Duration.ofHours(24));

    private InterviewSession session(String id, Duration age) {
        InterviewSession session = LiveInterviewTestData.sampleSession();
        session.setId(id);
        session.setCreatedAt(Instant.now().minus(age));
        return repository.save(session);
    }

    @Test
    void removesOldInterviewsAndKeepsRecentOnes() {
        session("old", Duration.ofHours(25));
        session("recent", Duration.ofHours(23));

        cleanup.cleanUp();

        assertThat(repository.findAll()).extracting(InterviewSession::getId).containsExactly("recent");
    }

    @Test
    void abandonedInterviewIsSavedBeforeRemoval() {
        InterviewSession abandoned = session("abandoned", Duration.ofHours(25));
        abandoned.setStatus(InterviewStatus.IN_PROGRESS);
        abandoned.setStartedAt(Instant.now().minus(Duration.ofHours(25)));

        cleanup.cleanUp();

        verify(historyService).saveInterview(abandoned);
        assertThat(abandoned.getStatus()).isEqualTo(InterviewStatus.COMPLETED);
        assertThat(repository.findAll()).isEmpty();
    }

    @Test
    void runningInterviewIsNeverRemoved() {
        InterviewSession running = session("running", Duration.ofHours(25));
        running.setStatus(InterviewStatus.IN_PROGRESS);
        running.setStartedAt(Instant.now().minusSeconds(60));

        cleanup.cleanUp();

        assertThat(repository.findAll()).containsExactly(running);
    }
}
