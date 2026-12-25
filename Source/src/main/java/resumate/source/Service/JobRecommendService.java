package resumate.source.Service;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import resumate.source.DTO.JobCard;
import resumate.source.DTO.JobHitView;
import resumate.source.DTO.JobRecommendResponse;
import resumate.source.DTO.MatchView;
import resumate.source.DTO.RecommendedJob;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.JobPosting;
import resumate.source.Service.ml.MlClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static resumate.source.Service.AccountService.require;

/**
 * Gợi ý việc theo CV: dịch vụ ML tìm và giải thích, cơ sở dữ liệu cung cấp nội dung tin.
 * CV dán trực tiếp chỉ dùng cho lần tìm này, không được lưu.
 */
@Service
public class JobRecommendService {

    static final int DEFAULT_COUNT = 10;

    private final DocumentInputService documents;
    private final JobBrowseService browseService;
    private final MlClient mlClient;

    public JobRecommendService(DocumentInputService documents, JobBrowseService browseService, MlClient mlClient) {
        this.documents = documents;
        this.browseService = browseService;
        this.mlClient = mlClient;
    }

    public RecommendedJob.Result recommend(String cvText, MultipartFile cvFile) {
        String cv = documents.resolve(cvText, cvFile, "CV").replace("\r\n", "\n").trim();
        require(cv.length() <= CandidateCvService.MAX_CHARS, "CV quá dài. Vui lòng rút gọn còn tối đa 20.000 ký tự.");

        JobRecommendResponse response = mlClient.recommend(cv,
                CandidateCvService.language(cv).name().toLowerCase(), DEFAULT_COUNT);
        List<JobHitView> hits = response.getJobs() == null ? List.of() : response.getJobs();

        if (hits.isEmpty() && browseService.indexIncomplete()) {
            throw new AiServiceException("Hệ thống đang chuẩn bị lại danh sách việc. Vui lòng thử lại sau vài phút.");
        }

        Map<Long, JobPosting> jobs = browseService.activeInOrder(JobBrowseService.ids(hits));
        Map<Long, RecommendedJob> result = new LinkedHashMap<>();

        for (JobHitView hit : hits) {
            JobPosting job = jobs.get(JobBrowseService.id(hit));

            if (job != null) {
                result.putIfAbsent(job.getId(), new RecommendedJob(JobCard.of(job),
                        MatchView.percent(hit.getScore()), MatchView.of(hit.getExplanation())));
            }
        }

        boolean flagged = response.getSecurity() != null && response.getSecurity().getInjectionFlags() != null
                && !response.getSecurity().getInjectionFlags().isEmpty();
        boolean scrubbed = response.getSecurity() != null
                && Boolean.TRUE.equals(response.getSecurity().getPiiScrubbed());
        return new RecommendedJob.Result(List.copyOf(result.values()), scrubbed, flagged);
    }
}
