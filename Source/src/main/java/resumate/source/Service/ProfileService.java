package resumate.source.Service;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import resumate.source.DTO.ProfileRequest;
import resumate.source.Model.AccountPrincipal;
import resumate.source.Model.StoredFile;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.UserAccountRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.regex.Pattern;

import static resumate.source.Service.AccountService.require;

/**
 * Thông tin cá nhân, ảnh đại diện và CV mặc định của người dùng.
 */
@Service
public class ProfileService {

    private static final long MAX_AVATAR_BYTES = 2L * 1024 * 1024;
    private static final long MAX_CV_BYTES = 5L * 1024 * 1024;
    private static final int MAX_FILE_NAME_LENGTH = 200;
    private static final Pattern PHONE = Pattern.compile("\\+?[0-9][0-9 .-]{7,18}");

    private final UserAccountRepository users;
    private final CloudinaryStorage storage;
    private final DocumentInputService documentInputService;

    public ProfileService(UserAccountRepository users,
                          CloudinaryStorage storage,
                          DocumentInputService documentInputService) {
        this.users = users;
        this.storage = storage;
        this.documentInputService = documentInputService;
    }

    public boolean isStorageEnabled() {
        return storage.isEnabled();
    }

    public void update(Long userId, ProfileRequest request) {
        String name = trim(request.getDisplayName());
        String phone = trim(request.getPhone());
        String position = trim(request.getDesiredPosition());

        require(!name.isEmpty(), "Vui lòng nhập tên của bạn");
        require(name.length() <= AccountService.MAX_NAME_LENGTH,
                "Tên tối đa " + AccountService.MAX_NAME_LENGTH + " ký tự");
        require(phone.isEmpty() || PHONE.matcher(phone).matches(), "Số điện thoại không hợp lệ");
        require(position.length() <= 120, "Vị trí mong muốn tối đa 120 ký tự");

        UserAccount account = account(userId);
        account.setDisplayName(name);
        account.setPhone(phone.isEmpty() ? null : phone);
        account.setDesiredPosition(position.isEmpty() ? null : position);
        users.save(account);
    }

    // ===================== Ảnh đại diện =====================

    public void updateAvatar(Long userId, MultipartFile file) {
        require(file != null && !file.isEmpty(), "Hãy chọn một ảnh");
        require(file.getSize() <= MAX_AVATAR_BYTES, "Ảnh vượt quá dung lượng tối đa 2MB");

        byte[] content = read(file);
        require(isImage(content), "Chỉ hỗ trợ ảnh JPG, PNG hoặc WebP");

        CloudinaryStorage.Avatar avatar = storage.uploadAvatar(content);
        replaceAvatar(userId, avatar.publicId(), avatar.url());
    }

    public void removeAvatar(Long userId) {
        replaceAvatar(userId, null, null);
    }

    private void replaceAvatar(Long userId, String publicId, String url) {
        UserAccount account = account(userId);
        String oldPublicId = account.getAvatarPublicId();
        account.setAvatarPublicId(publicId);
        account.setAvatarUrl(url);
        users.save(account);
        storage.deleteAvatar(oldPublicId);
    }

    /**
     * Nhận dạng theo nội dung vì tên file và Content-Type do người gửi tự khai.
     */
    private static boolean isImage(byte[] content) {
        String head = new String(content, 0, Math.min(12, content.length), StandardCharsets.ISO_8859_1);

        return head.startsWith("\u0089PNG")
                || head.startsWith("\u00ff\u00d8\u00ff")
                || (head.startsWith("RIFF") && head.endsWith("WEBP"));
    }

    // ===================== CV mặc định =====================

    public void updateCv(Long userId, MultipartFile file) {
        require(file != null && !file.isEmpty(), "Hãy chọn file CV");
        require(file.getSize() <= MAX_CV_BYTES, "File CV vượt quá dung lượng tối đa 5MB");
        // Chỉ nhận file đọc được nội dung, để lúc dùng không bị lỗi.
        documentInputService.resolve(null, file, "CV");

        replaceCv(userId, storage.uploadCv(read(file)), shortFileName(file.getOriginalFilename()));
    }

    public void removeCv(Long userId) {
        replaceCv(userId, null, null);
    }

    private void replaceCv(Long userId, String publicId, String fileName) {
        UserAccount account = account(userId);
        String oldPublicId = account.getCvPublicId();
        account.setCvPublicId(publicId);
        account.setCvFileName(fileName);
        account.setCvUploadedAt(publicId == null ? null : Instant.now());
        users.save(account);
        storage.deleteCv(oldPublicId);
    }

    public StoredFile loadCv(Long userId) {
        UserAccount account = account(userId);
        require(account.getCvPublicId() != null, "Bạn chưa lưu CV mặc định");
        return new StoredFile(account.getCvFileName(), storage.downloadCv(account.getCvPublicId()));
    }

    public String readText(StoredFile file) {
        return documentInputService.resolve(null, file, "CV");
    }

    /**
     * CV mặc định của người đang đăng nhập, dùng khi đánh giá CV hoặc tạo buổi phỏng vấn.
     */
    public StoredFile loadCurrentUserCv() {
        return loadCv(AccountPrincipal.current()
                .orElseThrow(() -> new IllegalArgumentException("Hãy đăng nhập để dùng CV đã lưu"))
                .getUserId());
    }

    /**
     * Rút gọn tên file nhưng giữ phần mở rộng, vì phần này quyết định cách đọc nội dung.
     */
    private static String shortFileName(String fileName) {
        String name = fileName.substring(Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\')) + 1);

        return name.length() <= MAX_FILE_NAME_LENGTH
                ? name
                : name.substring(0, MAX_FILE_NAME_LENGTH - 5) + name.substring(name.lastIndexOf('.'));
    }

    private UserAccount account(Long userId) {
        return users.findById(userId).orElseThrow();
    }

    private static byte[] read(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException exception) {
            throw new IllegalStateException("Không đọc được file. Vui lòng thử lại.", exception);
        }
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
