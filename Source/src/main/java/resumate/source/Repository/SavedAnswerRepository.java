package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.SavedAnswer;

import java.util.List;
import java.util.Optional;

public interface SavedAnswerRepository extends JpaRepository<SavedAnswer, Long> {

    List<SavedAnswer> findByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    List<SavedAnswer> findByUserIdAndInterviewId(Long userId, String interviewId);

    Optional<SavedAnswer> findByIdAndUserId(Long id, Long userId);

    long countByUserId(Long userId);

    @Transactional
    long deleteByIdAndUserId(Long id, Long userId);

    @Transactional
    @Modifying
    @Query("delete from SavedAnswer a where a.user.id = :userId")
    int removeAllOf(Long userId);
}
