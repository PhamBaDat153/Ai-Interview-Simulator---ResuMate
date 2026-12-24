package resumate.source.Service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.DTO.JobCard;
import resumate.source.DTO.JobDetail;
import resumate.source.DTO.JobHitView;
import resumate.source.DTO.JobSearchFilter;
import resumate.source.DTO.JobSearchResult;
import resumate.source.Model.AiServiceException;
import resumate.source.Model.JobPosting;
import resumate.source.Model.NotFoundException;
import resumate.source.Repository.JobPostingRepository;
import resumate.source.Service.ml.MlClient;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Tìm và xem tin đang tuyển. Tìm theo từ khóa do dịch vụ ML làm; cơ sở dữ liệu luôn quyết định
 * cuối cùng tin nào còn được hiện, nên chỉ mục cũ không bao giờ làm lộ tin đã đóng.
 */
@Service
public class JobBrowseService {

    static final int PAGE_SIZE = 10;
    private static final int MAX_QUERY_CHARS = 300;
    private static final int MAX_HITS = 50;

    private final JobPostingRepository jobs;
    private final MlClient mlClient;

    public JobBrowseService(JobPostingRepository jobs, MlClient mlClient) {
        this.jobs = jobs;
        this.mlClient = mlClient;
    }

    public List<String> locations() {
        return jobs.activeLocations(Instant.now());
    }

    public JobSearchResult search(String query, JobSearchFilter filter, int page) {
        String text = query == null ? "" : query.trim();

        if (text.isEmpty()) {
            return browse(filter, page, false);
        }

        List<Long> ids;

        try {
            ids = ids(mlClient.search(cut(text), filter, MAX_HITS).getJobs());

            if (ids.isEmpty() && indexIncomplete()) {
                return browse(filter, page, true);
            }
        } catch (AiServiceException exception) {
            return browse(filter, page, true);
        }

        List<JobCard> found = activeInOrder(ids).values().stream()
                .filter(job -> matches(job, filter))
                .map(JobCard::of)
                .toList();
        int pages = Math.ceilDiv(found.size(), PAGE_SIZE);
        int current = Math.clamp(page, 0, Math.max(pages - 1, 0));

        return new JobSearchResult(found.stream().skip((long) current * PAGE_SIZE).limit(PAGE_SIZE).toList(),
                found.size(), current, pages, false);
    }

    private JobSearchResult browse(JobSearchFilter filter, int page, boolean aiUnavailable) {
        Page<JobPosting> result = jobs.browse(Instant.now(), filter.location(), filter.level(), filter.salaryMin(),
                PageRequest.of(Math.max(page, 0), PAGE_SIZE));
        return new JobSearchResult(result.map(JobCard::of).getContent(), result.getTotalElements(),
                result.getNumber(), result.getTotalPages(), aiUnavailable);
    }

    /**
     * Dịch vụ ML vừa được cài lại và chỉ mục chưa dựng xong: không tìm thấy gì chưa có nghĩa là không có tin phù hợp.
     */
    boolean indexIncomplete() {
        return mlClient.stats().total() * 2L < jobs.countActive(Instant.now());
    }

    /**
     * Tin đang tuyển, hoặc tin của chính nhà tuyển dụng đang xem trước.
     */
    @Transactional(readOnly = true)
    public JobDetail detail(Long id, Long viewerId) {
        JobPosting job = jobs.findById(id).orElseThrow(JobBrowseService::notFound);

        if (!job.isActive(Instant.now()) && (viewerId == null || !job.isOwnedBy(viewerId))) {
            throw notFound();
        }

        return JobDetail.of(job);
    }

    /**
     * Các tin còn tuyển trong danh sách mã, giữ nguyên thứ tự.
     */
    Map<Long, JobPosting> activeInOrder(Collection<Long> ids) {
        Instant now = Instant.now();
        Map<Long, JobPosting> found = jobs.findAllById(ids).stream()
                .filter(job -> job.isActive(now))
                .collect(Collectors.toMap(JobPosting::getId, Function.identity()));
        Map<Long, JobPosting> ordered = new LinkedHashMap<>();

        for (Long id : ids) {
            if (found.containsKey(id)) {
                ordered.put(id, found.get(id));
            }
        }

        return ordered;
    }

    static List<Long> ids(List<JobHitView> hits) {
        return hits == null ? List.of()
                : hits.stream().map(JobBrowseService::id).filter(Objects::nonNull).distinct().toList();
    }

    /**
     * Mã tin trong chỉ mục là khóa chính của bảng job_postings; mã khác dạng số là dữ liệu lạ.
     */
    static Long id(JobHitView hit) {
        return hit.getJobId() != null && hit.getJobId().matches("\\d{1,18}") ? Long.valueOf(hit.getJobId()) : null;
    }

    private static boolean matches(JobPosting job, JobSearchFilter filter) {
        Long salary = job.getSalaryMax() != null ? job.getSalaryMax() : job.getSalaryMin();

        return (filter.location() == null || filter.location().equals(job.getLocation()))
                && (filter.level() == null || filter.level() == job.getLevel())
                && (filter.salaryMin() == null || salary != null && salary >= filter.salaryMin());
    }

    private static String cut(String text) {
        return text.length() <= MAX_QUERY_CHARS ? text : text.substring(0, MAX_QUERY_CHARS);
    }

    private static NotFoundException notFound() {
        return new NotFoundException("Tin tuyển dụng không tồn tại hoặc đã đóng");
    }
}
