package resumate.source.Model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.Length;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * CV dùng để tìm việc và ứng tuyển. Chỉ lưu bản chữ đã ẩn thông tin cá nhân, không lưu file gốc.
 * Khác với CV mặc định trong hồ sơ (file gốc trên Cloudinary, chỉ chủ tài khoản xem được).
 */
@Entity
@Table(name = "candidate_cvs")
@Getter
@Setter
@NoArgsConstructor
public class CandidateCv {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", unique = true)
    private UserAccount user;

    @Column(nullable = false, length = Length.LONG32)
    private String scrubbedText;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "content_language", nullable = false, length = 10)
    private InterviewLanguage language;

    // Số lượng thông tin đã ẩn theo loại, ví dụ "2 email, 1 số điện thoại".
    @Column(length = 255)
    private String hiddenSummary;

    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean injectionFlagged;

    // Đồng ý lưu CV để dùng tính năng tìm việc (bắt buộc).
    @Column(nullable = false)
    private Instant consentAt;

    // Đồng ý cho nhóm nghiên cứu dùng bản đã ẩn thông tin cá nhân (tùy chọn); null = không đồng ý.
    private Instant researchConsentAt;

    @Column(nullable = false)
    private Instant updatedAt;
}
