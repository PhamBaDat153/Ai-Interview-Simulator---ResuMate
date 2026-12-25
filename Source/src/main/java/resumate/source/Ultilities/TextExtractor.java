package resumate.source.Ultilities;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

/**
 * Lấy phần chữ của file PDF và DOCX. File do người lạ tải lên nên được kiểm tra theo nội dung, có giới hạn kích thước,
 * và chữ bị giấu khỏi mắt người đọc bị bỏ qua (thường là chỉ dẫn dành cho AI).
 */
public final class TextExtractor {

    static final int MAX_PDF_PAGES = 30;
    // Một file nén 5MB có thể bung ra rất lớn.
    private static final long MAX_UNZIPPED_ENTRY_BYTES = 50L * 1024 * 1024;
    private static final int PDF_HEADER_WINDOW = 1024;

    static {
        ZipSecureFile.setMaxEntrySize(MAX_UNZIPPED_ENTRY_BYTES);
    }

    private TextExtractor() {
    }

    // ===================== PDF =====================

    public static String extractTextFromPdf(MultipartFile file) {
        byte[] content = read(file, "PDF");
        String header = new String(content, 0, Math.min(content.length, PDF_HEADER_WINDOW), StandardCharsets.ISO_8859_1);

        if (!header.contains("%PDF-")) {
            throw new IllegalArgumentException("File này không phải PDF. Hãy xuất lại từ phần mềm soạn CV.");
        }

        try (PDDocument document = Loader.loadPDF(content)) {
            if (document.getNumberOfPages() > MAX_PDF_PAGES) {
                throw new IllegalArgumentException("File PDF quá dài (tối đa " + MAX_PDF_PAGES + " trang)");
            }

            return cleanText(VisiblePdfText.of(document));
        } catch (InvalidPasswordException exception) {
            throw new IllegalArgumentException("File PDF có mật khẩu. Hãy gỡ mật khẩu rồi thử lại.", exception);
        } catch (IOException exception) {
            throw new IllegalArgumentException("Không thể đọc nội dung file PDF", exception);
        }
    }

    // ===================== DOCX =====================

    public static String extractTextFromDocx(MultipartFile file) {
        byte[] content = read(file, "DOCX");

        if (content.length < 4 || content[0] != 'P' || content[1] != 'K') {
            throw new IllegalArgumentException("File này không phải DOCX. Hãy lưu lại ở định dạng .docx trong Word.");
        }

        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(content))) {
            return cleanText(VisibleDocxText.of(document));
        } catch (IOException | RuntimeException exception) {
            // POI báo file hỏng bằng nhiều loại RuntimeException khác nhau.
            throw new IllegalArgumentException("Không thể đọc nội dung file DOCX", exception);
        }
    }

    // ===================== Dùng chung =====================

    private static byte[] read(MultipartFile file, String type) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File " + type + " không được để trống");
        }

        try {
            return file.getBytes();
        } catch (IOException exception) {
            throw new IllegalArgumentException("Không thể đọc nội dung file " + type, exception);
        }
    }

    private static String cleanText(String text) {
        // Nhiều file PDF tách dấu tiếng Việt khỏi chữ cái; NFC ghép lại để tìm kiếm và so khớp đúng.
        return Normalizer.normalize(text, Normalizer.Form.NFC)
                .replaceAll("\\r\\n?", "\n")
                // Ký tự không nhìn thấy: ký tự rỗng, khoảng trắng độ rộng 0, ký tự đổi chiều chữ.
                .replaceAll("[\\x00\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF]", "")
                .replaceAll("[ \\t\\u00A0]+", " ")
                .replaceAll(" *\\n *", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }
}
