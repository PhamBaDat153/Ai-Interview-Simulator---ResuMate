package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.OutboxEvent;
import resumate.source.Model.OutboxStatus;

import java.time.Instant;
import java.util.List;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    List<OutboxEvent> findTop20ByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(OutboxStatus status, Instant now);

    List<OutboxEvent> findTop20ByStatusOrderByIdDesc(OutboxStatus status);

    long countByStatus(OutboxStatus status);

    @Transactional
    @Modifying
    @Query("""
            update OutboxEvent e set e.status = resumate.source.Model.OutboxStatus.PENDING, e.attempts = 0,
                   e.nextAttemptAt = :now where e.status = resumate.source.Model.OutboxStatus.DEAD""")
    int retryDead(Instant now);

    // Chỉ mục vừa được dựng lại toàn bộ thì các thay đổi đang chờ không còn cần gửi.
    @Transactional
    @Modifying
    @Query("delete from OutboxEvent e where e.createdAt < :time")
    int removeCreatedBefore(Instant time);

    @Transactional
    @Modifying
    @Query("delete from OutboxEvent e where e.status = resumate.source.Model.OutboxStatus.DONE and e.createdAt < :time")
    int removeDoneBefore(Instant time);
}
