package resumate.source.Controller;

import resumate.source.Configuration.Audited;
import resumate.source.Model.AuditAction;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import resumate.source.DTO.InterviewProgress;
import resumate.source.DTO.LiveMessageRequest;
import resumate.source.DTO.LiveMessageResponse;
import resumate.source.DTO.LiveRoomState;
import resumate.source.DTO.LiveTokenResponse;
import resumate.source.DTO.TranscriptSyncRequest;
import resumate.source.Model.InterviewOwner;
import resumate.source.Model.InterviewSession;
import resumate.source.Service.LiveInterviewSessionService;
import resumate.source.Service.LiveInterviewTextService;
import resumate.source.Service.LiveTokenService;

/**
 * API JSON cho phòng phỏng vấn. Mọi endpoint chỉ dành cho HttpSession đã tạo buổi phỏng vấn.
 */
@RestController
@RequestMapping("/api/interview/live/{id}")
public class LiveInterviewApiController {

    private final LiveInterviewSessionService sessionService;
    private final LiveTokenService tokenService;
    private final LiveInterviewTextService textService;

    public LiveInterviewApiController(LiveInterviewSessionService sessionService,
                                      LiveTokenService tokenService,
                                      LiveInterviewTextService textService) {
        this.sessionService = sessionService;
        this.textService = textService;
        this.tokenService = tokenService;
    }

    /**
     * Cấp ephemeral token (khóa API thật không bao giờ gửi tới trình duyệt).
     */
    @PostMapping("/token")
    public ResponseEntity<LiveTokenResponse> token(@PathVariable String id, HttpSession httpSession) {
        InterviewSession session = sessionService.getOwned(id, InterviewOwner.current(httpSession));

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(tokenService.mint(session));
    }

    /**
     * Vào phòng (hoặc tải lại trang): trả về transcript, tiến độ và thời gian còn lại.
     */
    @Audited(AuditAction.ENTER_INTERVIEW)
    @PostMapping("/start")
    public LiveRoomState start(@PathVariable String id, HttpSession httpSession) {
        InterviewSession session = sessionService.getOwned(id, InterviewOwner.current(httpSession));
        return sessionService.start(session);
    }

    /**
     * Chế độ nhắn tin: ứng viên gửi câu trả lời, nhận lời người phỏng vấn.
     */
    @PostMapping("/messages")
    public LiveMessageResponse sendMessage(@PathVariable String id,
                                           @RequestBody LiveMessageRequest request,
                                           HttpSession httpSession) {
        InterviewSession session = sessionService.getOwned(id, InterviewOwner.current(httpSession));
        return textService.reply(session, request.getText(), request.getAction());
    }

    /**
     * Trình duyệt gửi transcript sau mỗi lượt nói, định kỳ và khi kết thúc; nhận lại tiến độ câu hỏi.
     */
    @PostMapping("/transcript")
    public InterviewProgress syncTranscript(@PathVariable String id,
                                            @RequestBody TranscriptSyncRequest request,
                                            HttpSession httpSession) {
        InterviewSession session = sessionService.getOwned(id, InterviewOwner.current(httpSession));
        return sessionService.syncTranscript(session, request);
    }

    @Audited(AuditAction.FINISH_INTERVIEW)
    @PostMapping("/finish")
    public ResponseEntity<Void> finish(@PathVariable String id, HttpSession httpSession) {
        InterviewSession session = sessionService.getOwned(id, InterviewOwner.current(httpSession));
        sessionService.finish(session);
        return ResponseEntity.noContent().build();
    }
}
