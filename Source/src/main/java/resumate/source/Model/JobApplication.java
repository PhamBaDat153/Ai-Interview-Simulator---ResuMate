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
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.Length;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Hồ sơ ứng tuyển. Giữ bản sao CV (đã ẩn thông tin cá nhân) và kết quả đối chiếu tại thời điểm nộp,
 * nên ứng viên sửa CV sau đó không làm thay đổi hồ sơ đã nộp.
 */
@Entity
@Table(name = "job_applications", uniqueConstraints =
        @UniqueConstraint(name = "uk_application_job_candidate", columnNames = {"job_id", "candidate_id"}))
@Getter
@Setter
@NoArgsConstructor
public class JobApplication {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_id")
    private JobPosting job;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "candidate_id")
    private UserAccount candidate;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private ApplicationStatus status = ApplicationStatus.SUBMITTED;

    @Column(nullable = false, length = Length.LONG32)
    private String cvText;

    // Mức khớp 0-100; null khi dịch vụ AI chưa đối chiếu.
    private Integer matchScore;

    // RankedCandidatesResponse.Item dạng JSON: điểm thành phần và lời giải thích.
    @Column(length = Length.LONG32)
    private String matchSnapshot;

    // Phiên bản mô hình đã chấm. Điểm của hai phiên bản không so được với nhau.
    @Column(length = 120)
    private String matchModel;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;
}
