package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.AiCall;
import resumate.source.Model.AiOutcome;
import resumate.source.Model.AiTask;

import java.time.Instant;
import java.util.List;

public interface AiCallRepository extends JpaRepository<AiCall, Long> {

    @Query("select c from AiCall c where c.createdAt >= :from and c.createdAt < :to")
    List<AiCall> findBetween(Instant from, Instant to);

    @Query("select count(c) from AiCall c where c.createdAt >= :from and c.createdAt < :to")
    long countBetween(Instant from, Instant to);

    @Query("select count(c) from AiCall c where c.createdAt >= :from and c.createdAt < :to and c.outcome <> :outcome")
    long countOtherThan(AiOutcome outcome, Instant from, Instant to);

    @Query("""
            select c.createdAt from AiCall c
            where c.createdAt >= :from and c.createdAt < :to and c.task = :task and c.outcome = :outcome""")
    List<Instant> times(AiTask task, AiOutcome outcome, Instant from, Instant to);

    /**
     * Tổng token phải trả tiền, không tính mô hình chạy trên máy chủ của nhóm.
     */
    @Query("""
            select coalesce(sum(c.inputTokens), 0) as input, coalesce(sum(c.outputTokens), 0) as output from AiCall c
            where c.createdAt >= :from and c.createdAt < :to and c.model <> :localModel""")
    TokenSum paidTokens(String localModel, Instant from, Instant to);

    @Transactional
    @Modifying
    @Query("delete from AiCall c where c.createdAt < :time")
    int removeCreatedBefore(Instant time);

    interface TokenSum {
        long getInput();

        long getOutput();
    }
}
