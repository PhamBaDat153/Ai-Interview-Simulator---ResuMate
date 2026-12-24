package resumate.source.Ultilities;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Lấy phần chữ của DOCX mà người mở file nhìn thấy: bỏ chữ đánh dấu Hidden, chữ quá nhỏ và chữ trắng trên nền trắng.
 *
 * <p>Duyệt cây XML thay vì chỉ các đoạn văn, để đọc được cả bảng và khung chữ mà nhiều mẫu CV dùng để chia cột.
 */
final class VisibleDocxText {

    // Nhạt hơn mức này ở cả ba màu thì không đọc được trên giấy trắng.
    private static final int NEARLY_WHITE = 0xE6;
    private static final int MAX_STYLE_DEPTH = 20;

    private final StringBuilder text = new StringBuilder();
    private final XWPFStyles styles;

    private VisibleDocxText(XWPFStyles styles) {
        this.styles = styles;
    }

    static String of(XWPFDocument document) {
        VisibleDocxText result = new VisibleDocxText(document.getStyles());

        for (XWPFHeader header : document.getHeaderList()) {
            result.append(header._getHdrFtr().getDomNode());
        }

        result.append(document.getDocument().getBody().getDomNode());
        return result.text.toString();
    }

    private void append(Node parent) {
        for (Node node : children(parent)) {
            switch (name(node)) {
                // Cây XML của POI không hỗ trợ getTextContent().
                case "t" -> children(node).forEach(part -> text.append(part.getNodeValue()));
                case "tab" -> text.append(' ');
                case "br", "cr" -> text.append('\n');
                case "p" -> {
                    append(node);
                    text.append('\n');
                }
                case "r" -> {
                    if (!isHidden(node)) {
                        append(node);
                    }
                }
                // Định dạng, chữ đã xóa, mã trường, và bản sao của khung chữ dành cho Word đời cũ.
                case "pPr", "rPr", "tblPr", "sectPr", "del", "instrText", "Fallback" -> {
                }
                default -> append(node);
            }
        }
    }

    private boolean isHidden(Node run) {
        Element format = child(run, "rPr");

        if (format == null) {
            return false;
        }

        Element vanish = child(format, "vanish");
        return vanish != null && !Set.of("false", "0").contains(value(vanish, "val"))
                // Word ghi cỡ chữ theo nửa điểm, nên một chữ số từ 0 đến 3 là dưới 2 điểm.
                || value(child(format, "sz"), "val").matches("[0-3]")
                || isWhite(value(child(format, "color"), "val")) && !isOnColor(run);
    }

    /**
     * Có màu nền ở đoạn chữ, đoạn văn, ô bảng, kiểu định dạng hoặc trang. Nền của hình vẽ nằm ở nhiều chỗ khác nhau,
     * nên chữ trong hình luôn được coi là có nền.
     */
    private boolean isOnColor(Node run) {
        for (Node node = run; node != null; node = node.getParentNode()) {
            if (name(node).equals("txbxContent") || child(node, "background") != null || hasColor(child(node, "rPr"))
                    || hasColor(child(node, "pPr")) || hasColor(child(node, "tcPr")) || hasColor(child(node, "tblPr"))) {
                return true;
            }
        }

        return false;
    }

    private boolean hasColor(Element format) {
        if (format == null) {
            return false;
        }

        String pattern = value(child(format, "shd"), "val");
        String fill = value(child(format, "shd"), "fill");
        return !Set.of("", "clear", "nil").contains(pattern)
                || !Set.of("", "auto").contains(fill) && !isWhite(fill)
                || !Set.of("", "none", "white").contains(value(child(format, "highlight"), "val"))
                || styleHasColor(value(child(format, "rStyle"), "val"))
                || styleHasColor(value(child(format, "pStyle"), "val"))
                || styleHasColor(value(child(format, "tblStyle"), "val"));
    }

    private boolean styleHasColor(String id) {
        XWPFStyle style = styles == null || id.isEmpty() ? null : styles.getStyle(id);

        for (int depth = 0; style != null && depth < MAX_STYLE_DEPTH; depth++) {
            if (containsColor(style.getCTStyle().getDomNode())) {
                return true;
            }

            style = styles.getStyle(style.getBasisStyleID());
        }

        return false;
    }

    /**
     * Kiểu của bảng đặt màu riêng cho dòng đầu, cột đầu... nên phải tìm ở mọi tầng.
     */
    private boolean containsColor(Node node) {
        return node instanceof Element element && hasColor(element) || children(node).stream().anyMatch(this::containsColor);
    }

    private static boolean isWhite(String color) {
        return color.matches("[0-9A-Fa-f]{6}")
                && Integer.parseInt(color, 0, 2, 16) >= NEARLY_WHITE
                && Integer.parseInt(color, 2, 4, 16) >= NEARLY_WHITE
                && Integer.parseInt(color, 4, 6, 16) >= NEARLY_WHITE;
    }

    private static List<Node> children(Node parent) {
        List<Node> nodes = new ArrayList<>();

        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            nodes.add(node);
        }

        return nodes;
    }

    private static Element child(Node parent, String name) {
        return (Element) children(parent).stream().filter(node -> name(node).equals(name)).findFirst().orElse(null);
    }

    private static String name(Node node) {
        return node.getLocalName() == null ? "" : node.getLocalName();
    }

    private static String value(Element element, String attribute) {
        return element == null ? "" : element.getAttributeNS(element.getNamespaceURI(), attribute);
    }
}
