package resumate.source.Model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "app_settings")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class AppSetting {

    public static final int MAX_VALUE_LENGTH = 300;

    @Id
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "setting_key", length = 40)
    private SettingKey key;

    @Column(name = "setting_value", nullable = false, length = MAX_VALUE_LENGTH)
    private String value;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
