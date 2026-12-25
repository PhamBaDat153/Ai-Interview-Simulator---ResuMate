package resumate.source.Repository;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.ApplicationStatus;
import resumate.source.Model.JobApplication;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface JobApplicationRepository extends JpaRepository<JobApplication, Long> {

    Optional<JobApplication> findByJobIdAndCandidateId(Long jobId, Long candidateId);

    @EntityGraph(attributePaths = "job")
    List<JobApplication> findByCandidateIdOrderByCreatedAtDesc(Long candidateId);

    // Hồ sơ đã rút không hiện cho nhà tuyển dụng.
    @EntityGraph(attributePaths = "candidate")
    List<JobApplication> findByJobIdAndStatusNotOrderByCreatedAtAsc(Long jobId, ApplicationStatus hidden);

    /**
     * Mỗi dòng gồm mã tin và số hồ sơ chưa rút.
     */
    @Query("""
            select a.job.id, count(a) from JobApplication a
            where a.job.id in :jobIds and a.status <> resumate.source.Model.ApplicationStatus.WITHDRAWN
            group by a.job.id""")
    List<Object[]> countByJob(Collection<Long> jobIds);

    /**
     * Sửa tin thì kết quả đối chiếu với yêu cầu cũ không còn đúng.
     */
    @Transactional
    @Modifying
    @Query("update JobApplication a set a.matchScore = null, a.matchSnapshot = null where a.job.id = :jobId")
    void forgetMatches(Long jobId);

    @Transactional
    @Modifying
    @Query("delete from JobApplication a where a.candidate.id = :userId")
    int removeAllOf(Long userId);

    @Transactional
    @Modifying
    @Query("delete from JobApplication a where a.job.id = :jobId")
    int removeAllOfJob(Long jobId);

    @Transactional
    @Modifying
    @Query("delete from JobApplication a where a.updatedAt < :time")
    int removeUpdatedBefore(Instant time);

    @Transactional
    @Modifying
    @Query("""
            delete from JobApplication a
            where a.status = resumate.source.Model.ApplicationStatus.DECLINED and a.updatedAt < :time""")
    int removeDeclinedBefore(Instant time);
}
