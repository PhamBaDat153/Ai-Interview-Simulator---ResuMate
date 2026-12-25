package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.InterviewMode;
import resumate.source.Model.InterviewStat;

import java.time.Instant;
import java.util.List;

public interface InterviewStatRepository extends JpaRepository<InterviewStat, Long> {

    @Query("select s from InterviewStat s where s.createdAt >= :from and s.createdAt < :to")
    List<InterviewStat> findBetween(Instant from, Instant to);

    @Query("""
            select coalesce(sum(s.durationSeconds), 0) from InterviewStat s
            where s.createdAt >= :from and s.createdAt < :to and s.mode = :mode""")
    long totalSeconds(InterviewMode mode, Instant from, Instant to);

    @Transactional
    @Modifying
    @Query("delete from InterviewStat s where s.createdAt < :time")
    int removeCreatedBefore(Instant time);
}
