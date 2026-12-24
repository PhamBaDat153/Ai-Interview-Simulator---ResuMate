package resumate.source.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import resumate.source.DTO.CreateInterviewSessionRequest;
import resumate.source.DTO.EvaluationRequest;
import resumate.source.DTO.GeminiMessage;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewPlan;
import resumate.source.Model.InterviewSession;
import resumate.source.Model.InterviewStatus;
import resumate.source.Model.TranscriptTurn;
import resumate.source.Model.TurnRole;
import resumate.source.Service.llm.LlmProvider;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Xuất đúng những prompt mà website gửi cho AI, để dữ liệu huấn luyện và đánh giá mô hình local
 * không bao giờ lệch với lúc chạy thật. Cách dùng (xem ml/data/sft/README.md):
 *
 * <pre>
 * ./mvnw test -Dtest=PromptExportTest -Dprompts.in=../ml/data/sft/work/requests_start.jsonl -Dprompts.out=../ml/data/sft/work/prompts_start.jsonl
 * </pre>
 */
class PromptExportTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Các dấu ngăn cách mà ml/llm/prompts.py dựa vào để tìm CV, JD và transcript trong prompt.
     */
    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "cv_jd_eval; CV,JOB DESCRIPTION,END INPUT",
            "jd_structure; JOB DESCRIPTION,END INPUT",
            "interview_plan; CV,JOB DESCRIPTION,YÊU CẦU CV CHƯA THỂ HIỆN RÕ,END INPUT",
            "interview_turn; CV,JOB DESCRIPTION",
            "interview_report; CV,JOB DESCRIPTION,KẾ HOẠCH PHỎNG VẤN,TRANSCRIPT"
    })
    void promptsKeepTheMarkersTheModelServiceReliesOn(String task, String markers) throws IOException {
        JsonNode prompt = export(sample(task));
        String text = prompt.path("system").asText("") + prompt.path("messages");

        assertThat(prompt.path("task").asText()).isEqualTo(task);
        for (String marker : markers.split(",")) {
            assertThat(text).contains("==================== " + marker + " ====================");
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "prompts.in", matches = ".+")
    void exportFile() throws IOException {
        Path source = Path.of(System.getProperty("prompts.in"));
        Path target = Path.of(System.getProperty("prompts.out"));
        int count = 0;

        try (BufferedReader reader = Files.newBufferedReader(source);
             BufferedWriter writer = Files.newBufferedWriter(target)) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.isBlank()) {
                    writer.write(MAPPER.writeValueAsString(export(MAPPER.readTree(line))));
                    writer.write('\n');
                    count++;
                }
            }
        }

        System.out.println("Đã xuất " + count + " prompt vào " + target.toAbsolutePath());
    }

    // ===================== Chạy service thật, giữ lại prompt =====================

    private static ObjectNode export(JsonNode request) throws IOException {
        String task = request.path("task").asText();
        CapturingProvider provider = new CapturingProvider();
        String cv = request.path("cv_text").asText();
        String jd = request.path("jd_text").asText();

        try {
            switch (task) {
                case "cv_jd_eval" -> new EvaluateServiceImplement(provider, new DocumentInputService())
                        .evaluate(EvaluationRequest.builder().cvText(cv).jdText(jd).build());
                case "jd_structure" -> new JobStructureService(provider).structure(request.path("title").asText(null), jd);
                case "interview_plan" -> new InterviewPlanServiceImplement(provider, gaps(request))
                        .generate(cv, jd, session(request).getConfig());
                case "interview_turn" -> turn(provider, session(request));
                case "interview_report" -> report(provider, session(request));
                default -> throw new IllegalArgumentException("Tác vụ không có: " + task);
            }
        } catch (Captured captured) {
            ObjectNode result = MAPPER.createObjectNode();
            result.set("id", request.path("id"));
            result.put("task", task);
            result.put("system", captured.system);
            ArrayNode messages = result.putArray("messages");
            captured.contents.forEach(message -> messages.addObject()
                    .put("role", "model".equals(message.getRole()) ? "assistant" : "user")
                    .put("text", message.getText()));
            return result;
        }

        throw new IllegalStateException("Yêu cầu " + request.path("id") + " không gọi tới AI");
    }

    private static void turn(LlmProvider provider, InterviewSession session) {
        LiveInterviewTextService service = new LiveInterviewTextService(provider, new InterviewPromptBuilder(), mock(HistoryService.class));
        session.setStatus(InterviewStatus.IN_PROGRESS);

        if (session.getTranscript().isEmpty()) {
            service.greet(session);
            return;
        }

        TranscriptTurn last = session.getTranscript().removeLast();
        assertThat(last.getRole()).as("lượt cuối phải là câu trả lời của ứng viên").isEqualTo(TurnRole.CANDIDATE);
        service.reply(session, last.getText());
    }

    private static void report(LlmProvider provider, InterviewSession session) {
        session.setStatus(InterviewStatus.COMPLETED);
        session.setEndedAt(Instant.now());
        new InterviewReportServiceImplement(provider, new InterviewMetricsCalculator(), mock(HistoryService.class)).getOrCreateReport(session);
    }

    private static RequirementGapFinder gaps(JsonNode request) {
        List<String> gaps = new ArrayList<>();
        request.path("gaps").forEach(gap -> gaps.add(gap.asText()));
        RequirementGapFinder finder = mock(RequirementGapFinder.class);
        when(finder.find(anyString(), anyString())).thenReturn(gaps);
        return finder;
    }

    private static InterviewSession session(JsonNode request) throws IOException {
        CreateInterviewSessionRequest form = MAPPER.readerForUpdating(CreateInterviewSessionRequest.withDefaults())
                .readValue(request.path("config"));
        form.setMode(InterviewMode.TEXT);
        // Mỗi lượt cách nhau nửa phút, tính từ lúc bắt đầu.
        long elapsed = request.path("elapsed_seconds").asLong(request.path("transcript").size() * 30L);
        Instant start = Instant.now().minusSeconds(elapsed);
        List<TranscriptTurn> transcript = new ArrayList<>();

        for (JsonNode turn : request.path("transcript")) {
            transcript.add(new TranscriptTurn(TurnRole.valueOf(turn.path("role").asText()), turn.path("text").asText(),
                    start.plusSeconds(30L * transcript.size())));
        }

        return InterviewSession.builder()
                .id("export")
                .cvText(request.path("cv_text").asText())
                .jdText(request.path("jd_text").asText())
                .config(new InterviewConfigMapper().toConfig(form))
                .plan(request.has("plan") ? MAPPER.treeToValue(request.path("plan"), InterviewPlan.class) : null)
                .transcript(transcript)
                .createdAt(start)
                .startedAt(start)
                .build();
    }

    private static ObjectNode sample(String task) {
        ObjectNode request = MAPPER.createObjectNode().put("id", "sample").put("task", task)
                .put("cv_text", "2 năm Java, dự án ShopX dùng Spring Boot")
                .put("jd_text", "Tuyển lập trình viên Backend Java. Yêu cầu Spring Boot, SQL và Docker.");
        request.putArray("gaps").add("Docker");
        request.set("plan", MAPPER.valueToTree(LiveInterviewTestData.sampleSession().getPlan()));
        ArrayNode transcript = request.putArray("transcript");
        for (String turn : List.of("INTERVIEWER: Chào bạn. Hãy kể về dự án ShopX?", "CANDIDATE: Em làm API đơn hàng.",
                "INTERVIEWER: Bạn tối ưu truy vấn thế nào?", "CANDIDATE: Em thêm chỉ mục cho cột ngày tạo.")) {
            transcript.addObject().put("role", turn.split(": ", 2)[0]).put("text", turn.split(": ", 2)[1]);
        }
        return request;
    }

    /**
     * Dừng service ngay khi nó gọi AI và mang prompt ra ngoài.
     */
    private static final class CapturingProvider implements LlmProvider {

        @Override
        public <T> T generateJson(String systemInstruction, List<GeminiMessage> contents, Class<T> type) {
            throw new Captured(systemInstruction, contents);
        }

        @Override
        public <T> T generateJson(String systemInstruction, List<GeminiMessage> contents, Map<String, Object> schema, Class<T> type) {
            throw new Captured(systemInstruction, contents);
        }

        @Override
        public String name() {
            return "capture";
        }
    }

    private static final class Captured extends RuntimeException {

        private final transient String system;
        private final transient List<GeminiMessage> contents;

        private Captured(String system, List<GeminiMessage> contents) {
            this.system = system;
            this.contents = contents;
        }
    }
}
