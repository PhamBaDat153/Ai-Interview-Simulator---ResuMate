package resumate.source;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tạo bảng bằng database/schema.sql rồi để Hibernate kiểm tra (ddl-auto=validate).
 * Đổi entity mà quên sửa file SQL thì test này báo lỗi.
 */
@SpringBootTest
@ContextConfiguration(initializers = SchemaSqlTest.SchemaFromFile.class)
class SchemaSqlTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void schemaFileMatchesEntities() {
        assertThat(jdbc.queryForList("""
                select lower(table_name) from information_schema.tables
                where lower(table_schema) = 'public'""", String.class))
                .containsExactlyInAnyOrder("users", "account_tokens", "interview_records", "cv_evaluation_records",
                        "roles", "user_roles", "audit_logs",
                        "companies", "job_postings", "job_requirements", "candidate_cvs", "job_applications",
                        "outbox_events");
    }

    static class SchemaFromFile implements ApplicationContextInitializer<ConfigurableApplicationContext> {

        private static final String URL =
                "jdbc:h2:mem:schema;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1";

        @Override
        public void initialize(ConfigurableApplicationContext context) {
            try (var connection = DriverManager.getConnection(URL, "sa", "");
                 var statement = connection.createStatement()) {
                // H2 không có hai lệnh chọn database của MySQL, và gọi LONGTEXT là CLOB.
                statement.execute(Files.readString(Path.of("database/schema.sql"))
                        .replaceAll("(?m)^(CREATE DATABASE|USE) .*$", "")
                        .replace("LONGTEXT", "CLOB"));
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }

            TestPropertyValues.of("spring.datasource.url=" + URL, "spring.jpa.hibernate.ddl-auto=validate")
                    .applyTo(context);
        }
    }
}
