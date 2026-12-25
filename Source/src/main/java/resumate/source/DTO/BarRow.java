package resumate.source.DTO;

import resumate.source.Ultilities.Numbers;

/**
 * Một thanh ngang; width tính bằng phần trăm của thanh dài nhất.
 */
public record BarRow(String label, String width, String value) {

    public static BarRow of(String label, double amount, double max, String value) {
        return new BarRow(label, max <= 0 ? "0" : Numbers.css(100 * amount / max), value);
    }
}
