package resumate.source.Controller;

import resumate.source.Service.SettingsService;
import resumate.source.Service.AuditService;
import resumate.source.Service.ProfileService;
import resumate.source.Service.AccountService;
import resumate.source.Service.GoogleAccountService;
import resumate.source.Service.HistoryService;
import org.springframework.context.annotation.Import;
import resumate.source.Configuration.LoginSuccessHandler;
import resumate.source.Configuration.SecurityConfiguration;
import resumate.source.Model.AiServiceException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import resumate.source.DTO.InterviewProgress;
import resumate.source.DTO.LiveMessageResponse;
import resumate.source.DTO.LiveTokenResponse;
import resumate.source.Model.InterviewNotFoundException;
import resumate.source.Model.InterviewSession;
import resumate.source.Service.LiveInterviewSessionService;
import resumate.source.Service.LiveInterviewTextService;
import resumate.source.Service.LiveTokenService;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(LiveInterviewApiController.class)
@Import({SecurityConfiguration.class, LoginSuccessHandler.class})
class LiveInterviewApiControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuditService auditService;
    @MockitoBean
    private HistoryService historyService;

    @MockitoBean
    private GoogleAccountService googleAccountService;

    @MockitoBean
    private AccountService accountService;

    @MockitoBean
    private ProfileService profileService;

    @MockitoBean
    private LiveInterviewSessionService sessionService;

    @MockitoBean
    private LiveTokenService tokenService;

    @MockitoBean
    private SettingsService settings;

    @MockitoBean
    private LiveInterviewTextService textService;

    private final InterviewSession session = InterviewSession.builder().id("abc").build();

    @Test
    void otherHttpSessionGets404Json() throws Exception {
        when(sessionService.getOwned(eq("abc"), any()))
                .thenThrow(new InterviewNotFoundException());

        mockMvc.perform(post("/api/interview/live/abc/transcript")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"turns\":[]}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Không tìm thấy buổi phỏng vấn"));

        verify(sessionService, never()).syncTranscript(any(), any());
    }

    @Test
    void malformedJsonBecomes400() throws Exception {
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);

        mockMvc.perform(post("/api/interview/live/abc/transcript")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Dữ liệu gửi lên không hợp lệ"));
    }

    @Test
    void rejectedTranscriptBecomes409() throws Exception {
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);
        doThrow(new IllegalStateException("Báo cáo đã được tạo, không thể cập nhật transcript"))
                .when(sessionService).syncTranscript(eq(session), any());

        mockMvc.perform(post("/api/interview/live/abc/transcript")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"turns\":[{\"role\":\"CANDIDATE\",\"text\":\"hi\"}]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").exists());
    }

    @Test
    void tokenIsReturnedWithNoStoreHeader() throws Exception {
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);
        when(tokenService.mint(session)).thenReturn(LiveTokenResponse.builder()
                .token("auth_tokens/xyz")
                .model("gemini-3.8-live")
                .apiVersion("v1beta")
                .expiresAt(Instant.parse("2026-11-21T15:00:00Z"))
                .remainingMints(4)
                .build());

        mockMvc.perform(post("/api/interview/live/abc/token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.token").value("auth_tokens/xyz"))
                .andExpect(jsonPath("$.model").value("gemini-3.8-live"))
                .andExpect(jsonPath("$.expiresAt").value("2026-11-21T15:00:00Z"));
    }

    @Test
    void tokenForAnotherHttpSessionIs404() throws Exception {
        when(sessionService.getOwned(eq("abc"), any())).thenThrow(new InterviewNotFoundException());

        mockMvc.perform(post("/api/interview/live/abc/token"))
                .andExpect(status().isNotFound());

        verify(tokenService, never()).mint(any());
    }

    @Test
    void tokenLimitBecomes409() throws Exception {
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);
        when(tokenService.mint(session))
                .thenThrow(new IllegalStateException("Đã vượt quá số lần kết nối cho phép."));

        mockMvc.perform(post("/api/interview/live/abc/token"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Đã vượt quá số lần kết nối cho phép."));
    }

    @Test
    void messageReturnsReplyAndProgress() throws Exception {
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);
        when(textService.reply(session, "Em làm ShopX", null)).thenReturn(LiveMessageResponse.builder()
                .reply("Câu tiếp theo...")
                .progress(new InterviewProgress(2, 5, "q2"))
                .remainingSeconds(120)
                .build());

        mockMvc.perform(post("/api/interview/live/abc/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Em làm ShopX\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("Câu tiếp theo..."))
                .andExpect(jsonPath("$.progress.current").value(2))
                .andExpect(jsonPath("$.ended").value(false));
    }

    @Test
    void finishReturns204() throws Exception {
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);

        mockMvc.perform(post("/api/interview/live/abc/finish"))
                .andExpect(status().isNoContent());

        verify(sessionService).finish(session);
    }

    @Test
    void temporaryAiFailureBecomes503SoTheClientCanRetry() throws Exception {
        when(sessionService.getOwned(eq("abc"), any())).thenReturn(session);
        when(tokenService.mint(session)).thenThrow(new AiServiceException("Dịch vụ AI đang quá tải."));

        mockMvc.perform(post("/api/interview/live/abc/token"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("Dịch vụ AI đang quá tải."));
    }
}
