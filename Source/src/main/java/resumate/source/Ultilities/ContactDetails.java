package resumate.source.Ultilities;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Thay email, số điện thoại, số giấy tờ và thông tin riêng như giới tính, hôn nhân bằng ký hiệu như [EMAIL_1]
 * trước khi CV rời khỏi website để tới AI. AI không cần chúng để đánh giá, và không ai nên bị đánh giá theo chúng.
 * Tên được giữ lại vì người phỏng vấn dùng để xưng hô.
 * CV lưu trên hệ thống được ẩn kỹ hơn (cả tên, địa chỉ) bởi dịch vụ ML, xem ml/security/pii_scrub.py.
 */
public final class ContactDetails {

    private static final Map<String, Pattern> KINDS = new LinkedHashMap<>();

    private static final String PRIVATE = "giới tính|gender|sex|(?:tình trạng )?hôn nhân|marital status|dân tộc|ethnicity|tôn giáo|religion|"
            + "quê quán|nguyên quán|hometown|nơi sinh|place of birth|tình trạng sức kh(?:ỏe|oẻ)|health status|"
            + "ngày sinh|năm sinh|sinh ngày|date of birth|year of birth|birthday|dob";

    static {
        KINDS.put("EMAIL", Pattern.compile("[\\p{L}\\p{N}._%+-]+@[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)+"));
        KINDS.put("ID_NUMBER", Pattern.compile(
                "(?iu)(?<=(?:CCCD|CMND|CMT|căn cước|công dân|hộ chiếu|passport)[^\\d\\n]{0,15})[A-Z]?\\d{7,12}(?!\\d)"));
        // Số Việt Nam: di động có 10 chữ số, máy bàn (đầu 02) có 10 hoặc 11. Số nước ngoài chỉ nhận khi có dấu cộng.
        KINDS.put("PHONE", Pattern.compile(
                "(?<![\\d.,/+])(?:\\(?\\+?84\\)?[ .-]?(?:\\(0\\)|0)?|\\(?0)(?:[35789](?:[ .)-]{0,2}\\d){8}|2(?:[ .)-]{0,2}\\d){8,9})(?!\\d)"
                        + "|\\+(?!84)\\d{1,3}(?:[ .()-]{0,2}\\d){7,12}(?!\\d)"));
        // Nhiều mục có thể nằm trên một dòng: "Giới tính: Nữ  Dân tộc: Kinh", "Giới tính: Nam, SĐT: ...".
        KINDS.put("PRIVATE", Pattern.compile("(?ium)(?<=(?:^|[^\\p{L}\\p{N}_-])(?:" + PRIVATE + ")[ \\t]{0,3}:[ \\t]{0,3})(?![ \\t\\[])[^\\n\\t|•·;]{1,80}?"
                + "(?=[ \\t]*(?:$|[\\n\\t|•·;]| {2}|[,.]? ?(?:" + PRIVATE + "|điện thoại|số điện thoại|sđt|phone|mobile|e?-?mail|địa chỉ|address|quốc tịch|nationality|"
                + "cccd|cmnd|facebook|linkedin|zalo)[ \\t]*:))"));
    }

    private ContactDetails() {
    }

    public static String hide(String text) {
        if (text == null) {
            return null;
        }

        String result = text;
        for (Map.Entry<String, Pattern> kind : KINDS.entrySet()) {
            Map<String, Integer> numbers = new HashMap<>();
            // Cùng một giá trị luôn có cùng số thứ tự.
            result = kind.getValue().matcher(result).replaceAll(match ->
                    "[" + kind.getKey() + "_" + numbers.computeIfAbsent(match.group(), value -> numbers.size() + 1) + "]");
        }

        return result;
    }
}
