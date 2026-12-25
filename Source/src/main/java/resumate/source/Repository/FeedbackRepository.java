package resumate.source.Repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.Feedback;

import java.time.Instant;
import java.util.List;

public interface FeedbackRepository extends JpaRepository<Feedback, Long> {

    long countByHandledAtIsNull();

    Page<Feedback> findByHandledAtIsNullOrderByCreatedAtDescIdDesc(Pageable page);

    // Lượt khen không có lời nhắn chỉ dùng cho biểu đồ, không cần hiện từng dòng.
    @Query("""
            select f from Feedback f where f.handledAt is not null and (f.helpful = false or f.message is not null)
            order by f.createdAt desc, f.id desc""")
    Page<Feedback> findHandled(Pageable page);

    @Query("select f from Feedback f where f.createdAt >= :from and f.createdAt < :to")
    List<Feedback> findBetween(Instant from, Instant to);

    @Transactional
    @Modifying
    @Query("delete from Feedback f where f.createdAt < :time")
    int removeCreatedBefore(Instant time);
}
