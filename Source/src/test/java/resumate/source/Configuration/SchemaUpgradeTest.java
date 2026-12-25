package resumate.source.Configuration;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Cơ sở dữ liệu tạo bởi bản trước có ràng buộc CHECK chỉ chấp nhận các giá trị enum cũ.
 */
class SchemaUpgradeTest {

    @Test
    void oldDatabasesAcceptNewEnumValuesButKeepOtherChecks() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:upgrade;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("create table roles (name varchar(20) not null check (name in ('USER', 'ADMIN')), age int check (age > 0))");
        assertThatThrownBy(() -> jdbc.update("insert into roles values ('RECRUITER', 1)"));

        new SchemaUpgrade(jdbc).dropEnumChecks();

        assertThat(jdbc.update("insert into roles values ('RECRUITER', 1)")).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("insert into roles values ('USER', 0)"));
    }
}
