package resumate.source.Service;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Tìm câu chữ cần người xem lại trong tin tuyển dụng: phân biệt đối xử, hoặc dấu hiệu lừa tiền và giấy tờ của ứng viên.
 * Đây chỉ là bước báo động bằng luật đơn giản: tin bị báo sẽ chờ người duyệt, không bị từ chối tự động.
 */
public final class JobContentPolicy {

    private static final List<Pattern> DISCRIMINATION = List.of(
            rule("(chỉ|chi|ưu tiên|uu tien|only|prefer(red)?|must be)\\s+(tuyển\\s+)?(ứng viên\\s+)?(nam|nữ|male|female|men|women)\\b"),
            rule("(giới tính|gender|sex)\\s*[:\\-]\\s*(nam|nữ|male|female)\\b"),
            rule("(độ tuổi|tuổi từ|dưới|không quá|under|age[d]?)\\s*[:\\-]?\\s*(từ\\s*)?\\d{2}\\s*(-|đến|to|tuổi|years? old)"),
            rule("ngoại hình\\s+(khá|ưa nhìn|đẹp|sáng|cân đối)|good[- ]looking|attractive appearance"),
            rule("(chưa|không)\\s+(lập gia đình|kết hôn|có con|mang thai)|unmarried|single status"),
            rule("(không (nhận|tuyển))\\s+(người|ứng viên)\\s+(quê|tỉnh|vùng|gốc)"));

    // So với bản đã bỏ dấu, vì tin lừa đảo hay viết không dấu.
    private static final List<Pattern> FRAUD = List.of(
            rule("\\b(dat|tien|dong|nop) coc\\b|\\btien the chan\\b"),
            // Nhân sự hay viết "chi phí tuyển dụng", "kinh phí đào tạo".
            rule("(?<!\\b(chi|kinh) )\\bphi (lam )?(ho so|dong phuc|dao tao|giu cho|giu viec|xin viec|ung tuyen|tuyen dung|nhan viec|moi gioi)\\b"),
            rule("\\b(dong|nop|chuyen|chuyen khoan|ung) (tien |phi )?truoc \\d"),
            rule("\\b(giu|cam|nop|the chap) (lai )?(ban goc|(giay to|cccd|cmnd|can cuoc|bang|bang cap|ho chieu) (ban )?goc)\\b"),
            rule("\\bviec nhe,? luong cao\\b|\\bnap tien\\b.{0,30}\\b(hoa hong|nhiem vu)\\b|\\bnhiem vu\\b.{0,30}\\bnap tien\\b"),
            rule("\\b(registration|application|training|processing|uniform) fee\\b"),
            rule("\\b(pay|transfer|send)\\b.{0,20}\\b(deposit|upfront)\\b|\\b(keep|hold)\\b.{0,15}\\b(passport|original (id|documents?))\\b"));
    // "Không yêu cầu đặt cọc" là lời cam kết, không phải dấu hiệu lừa đảo.
    private static final Pattern NEGATED = rule("\\b(khong|ko|mien|no|not|never|without)\\b[^.,;:!?\\n]{0,30}$");

    private JobContentPolicy() {
    }

    /**
     * Các đoạn cần xem lại, đúng như viết trong tin.
     */
    public static List<String> discriminatoryPhrases(String text) {
        return DISCRIMINATION.stream()
                .flatMap(rule -> rule.matcher(text == null ? "" : text).results())
                .map(match -> match.group().strip().toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
    }

    /**
     * Các đoạn đòi tiền, giữ giấy tờ gốc hoặc mời chào kiểu lừa đảo, đúng như viết trong tin.
     */
    public static List<String> fraudPhrases(String text) {
        String original = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFC);
        String plain = withoutAccents(original);

        return FRAUD.stream()
                .flatMap(rule -> rule.matcher(plain).results())
                .filter(match -> !NEGATED.matcher(plain.substring(0, match.start())).find())
                .map(match -> original.substring(match.start(), match.end()).toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
    }

    /**
     * Mỗi ký tự vẫn đổi thành đúng một ký tự, để vị trí trong hai bản trùng nhau.
     */
    private static String withoutAccents(String text) {
        StringBuilder result = new StringBuilder(text.length());

        for (char letter : text.toCharArray()) {
            char base = Normalizer.normalize(String.valueOf(letter), Normalizer.Form.NFD).charAt(0);
            result.append(base == 'đ' ? 'd' : base == 'Đ' ? 'D' : base);
        }

        return result.toString();
    }

    private static Pattern rule(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    }
}
