package resumate.source.Model;

import lombok.Getter;

@Getter
public enum RoleName {
    USER("Người dùng"),
    RECRUITER("Nhà tuyển dụng"),
    ADMIN("Quản trị viên");

    private final String label;

    RoleName(String label) {
        this.label = label;
    }
}
