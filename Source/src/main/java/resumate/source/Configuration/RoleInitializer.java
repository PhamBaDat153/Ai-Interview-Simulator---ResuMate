package resumate.source.Configuration;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;
import resumate.source.Model.Role;
import resumate.source.Model.RoleName;
import resumate.source.Repository.RoleRepository;

/**
 * Khi khởi động: tạo đủ các quyền và cấp quyền USER cho tài khoản cũ.
 */
@Component
public class RoleInitializer {

    private final RoleRepository roles;

    // Cần SchemaUpgrade chạy trước để cơ sở dữ liệu cũ nhận được quyền mới.
    public RoleInitializer(RoleRepository roles, SchemaUpgrade schemaUpgrade) {
        this.roles = roles;
    }

    @PostConstruct
    void createRoles() {
        for (RoleName name : RoleName.values()) {
            if (roles.findByName(name).isEmpty()) {
                roles.save(new Role(name));
            }
        }

        roles.grantUserToAccountsWithoutRole();
    }
}
