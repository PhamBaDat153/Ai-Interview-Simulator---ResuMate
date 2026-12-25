package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.PracticeSettings;

public interface PracticeSettingsRepository extends JpaRepository<PracticeSettings, Long> {

    @Transactional
    @Modifying
    @Query("delete from PracticeSettings s where s.userId = :userId")
    int removeAllOf(Long userId);
}
