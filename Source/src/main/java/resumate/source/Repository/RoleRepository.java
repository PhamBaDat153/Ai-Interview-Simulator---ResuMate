package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.Model.Role;
import resumate.source.Model.RoleName;

import java.util.Optional;

public interface RoleRepository extends JpaRepository<Role, Long> {

    Optional<Role> findByName(RoleName name);

    /**
     * Cấp quyền USER cho các tài khoản chưa có quyền nào (tạo từ trước khi có bảng quyền hạn).
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            insert into user_roles (user_id, role_id)
            select u.id, r.id from users u join roles r on r.name = 'USER'
            where not exists (select 1 from user_roles ur where ur.user_id = u.id)""")
    int grantUserToAccountsWithoutRole();
}
