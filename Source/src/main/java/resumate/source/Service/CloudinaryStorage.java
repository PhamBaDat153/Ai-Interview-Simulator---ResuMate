package resumate.source.Service;

import com.cloudinary.Cloudinary;
import com.cloudinary.Transformation;
import com.cloudinary.Uploader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Lưu ảnh đại diện và CV mặc định trên Cloudinary.
 * Ảnh đại diện công khai; CV chứa thông tin cá nhân nên chỉ máy chủ tải được, bằng URL có chữ ký.
 */
@Service
public class CloudinaryStorage {

    private static final Logger log = LoggerFactory.getLogger(CloudinaryStorage.class);

    private static final int TIMEOUT_SECONDS = 30;
    private static final int AVATAR_SIZE = 256;
    private static final Map<?, ?> AVATAR = Map.of("resource_type", "image");
    private static final Map<String, Object> CV = Map.of("resource_type", "raw", "type", "authenticated");

    // null khi chưa cấu hình CLOUDINARY_URL.
    private final Cloudinary cloudinary;
    private final Uploader uploader;
    private final ServiceStatus status;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public CloudinaryStorage(@Value("${resumate.cloudinary.url:}") String url, ServiceStatus status) {
        this.status = status;

        if (url.isBlank()) {
            this.cloudinary = null;
            this.uploader = null;
            return;
        }

        this.cloudinary = new Cloudinary(url.trim());
        this.cloudinary.config.secure = true;
        this.cloudinary.config.timeout = TIMEOUT_SECONDS;
        this.uploader = cloudinary.uploader();
    }

    public boolean isEnabled() {
        return cloudinary != null;
    }

    public record Avatar(String publicId, String url) {
    }

    /**
     * Ảnh được cắt vuông và thu nhỏ trước khi lưu (đồng thời bỏ dữ liệu vị trí chụp trong ảnh gốc).
     */
    public Avatar uploadAvatar(byte[] content) {
        Map<?, ?> result = upload(content, Map.of(
                "public_id", "resumate/avatars/" + UUID.randomUUID(),
                "resource_type", "image",
                "transformation", new Transformation<>()
                        .width(AVATAR_SIZE).height(AVATAR_SIZE).crop("fill").gravity("face")));

        return new Avatar((String) result.get("public_id"), (String) result.get("secure_url"));
    }

    public String uploadCv(byte[] content) {
        return (String) upload(content, Map.of(
                "public_id", "resumate/cvs/" + UUID.randomUUID(),
                "resource_type", CV.get("resource_type"),
                "type", CV.get("type"))).get("public_id");
    }

    public byte[] downloadCv(String publicId) {
        requireEnabled();

        try {
            String url = cloudinary.privateDownload(publicId, "", new HashMap<>(CV));
            HttpResponse<byte[]> response = httpClient.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(TIMEOUT_SECONDS)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());

            if (response.statusCode() != 200) {
                throw new IOException("Cloudinary trả về mã " + response.statusCode());
            }

            status.report(ServiceStatus.Service.STORAGE, true);
            return response.body();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Không tải được CV đã lưu. Vui lòng thử lại.", exception);
        } catch (Exception exception) {
            status.report(ServiceStatus.Service.STORAGE, false);
            log.error("Không tải được CV từ Cloudinary", exception);
            throw new IllegalStateException("Không tải được CV đã lưu. Vui lòng thử lại.", exception);
        }
    }

    public void deleteAvatar(String publicId) {
        delete(publicId, AVATAR);
    }

    public void deleteCv(String publicId) {
        delete(publicId, CV);
    }

    private Map<?, ?> upload(byte[] content, Map<String, Object> options) {
        requireEnabled();

        try {
            Map<?, ?> result = uploader.upload(content, new HashMap<>(options));
            status.report(ServiceStatus.Service.STORAGE, true);
            return result;
        } catch (IOException | RuntimeException exception) {
            status.report(ServiceStatus.Service.STORAGE, false);
            log.error("Không tải được file lên Cloudinary", exception);
            throw new IllegalStateException("Không lưu được file. Vui lòng thử lại.", exception);
        }
    }

    /**
     * Lỗi khi xóa file cũ chỉ ghi log, vì thao tác của người dùng đã thành công.
     */
    private void delete(String publicId, Map<?, ?> options) {
        if (publicId == null || !isEnabled()) {
            return;
        }

        try {
            uploader.destroy(publicId, new HashMap<>(options));
        } catch (IOException | RuntimeException exception) {
            log.warn("Không xóa được file {} trên Cloudinary", publicId, exception);
        }
    }

    private void requireEnabled() {
        if (!isEnabled()) {
            throw new IllegalStateException("Chức năng lưu file chưa được cấu hình");
        }
    }
}
