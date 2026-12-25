package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.DTO.CvEvaluationHistoryItem;
import resumate.source.Model.CvEvaluationRecord;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface CvEvaluationRecordRepository extends JpaRepository<CvEvaluationRecord, String> {

    List<CvEvaluationHistoryItem> findByUserIdOrderByCreatedAtDesc(Long userId);

    Optional<CvEvaluationRecord> findByIdAndUserId(String id, Long userId);

    long countByUserId(Long userId);

    @Transactional
    @Modifying
    @Query("delete from CvEvaluationRecord r where r.user.id = :userId")
    int removeAllOf(Long userId);

    @Transactional
    @Modifying
    @Query("delete from CvEvaluationRecord r where r.createdAt < :time")
    int removeCreatedBefore(Instant time);

    @Transactional
    long deleteByIdAndUserId(String id, Long userId);
}
