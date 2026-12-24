package resumate.source.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.EmploymentType;
import resumate.source.Model.InterviewLanguage;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.JobPosting;
import resumate.source.Model.JobRequirement;
import resumate.source.Model.JobSource;
import resumate.source.Model.JobStatus;
import resumate.source.Model.RequirementKind;
import resumate.source.Model.WorkMode;
import resumate.source.Repository.JobPostingRepository;
import resumate.source.Ultilities.VietnamTime;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import static resumate.source.Service.AccountService.require;

/**
 * Nạp tin tuyển dụng mô phỏng (ml/data/jobs/synthetic/*.jsonl) để có dữ liệu tìm kiếm trước khi có tin thật.
 * Nạp lại nhiều lần không tạo trùng vì mỗi tin có external_seed_id riêng.
 */
@Service
public class SeedImportService {

    private static final Logger log = LoggerFactory.getLogger(SeedImportService.class);

    private static final int BATCH = 200;
    private static final int MAX_ROWS = 10_000;

    private final JobPostingRepository jobs;
    private final JobIndexService indexService;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    private final String directory;

    public SeedImportService(JobPostingRepository jobs, JobIndexService indexService, ObjectMapper mapper,
                             PlatformTransactionManager transactionManager,
                             @Value("${resumate.seed.directory:}") String directory) {
        this.jobs = jobs;
        this.indexService = indexService;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactionManager);
        this.directory = directory;
    }

    public record Result(int created, int updated, int active, boolean indexed) {
    }

    public long count() {
        return jobs.countBySource(JobSource.SYNTHETIC_SEED);
    }

    /**
     * @param upload    file JSONL tải lên; null thì đọc thư mục dữ liệu có sẵn
     * @param moveDates dời ngày đăng và hạn nộp để tin mới nhất trở thành tin đăng hôm nay
     */
    public Result load(InputStream upload, boolean moveDates) {
        List<JsonNode> rows = upload != null ? read(upload) : readDirectory();
        require(!rows.isEmpty(), "Không có tin nào trong dữ liệu");
        require(rows.size() <= MAX_ROWS, "Tối đa " + MAX_ROWS + " tin mỗi lần nạp");

        long shift = moveDates ? daysSinceLatestPosting(rows) : 0;
        int created = 0;
        int active = 0;

        for (int from = 0; from < rows.size(); from += BATCH) {
            List<JsonNode> batch = rows.subList(from, Math.min(from + BATCH, rows.size()));
            int[] counts = transaction.execute(status -> {
                int[] result = new int[2];

                for (JsonNode row : batch) {
                    JobPosting job = jobs.findByExternalSeedId(text(row, "external_seed_id")).orElseGet(JobPosting::new);
                    result[0] += job.getId() == null ? 1 : 0;
                    fill(job, row, shift);
                    jobs.save(job);
                    result[1] += job.isActive(Instant.now()) ? 1 : 0;
                }

                return result;
            });
            created += counts[0];
            active += counts[1];
        }

        return new Result(created, rows.size() - created, active, rebuildIndex());
    }

    private boolean rebuildIndex() {
        try {
            indexService.rebuild();
            return true;
        } catch (AiServiceException exception) {
            log.warn("Đã nạp dữ liệu mô phỏng nhưng chưa dựng được chỉ mục, sẽ tự thử lại khi đối chiếu định kỳ");
            return false;
        }
    }

    private void fill(JobPosting job, JsonNode row, long shift) {
        LocalDate posted = LocalDate.parse(text(row, "posted_at")).plusDays(shift);
        LocalDate expires = LocalDate.parse(text(row, "expires_at")).plusDays(shift);
        boolean remote = text(row, "location").toLowerCase().startsWith("remote");
        String workMode = row.path("work_mode").asText(remote ? "REMOTE" : "ONSITE");

        job.setSource(JobSource.SYNTHETIC_SEED);
        job.setExternalSeedId(text(row, "external_seed_id"));
        job.setCompanyName(text(row, "company"));
        job.setTitle(text(row, "title"));
        job.setLevel(level(text(row, "level")));
        job.setEmploymentType(job.getLevel() == InterviewLevel.INTERN ? EmploymentType.INTERNSHIP : EmploymentType.FULL_TIME);
        job.setWorkMode(WorkMode.valueOf(workMode));
        job.setLocation(remote ? "Từ xa" : text(row, "location"));
        job.setSalaryMin(row.hasNonNull("salary_min") ? row.get("salary_min").asLong() : null);
        job.setSalaryMax(row.hasNonNull("salary_max") ? row.get("salary_max").asLong() : null);
        job.setDescription(text(row, "description"));
        job.setLanguage("en".equals(text(row, "language")) ? InterviewLanguage.EN : InterviewLanguage.VI);
        job.getRequirements().clear();
        job.getRequirements().addAll(requirements(row.path("requirements")));
        job.setPublishedAt(posted.atStartOfDay(VietnamTime.ZONE).toInstant());
        job.setExpiresAt(expires.plusDays(1).atStartOfDay(VietnamTime.ZONE).toInstant());
        job.setCreatedAt(job.getPublishedAt());
        // Đặt thẳng trạng thái: dữ liệu mô phỏng không đi qua bước duyệt.
        job.setStatus(row.path("is_active").asBoolean(true) && job.getExpiresAt().isAfter(Instant.now())
                ? JobStatus.PUBLISHED : JobStatus.EXPIRED);
        job.touch();
    }

    private static List<JobRequirement> requirements(JsonNode node) {
        List<JobRequirement> result = new ArrayList<>();

        if (node.isArray()) {
            node.forEach(item -> result.add(new JobRequirement(
                    RequirementKind.valueOf(item.path("kind").asText("MUST")), item.path("text").asText())));
        } else {
            // Bộ dữ liệu v1 ghi các yêu cầu bắt buộc trong một chuỗi, cách nhau bằng dấu phẩy.
            Stream.of(node.asText("").split("\\s*,\\s*")).filter(item -> !item.isBlank())
                    .forEach(item -> result.add(new JobRequirement(RequirementKind.MUST, item)));
        }

        return result;
    }

    private static InterviewLevel level(String value) {
        return switch (value.toLowerCase()) {
            case "intern" -> InterviewLevel.INTERN;
            case "fresher" -> InterviewLevel.FRESHER;
            case "junior" -> InterviewLevel.JUNIOR;
            case "mid", "middle" -> InterviewLevel.MIDDLE;
            // Nền tảng không tách riêng cấp trưởng nhóm.
            case "senior", "lead" -> InterviewLevel.SENIOR;
            default -> throw new IllegalArgumentException("Cấp độ không hợp lệ: " + value);
        };
    }

    private static long daysSinceLatestPosting(List<JsonNode> rows) {
        LocalDate latest = rows.stream().map(row -> LocalDate.parse(text(row, "posted_at")))
                .max(LocalDate::compareTo).orElseThrow();
        return Math.max(0, ChronoUnit.DAYS.between(latest, LocalDate.now(VietnamTime.ZONE)));
    }

    // ===================== Đọc file =====================

    private List<JsonNode> readDirectory() {
        Path folder = Stream.of(directory, "../ml/data/jobs/synthetic", "ml/data/jobs/synthetic")
                .filter(value -> value != null && !value.isBlank())
                .map(Path::of)
                .filter(Files::isDirectory)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Không tìm thấy thư mục dữ liệu mô phỏng. Hãy tải lên file .jsonl"));

        try (Stream<Path> files = Files.list(folder)) {
            Path latest = files.filter(file -> file.getFileName().toString().endsWith(".jsonl"))
                    .max(Path::compareTo)
                    .orElseThrow(() -> new IllegalArgumentException("Thư mục dữ liệu mô phỏng không có file .jsonl"));

            try (InputStream input = Files.newInputStream(latest)) {
                return read(input);
            }
        } catch (IOException exception) {
            throw new IllegalArgumentException("Không đọc được thư mục dữ liệu mô phỏng", exception);
        }
    }

    private List<JsonNode> read(InputStream input) {
        List<JsonNode> rows = new ArrayList<>();
        int number = 0;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                number++;

                if (!line.isBlank()) {
                    JsonNode row = mapper.readTree(line);
                    require(Objects.equals("synthetic_seed", row.path("source").asText()),
                            "Dòng " + number + ": chỉ nhận tin có source là synthetic_seed");
                    rows.add(row);
                }
            }
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Dòng " + number + " không phải JSON hợp lệ");
        } catch (IOException exception) {
            throw new IllegalArgumentException("Không đọc được file", exception);
        }

        return rows;
    }

    private static String text(JsonNode row, String field) {
        String value = row.path(field).asText("");
        require(!value.isBlank(), "Thiếu trường " + field + " trong dữ liệu mô phỏng");
        return value;
    }
}
