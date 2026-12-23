package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.DTO.InterviewHistoryItem;
import resumate.source.Model.InterviewRecord;

import java.util.List;
import java.util.Optional;

public interface InterviewRecordRepository extends JpaRepository<InterviewRecord, String> {

    List<InterviewHistoryItem> findByUserIdOrderByCreatedAtDesc(Long userId);

    Optional<InterviewRecord> findByIdAndUserId(String id, Long userId);

    @Transactional
    long deleteByIdAndUserId(String id, Long userId);
}
