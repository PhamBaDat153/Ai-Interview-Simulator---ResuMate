package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.CandidateCv;

import java.time.Instant;
import java.util.Optional;

public interface CandidateCvRepository extends JpaRepository<CandidateCv, Long> {

    Optional<CandidateCv> findByUserId(Long userId);

    @Transactional
    @Modifying
    @Query("delete from CandidateCv c where c.user.id = :userId")
    int removeAllOf(Long userId);

    @Transactional
    @Modifying
    @Query("delete from CandidateCv c where c.updatedAt < :time")
    int removeUpdatedBefore(Instant time);
}
