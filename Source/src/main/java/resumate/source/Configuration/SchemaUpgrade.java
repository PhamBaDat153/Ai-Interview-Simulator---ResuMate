package resumate.source.Configuration;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Hibernate tạo cho mỗi cột enum một ràng buộc CHECK liệt kê mọi giá trị, nhưng không sửa lại khi enum có thêm giá trị.
 * Cơ sở dữ liệu tạo bởi bản trước vì thế từ chối quyền và thao tác mới. Java đã giới hạn giá trị nên bỏ các ràng buộc này.
 */
@Component
@DependsOn("entityManagerFactory")
public class SchemaUpgrade {

    private static final Logger log = LoggerFactory.getLogger(SchemaUpgrade.class);

    // Chạy được trên cả H2 và MySQL 8.
    private static final String ENUM_CHECKS = """
            select t.table_name as table_name, t.constraint_name as constraint_name
              from information_schema.table_constraints t
              join information_schema.check_constraints c
                on c.constraint_name = t.constraint_name and c.constraint_schema = t.constraint_schema
             where t.constraint_type = 'CHECK' and t.table_schema = schema()
               and lower(c.check_clause) like '% in%(%'
            """;

    private final JdbcTemplate jdbc;

    public SchemaUpgrade(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void dropEnumChecks() {
        List<Map<String, Object>> checks = jdbc.queryForList(ENUM_CHECKS);

        for (Map<String, Object> check : checks) {
            jdbc.execute("alter table " + check.get("table_name") + " drop constraint " + check.get("constraint_name"));
        }

        if (!checks.isEmpty()) {
            log.info("Đã bỏ {} ràng buộc CHECK của các cột enum", checks.size());
        }
    }
}
