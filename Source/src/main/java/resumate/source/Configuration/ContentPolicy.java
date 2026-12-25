package resumate.source.Configuration;

/**
 * Content-Security-Policy: trình duyệt chỉ chạy mã và chỉ kết nối tới những nơi liệt kê ở đây, nên một thẻ script
 * lọt vào CV hay mô tả công việc cũng không chạy được. Đổi lại, trang không được viết JavaScript thẳng trong HTML.
 */
public final class ContentPolicy {

    public static final String HEADER = "Content-Security-Policy";

    static final String PAGES = policy("", "");

    /**
     * Phòng phỏng vấn bằng giọng nói còn tải SDK của Google (và hai thư viện SDK cần) rồi nối thẳng tới Gemini.
     */
    public static final String VOICE_ROOM = policy(
            " https://cdn.jsdelivr.net/npm/@google/genai@3.6.1/"
                    + " https://cdn.jsdelivr.net/npm/p-retry@4.6.2/ https://cdn.jsdelivr.net/npm/retry@0.13.1/",
            " https://generativelanguage.googleapis.com wss://generativelanguage.googleapis.com");

    private ContentPolicy() {
    }

    private static String policy(String scripts, String connections) {
        return "default-src 'self'; script-src 'self'" + scripts + "; connect-src 'self'" + connections
                // Thanh điểm số đặt chiều rộng bằng thuộc tính style.
                + "; style-src 'self' https://fonts.googleapis.com; style-src-attr 'unsafe-inline'"
                + "; font-src https://fonts.gstatic.com"
                + "; img-src 'self' data: https://res.cloudinary.com https://*.googleusercontent.com"
                + "; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'self'";
    }
}
