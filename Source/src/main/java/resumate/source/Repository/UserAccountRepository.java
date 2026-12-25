package resumate.source.Repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import resumate.source.Model.UserAccount;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {

    Optional<UserAccount> findByEmail(String email);

    Optional<UserAccount> findByGoogleSubject(String googleSubject);

    boolean existsByEmail(String email);

    @Query("select u.createdAt from UserAccount u where u.createdAt >= :from")
    List<Instant> createdSince(Instant from);

    /**
     * Tìm theo tên hoặc email (chữ thường); để trống thì lấy tất cả.
     */
    @Query("""
            select u from UserAccount u
            where (:text = '' or locate(:text, u.email) > 0 or locate(:text, lower(u.displayName)) > 0)
              and (:onlyLocked = false or u.locked = true)
              and (:onlyUnverified = false or u.emailVerified = false)
              and (:onlyAdmin = false or exists (select r from u.roles r where r.name = resumate.source.Model.RoleName.ADMIN))
            order by u.createdAt desc, u.id desc""")
    Page<UserAccount> search(String text, boolean onlyAdmin, boolean onlyLocked, boolean onlyUnverified, Pageable page);
}
