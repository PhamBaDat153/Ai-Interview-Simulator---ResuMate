package resumate.source.Model;

import lombok.Getter;

@Getter
public enum RoleName {
    USER("Người dùng"),
    // Phần tuyển dụng đã bỏ; giữ lại vì tài khoản cũ có thể đang mang quyền này.
    RECRUITER("Nhà tuyển dụng"),
    ADMIN("Quản trị viên");

    private final String label;

    RoleName(String label) {
        this.label = label;
    }
}
