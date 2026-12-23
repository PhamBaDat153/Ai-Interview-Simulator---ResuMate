package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.AccountToken;
import resumate.source.Model.AccountTokenType;

import java.time.Instant;
import java.util.Optional;

public interface AccountTokenRepository extends JpaRepository<AccountToken, Long> {

    Optional<AccountToken> findByUserIdAndType(Long userId, AccountTokenType type);

    Optional<AccountToken> findByTokenHashAndTypeAndExpiresAtAfter(String tokenHash, AccountTokenType type, Instant now);

    /**
     * Trả về 0 nếu liên kết vừa được dùng bởi yêu cầu khác.
     */
    @Transactional
    @Modifying
    @Query("delete from AccountToken t where t.id = :id")
    int remove(Long id);

    @Transactional
    @Modifying
    @Query("delete from AccountToken t where t.user.id = :userId")
    int removeAllOf(Long userId);

    @Transactional
    @Modifying
    @Query("delete from AccountToken t where t.expiresAt < :now")
    int removeExpired(Instant now);
}
