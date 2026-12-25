package resumate.source.Ultilities;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorN;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor;
import org.apache.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

import java.awt.Color;
import java.awt.Rectangle;
import java.awt.TexturePaint;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Duration;
import java.util.List;

/**
 * Lấy phần chữ của PDF mà người mở file nhìn thấy. Chữ quá nhỏ, trong suốt, nằm ngoài trang hoặc trùng màu với nền
 * thường là từ khóa hay chỉ dẫn giấu cho máy đọc, nên bị bỏ.
 *
 * <p>Để biết nền ở mỗi chỗ, trang được vẽ lại mà không có chữ. Nhờ vậy tiêu đề trắng trên nền màu vẫn được giữ.
 * Chữ nằm sau một tấm hình thì không phát hiện được.
 */
final class VisiblePdfText extends PDFTextStripper {

    private static final double MIN_POINTS = 2;
    private static final double MIN_OPACITY = 0.1;
    // Ba thành phần màu đều lệch dưới 10% thì mắt không tách được chữ khỏi nền.
    private static final int SAME_COLOR = 26;
    private static final double MIN_CONTRASTING_AREA = 0.2;
    // Từ chân chữ tới đỉnh chữ hoa, tính theo cỡ chữ.
    private static final float CAP_HEIGHT = 0.7f;

    private final Backdrop backdrop;
    private BufferedImage page;
    private boolean lastVisible = true;

    private VisiblePdfText(PDDocument document) {
        backdrop = new Backdrop(document);
        // PDFTextStripper bỏ qua màu chữ nếu không khai báo các lệnh này.
        addOperator(new SetNonStrokingColor(this));
        addOperator(new SetNonStrokingColorN(this));
        addOperator(new SetNonStrokingColorSpace(this));
        addOperator(new SetNonStrokingDeviceCMYKColor(this));
        addOperator(new SetNonStrokingDeviceGrayColor(this));
        addOperator(new SetNonStrokingDeviceRGBColor(this));
    }

    static String of(PDDocument document) throws IOException {
        return new VisiblePdfText(document).getText(document);
    }

    @Override
    public void processPage(PDPage content) throws IOException {
        page = backdrop.of(getCurrentPageNo() - 1);
        super.processPage(content);
    }

    /**
     * Bên trong nhóm, độ trong suốt được tính lại từ đầu, nên phải xem độ trong suốt của cả nhóm ở đây.
     */
    @Override
    public void showTransparencyGroup(PDTransparencyGroup group) throws IOException {
        if (getGraphicsState().getNonStrokeAlphaConstant() >= MIN_OPACITY) {
            super.showTransparencyGroup(group);
        }
    }

    @Override
    protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement) throws IOException {
        // Dấu tiếng Việt có khi là một ký tự riêng không có bề rộng: đi cùng chữ đứng trước.
        if (displacement.getX() != 0) {
            lastVisible = isVisible(matrix, displacement.getX());
        }

        if (lastVisible) {
            super.showGlyph(matrix, font, code, displacement);
        }
    }

    private boolean isVisible(Matrix matrix, float width) {
        PDGraphicsState state = getGraphicsState();

        if (matrix.getScalingFactorY() < MIN_POINTS || state.getNonStrokeAlphaConstant() < MIN_OPACITY) {
            return false;
        }

        if (page == null) {
            return true;
        }

        Rectangle area = area(matrix, width);

        if (area.isEmpty()) {
            return false;
        }

        RenderingMode mode = state.getTextState().getRenderingMode();

        // Bản scan có một lớp chữ trong suốt nằm đè lên ảnh: chữ này chỉ thật khi bên dưới có gì để đọc.
        if (mode == RenderingMode.NEITHER) {
            return contrasting(area, page.getRGB(area.x, area.y)) > 0;
        }

        if (!mode.isFill()) {
            return true;
        }

        try {
            return contrasting(area, state.getNonStrokingColor().toRGB()) >= MIN_CONTRASTING_AREA;
        } catch (IOException | RuntimeException exception) {
            // Chữ tô bằng hoa văn không có một màu để so.
            return true;
        }
    }

    /**
     * Khung của chữ trên hình vẽ lại, cắt theo mép trang.
     */
    private Rectangle area(Matrix matrix, float width) {
        PDRectangle crop = getCurrentPage().getCropBox();
        int rotation = Math.floorMod(getCurrentPage().getRotation(), 360);
        boolean sideways = rotation == 90 || rotation == 270;
        double scale = page.getWidth() / (double) (sideways ? crop.getHeight() : crop.getWidth());
        Rectangle2D box = null;

        for (float[] corner : new float[][]{{0, 0}, {width, 0}, {0, CAP_HEIGHT}, {width, CAP_HEIGHT}}) {
            Point2D.Float point = matrix.transformPoint(corner[0], corner[1]);
            double x = point.x - crop.getLowerLeftX();
            double y = point.y - crop.getLowerLeftY();
            Rectangle2D dot = switch (rotation) {
                case 90 -> new Rectangle2D.Double(y, x, 0, 0);
                case 180 -> new Rectangle2D.Double(crop.getWidth() - x, y, 0, 0);
                case 270 -> new Rectangle2D.Double(crop.getHeight() - y, crop.getWidth() - x, 0, 0);
                default -> new Rectangle2D.Double(x, crop.getHeight() - y, 0, 0);
            };
            box = box == null ? dot : box.createUnion(dot);
        }

        return new Rectangle2D.Double(box.getX() * scale, box.getY() * scale, Math.max(1, box.getWidth() * scale), Math.max(1, box.getHeight() * scale))
                .getBounds().intersection(new Rectangle(page.getWidth(), page.getHeight()));
    }

    /**
     * Phần của khung có màu khác hẳn màu đã cho.
     */
    private double contrasting(Rectangle area, int rgb) {
        int different = 0;

        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                int other = page.getRGB(x, y);

                if (Math.abs((rgb >> 16 & 255) - (other >> 16 & 255)) >= SAME_COLOR
                        || Math.abs((rgb >> 8 & 255) - (other >> 8 & 255)) >= SAME_COLOR
                        || Math.abs((rgb & 255) - (other & 255)) >= SAME_COLOR) {
                    different++;
                }
            }
        }

        return different / (double) (area.width * area.height);
    }

    /**
     * Vẽ trang mà không có chữ. File do người lạ gửi nên ảnh không được giải mã, chỉ đánh dấu bằng ô bàn cờ (khác với
     * mọi màu chữ), và cả file chỉ được vẽ trong vài giây.
     */
    private static final class Backdrop extends PDFRenderer {

        private static final float MAX_SIDE = 1000;
        private static final long TIME_LIMIT = Duration.ofSeconds(3).toNanos();
        private static final TexturePaint CHECKERBOARD = checkerboard();

        private final long start = System.nanoTime();

        private Backdrop(PDDocument document) {
            super(document);
        }

        /**
         * null khi không vẽ được: lúc đó chữ nào cũng coi là nhìn thấy.
         */
        private BufferedImage of(int index) {
            PDRectangle size = document.getPage(index).getCropBox();
            float scale = Math.min(1, MAX_SIDE / Math.max(size.getWidth(), size.getHeight()));

            try {
                return renderImage(index, scale, ImageType.RGB);
            } catch (IOException | RuntimeException exception) {
                return null;
            }
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            return new PageDrawer(parameters) {
                @Override
                protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
                    if (System.nanoTime() - start > TIME_LIMIT) {
                        throw new IllegalStateException("Trang quá phức tạp");
                    }

                    super.processOperator(operator, operands);
                }

                @Override
                protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement) {
                }

                @Override
                public void drawImage(PDImage image) {
                    setClip();
                    getGraphics().setPaint(CHECKERBOARD);
                    getGraphics().fill(getGraphicsState().getCurrentTransformationMatrix().createAffineTransform()
                            .createTransformedShape(new Rectangle2D.Double(0, 0, 1, 1)));
                }
            };
        }

        private static TexturePaint checkerboard() {
            BufferedImage tile = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
            tile.setRGB(0, 0, Color.WHITE.getRGB());
            tile.setRGB(1, 1, Color.WHITE.getRGB());
            return new TexturePaint(tile, new Rectangle(2, 2));
        }
    }
}
