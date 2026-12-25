package resumate.source.Model;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.Length;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Tin tuyển dụng. Nội dung lưu ở đây đã qua bước quét an toàn của dịch vụ ML.
 */
@Entity
@Table(name = "job_postings", indexes = {
        @Index(name = "idx_job_status_expires", columnList = "status, expires_at"),
        @Index(name = "idx_job_company", columnList = "company_id")})
@Getter
@Setter
@NoArgsConstructor
public class JobPosting {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // null với dữ liệu mô phỏng.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "company_id")
    private Company company;

    @Column(nullable = false, length = 160)
    private String companyName;

    @Column(nullable = false, length = 200)
    private String title;

    // Dùng chung cấp độ với phần phỏng vấn để điền sẵn khi luyện tập theo tin này.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "job_level", nullable = false, length = 20)
    private InterviewLevel level;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private EmploymentType employmentType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private WorkMode workMode;

    @Column(nullable = false, length = 120)
    private String location;

    // Đồng mỗi tháng; null = thỏa thuận.
    private Long salaryMin;

    private Long salaryMax;

    @Column(nullable = false, length = Length.LONG32)
    private String description;

    @ElementCollection
    @CollectionTable(name = "job_requirements", joinColumns = @JoinColumn(name = "job_id"))
    @OrderColumn(name = "position")
    @BatchSize(size = 50)
    private List<JobRequirement> requirements = new ArrayList<>();

    // Ngôn ngữ của tin.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "content_language", nullable = false, length = 10)
    private InterviewLanguage language;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private JobStatus status = JobStatus.DRAFT;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private JobSource source = JobSource.PLATFORM;

    // Mã trong bộ dữ liệu mô phỏng, để nạp lại nhiều lần không bị trùng.
    @Column(unique = true, length = 80)
    private String externalSeedId;

    // Nội dung có đoạn trông như chỉ dẫn dành cho AI: phải có người duyệt.
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean injectionFlagged;

    // Lý do chờ duyệt hoặc bị từ chối, hiện cho nhà tuyển dụng.
    @Column(length = 500)
    private String reviewNote;

    // Gợi ý gốc của AI (JSON), lưu tách khỏi yêu cầu cuối cùng để biết nhà tuyển dụng đã sửa gì.
    @Column(length = Length.LONG32)
    private String aiSuggestion;

    private Instant publishedAt;

    private Instant expiresAt;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    /**
     * Tin còn hiện cho người tìm việc: đang tuyển và chưa hết hạn.
     */
    public boolean isActive(Instant now) {
        return status == JobStatus.PUBLISHED && expiresAt != null && expiresAt.isAfter(now);
    }

    public boolean isOwnedBy(Long userId) {
        return company != null && company.isOwnedBy(userId);
    }

    public boolean isSynthetic() {
        return source == JobSource.SYNTHETIC_SEED;
    }

    /**
     * Làm tròn đến mili giây để giá trị đọc lại từ cơ sở dữ liệu giống hệt, vì mã đối chiếu
     * giữa cơ sở dữ liệu và chỉ mục tìm kiếm được tính từ thời điểm này.
     */
    public void touch() {
        updatedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    public void moveTo(JobStatus next) {
        if (!status.canBecome(next)) {
            throw new IllegalArgumentException("Tin đang ở trạng thái \"" + status.getLabel()
                    + "\" nên không chuyển sang \"" + next.getLabel() + "\" được");
        }

        status = next;
    }
}
