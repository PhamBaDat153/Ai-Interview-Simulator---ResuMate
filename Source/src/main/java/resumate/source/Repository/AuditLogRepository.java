package resumate.source.Repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.AuditAction;
import resumate.source.Model.AuditLog;

import java.time.Instant;
import java.util.List;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    String MATCHES = """
             from AuditLog l
            where l.createdAt >= :from and l.createdAt < :to
              and (:email = '' or locate(:email, lower(l.userEmail)) > 0)
              and (:action is null or l.action = :action)""";

    @Query(value = "select l" + MATCHES + " order by l.createdAt desc, l.id desc",
            countQuery = "select count(l)" + MATCHES)
    Page<AuditLog> search(Instant from, Instant to, String email, AuditAction action, Pageable page);

    /**
     * Chỉ lấy thời điểm, để đếm số thao tác theo ngày, giờ hoặc phút.
     */
    @Query("select l.createdAt" + MATCHES)
    List<Instant> times(Instant from, Instant to, String email, AuditAction action);

    /**
     * Số tài khoản có ít nhất một thao tác thành công (đăng nhập sai có thể là của người khác).
     */
    @Query("select count(distinct l.userId) from AuditLog l where l.success = true and l.createdAt >= :from and l.createdAt < :to")
    long countUsers(Instant from, Instant to);

    @Query("""
            select l from AuditLog l
            where l.action = resumate.source.Model.AuditAction.LOGIN and l.success = false and l.createdAt >= :from""")
    List<AuditLog> failedLoginsSince(Instant from);

    @Query("""
            select count(l) from AuditLog l
            where l.userId = :userId and l.action in :actions and l.success = true and l.createdAt >= :from""")
    long countActions(Long userId, List<AuditAction> actions, Instant from);

    List<AuditLog> findTop10ByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    List<AuditLog> findTop10ByOrderByCreatedAtDescIdDesc();

    @Transactional
    @Modifying
    @Query("delete from AuditLog l where l.createdAt < :time")
    int removeCreatedBefore(Instant time);
}
