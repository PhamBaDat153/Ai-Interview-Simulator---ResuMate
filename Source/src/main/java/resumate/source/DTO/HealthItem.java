package resumate.source.DTO;

/**
 * Trạng thái của một dịch vụ mà trang web dùng.
 */
public record HealthItem(String name, State state, String text) {

    public enum State {
        OK("Hoạt động"), OFF("Đang tắt"), UNKNOWN("Chưa rõ"), BAD("Có lỗi");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }
}
