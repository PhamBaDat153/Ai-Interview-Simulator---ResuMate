package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.PracticePoint;

import java.util.List;
import java.util.Optional;

public interface PracticePointRepository extends JpaRepository<PracticePoint, Long> {

    List<PracticePoint> findByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    Optional<PracticePoint> findByIdAndUserId(Long id, Long userId);

    @Transactional
    long deleteByIdAndUserId(Long id, Long userId);

    @Transactional
    @Modifying
    @Query("delete from PracticePoint p where p.user.id = :userId")
    int removeAllOf(Long userId);
}
