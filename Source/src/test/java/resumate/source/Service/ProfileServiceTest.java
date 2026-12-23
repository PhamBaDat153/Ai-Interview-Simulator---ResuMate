package resumate.source.Service;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import resumate.source.DTO.ProfileRequest;
import resumate.source.Model.StoredFile;
import resumate.source.Model.UserAccount;
import resumate.source.Repository.UserAccountRepository;

import java.io.ByteArrayOutputStream;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProfileServiceTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 0};

    private final UserAccountRepository users = mock(UserAccountRepository.class);
    private final CloudinaryStorage storage = mock(CloudinaryStorage.class);
    private final ProfileService service = new ProfileService(users, storage, new DocumentInputService());
    private final UserAccount account = new UserAccount();

    @BeforeEach
    void setUp() {
        when(users.findById(1L)).thenReturn(Optional.of(account));
    }

    private MockMultipartFile docx(String name) throws Exception {
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.createParagraph().createRun().setText("Kinh nghiệm Java");
            document.write(out);
            return new MockMultipartFile("file", name, null, out.toByteArray());
        }
    }

    @Test
    void updatesDetailsAndRejectsInvalidPhone() {
        service.update(1L, new ProfileRequest("  An ", "0901 234 567", " "));

        assertThat(account.getDisplayName()).isEqualTo("An");
        assertThat(account.getPhone()).isEqualTo("0901 234 567");
        assertThat(account.getDesiredPosition()).isNull();
        assertThatThrownBy(() -> service.update(1L, new ProfileRequest("An", "abc", "")))
                .hasMessage("Số điện thoại không hợp lệ");
    }

    @Test
    void newAvatarReplacesOldOneOnCloudinary() {
        account.setAvatarPublicId("old");
        when(storage.uploadAvatar(PNG)).thenReturn(new CloudinaryStorage.Avatar("new", "https://img/new"));

        service.updateAvatar(1L, new MockMultipartFile("file", "a.png", "image/png", PNG));

        assertThat(account.getAvatarUrl()).isEqualTo("https://img/new");
        verify(storage).deleteAvatar("old");
    }

    @Test
    void fileThatIsNotAnImageIsRejected() {
        assertThatThrownBy(() -> service.updateAvatar(1L,
                new MockMultipartFile("file", "a.png", "image/png", "<svg onload=x>".getBytes())))
                .hasMessage("Chỉ hỗ trợ ảnh JPG, PNG hoặc WebP");
        verify(storage, never()).uploadAvatar(any());
    }

    @Test
    void savedCvCanBeReadBackLikeAnUploadedFile() throws Exception {
        MockMultipartFile file = docx("C:\\hồ sơ\\CV An.docx");
        when(storage.uploadCv(file.getBytes())).thenReturn("cv-1");
        when(storage.downloadCv("cv-1")).thenReturn(file.getBytes());

        service.updateCv(1L, file);
        StoredFile saved = service.loadCv(1L);

        assertThat(saved.getOriginalFilename()).isEqualTo("CV An.docx");
        assertThat(new DocumentInputService().resolve(null, saved, "CV")).isEqualTo("Kinh nghiệm Java");
    }

    @Test
    void unreadableCvIsNotUploaded() {
        assertThatThrownBy(() -> service.updateCv(1L,
                new MockMultipartFile("file", "cv.txt", null, "CV".getBytes())))
                .hasMessage("Chỉ hỗ trợ file PDF và DOCX");
        verify(storage, never()).uploadCv(any());
    }

    @Test
    void failedUploadKeepsTheOldCv() throws Exception {
        account.setCvPublicId("old");
        when(storage.uploadCv(any())).thenThrow(new IllegalStateException("Không lưu được file"));

        assertThatThrownBy(() -> service.updateCv(1L, docx("cv.docx"))).isInstanceOf(IllegalStateException.class);
        assertThat(account.getCvPublicId()).isEqualTo("old");
        verify(storage, never()).deleteCv(any());
    }
}
