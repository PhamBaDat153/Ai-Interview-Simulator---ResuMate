package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.DTO.CvEvaluationHistoryItem;
import resumate.source.Model.CvEvaluationRecord;

import java.util.List;
import java.util.Optional;

public interface CvEvaluationRecordRepository extends JpaRepository<CvEvaluationRecord, String> {

    List<CvEvaluationHistoryItem> findByUserIdOrderByCreatedAtDesc(Long userId);

    Optional<CvEvaluationRecord> findByIdAndUserId(String id, Long userId);

    @Transactional
    long deleteByIdAndUserId(String id, Long userId);
}
