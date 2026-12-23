package resumate.source.DTO;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Dữ liệu form thông tin cá nhân.
 */
@NoArgsConstructor
@AllArgsConstructor
@Data
public class ProfileRequest {
    private String displayName;
    private String phone;
    private String desiredPosition;
}
