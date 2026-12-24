package resumate.source.Repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import resumate.source.Model.InterviewLevel;
import resumate.source.Model.JobPosting;
import resumate.source.Model.JobSource;
import resumate.source.Model.JobStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface JobPostingRepository extends JpaRepository<JobPosting, Long> {

    String ACTIVE = " j.status = resumate.source.Model.JobStatus.PUBLISHED and j.expiresAt > :now ";

    /**
     * Duyệt tin đang tuyển theo bộ lọc. Ô tìm kiếm chữ do dịch vụ ML xử lý, không dùng LIKE ở đây.
     */
    @Query("select j from JobPosting j where" + ACTIVE + """
              and (:location is null or j.location = :location)
              and (:level is null or j.level = :level)
              and (:salaryMin is null or coalesce(j.salaryMax, j.salaryMin) >= :salaryMin)
            order by j.publishedAt desc, j.id desc""")
    Page<JobPosting> browse(Instant now, String location, InterviewLevel level, Long salaryMin, Pageable page);

    @Query("select distinct j.location from JobPosting j where" + ACTIVE + "order by j.location")
    List<String> activeLocations(Instant now);

    @Query("select j from JobPosting j where" + ACTIVE + "order by j.id")
    List<JobPosting> findActive(Instant now);

    /**
     * Mã và thời điểm sửa của từng tin, đủ để biết chỉ mục tìm kiếm có lệch hay không.
     */
    interface Version {
        Long getId();

        Instant getUpdatedAt();
    }

    @Query("select j.id as id, j.updatedAt as updatedAt from JobPosting j where" + ACTIVE)
    List<Version> activeVersions(Instant now);

    @Query("select count(j) from JobPosting j where" + ACTIVE)
    long countActive(Instant now);

    @Query("select j.id from JobPosting j where j.status = resumate.source.Model.JobStatus.PUBLISHED and j.expiresAt <= :now")
    List<Long> findExpiredIds(Instant now);

    List<JobPosting> findByCompanyIdOrderByUpdatedAtDesc(Long companyId);

    boolean existsByCompanyIdAndPublishedAtNotNull(Long companyId);

    @EntityGraph(attributePaths = "company")
    Page<JobPosting> findByStatusAndSourceOrderByUpdatedAtAsc(JobStatus status, JobSource source, Pageable page);

    long countByStatusAndSource(JobStatus status, JobSource source);

    long countBySource(JobSource source);

    Optional<JobPosting> findByExternalSeedId(String externalSeedId);
}
