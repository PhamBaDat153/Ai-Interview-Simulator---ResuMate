package resumate.source.Ultilities;

import java.net.InetAddress;
import java.util.HexFormat;

/**
 * Địa chỉ dùng để nhận ra một khách. Người dùng IPv6 thường có cả dải /64 và đổi địa chỉ tùy ý trong đó,
 * nên chỉ phần mạng được tính.
 */
public final class IpNetwork {

    private static final int IPV6_BYTES = 16;

    private IpNetwork() {
    }

    public static String of(String ip) {
        try {
            byte[] address = InetAddress.ofLiteral(ip).getAddress();
            return address.length == IPV6_BYTES ? HexFormat.of().formatHex(address, 0, IPV6_BYTES / 2) : ip;
        } catch (IllegalArgumentException exception) {
            return ip;
        }
    }
}
