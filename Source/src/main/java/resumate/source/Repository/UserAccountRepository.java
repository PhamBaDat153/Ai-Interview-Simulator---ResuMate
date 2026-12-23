package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import resumate.source.Model.UserAccount;

import java.util.Optional;

public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {

    Optional<UserAccount> findByEmail(String email);

    Optional<UserAccount> findByGoogleSubject(String googleSubject);

    boolean existsByEmail(String email);
}
