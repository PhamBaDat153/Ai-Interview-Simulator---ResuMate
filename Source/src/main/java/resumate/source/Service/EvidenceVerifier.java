package resumate.source.Service;

import resumate.source.DTO.EvaluationResponse;
import resumate.source.DTO.EvidenceSpan;
import resumate.source.DTO.GroundingView;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Đối chiếu trích dẫn của AI với tài liệu gốc. Không tin vị trí AI báo mà tự tìm lại câu trích,
 * chỉ bỏ qua khác biệt về khoảng trắng và chữ hoa chữ thường.
 */
public final class EvidenceVerifier {

    static final int MAX_SPANS = 40;
    private static final int MIN_QUOTE_CHARS = 3;

    private EvidenceVerifier() {
    }

    /**
     * Ghi lại vị trí thật và kết quả đối chiếu của từng trích dẫn trong bản đánh giá.
     */
    public static void verify(EvaluationResponse response, String cv, String jd) {
        if (response == null || response.getEvidenceSpans() == null) {
            return;
        }

        List<EvidenceSpan> spans = verify(response.getEvidenceSpans(), Map.of("CV", cv, "JD", jd));
        response.setEvidenceSpans(spans);
        response.setGrounding(new GroundingView(
                (int) spans.stream().filter(span -> Boolean.TRUE.equals(span.getVerified())).count(), spans.size()));
    }

    static List<EvidenceSpan> verify(List<EvidenceSpan> spans, Map<String, String> sources) {
        List<EvidenceSpan> result = new ArrayList<>();

        for (EvidenceSpan span : spans) {
            if (span == null || span.getText() == null || result.size() == MAX_SPANS) {
                continue;
            }

            String name = span.getSource() == null ? "" : span.getSource().trim().toUpperCase(Locale.ROOT);
            String source = Normalizer.normalize(sources.getOrDefault(name, ""), Normalizer.Form.NFC);
            Matcher match = find(source, span.getText());

            result.add(EvidenceSpan.builder()
                    .source(name)
                    .supports(span.getSupports() == null ? null : span.getSupports().replace(" ", ""))
                    .text(match == null ? span.getText().trim() : match.group())
                    .start(match == null ? null : match.start())
                    .end(match == null ? null : match.end())
                    .verified(match != null)
                    .build());
        }

        return result;
    }

    static boolean contains(String source, String quote) {
        return find(Normalizer.normalize(source, Normalizer.Form.NFC), quote) != null;
    }

    private static Matcher find(String source, String rawQuote) {
        // AI hay bọc thêm dấu ngoặc kép hoặc dấu ba chấm quanh câu trích.
        String quote = Normalizer.normalize(rawQuote, Normalizer.Form.NFC)
                .replaceAll("^[\\s\"“”'…]+|[\\s\"“”'…]+$", "")
                .replaceAll("^\\.{3}|\\.{3}$", "")
                .trim();

        if (quote.length() < MIN_QUOTE_CHARS) {
            return null;
        }

        String pattern = Arrays.stream(quote.split("\\s+")).map(Pattern::quote).collect(Collectors.joining("\\s+"));
        Matcher matcher = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(source);
        return matcher.find() ? matcher : null;
    }
}
