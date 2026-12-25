package resumate.source.Repository;

import org.springframework.data.jpa.repository.JpaRepository;
import resumate.source.Model.AppSetting;
import resumate.source.Model.SettingKey;

public interface AppSettingRepository extends JpaRepository<AppSetting, SettingKey> {
}
