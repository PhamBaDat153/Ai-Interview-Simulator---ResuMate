package resumate.source.DTO;

import lombok.Getter;

@Getter
public enum UserFilter {
    ALL("Tất cả"),
    ADMIN("Quản trị viên"),
    LOCKED("Đang bị khóa"),
    UNVERIFIED("Chưa xác nhận email");

    private final String label;

    UserFilter(String label) {
        this.label = label;
    }
}
