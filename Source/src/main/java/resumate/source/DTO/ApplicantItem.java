package resumate.source.DTO;

import resumate.source.Model.ApplicationStatus;

import java.util.List;

/**
 * Hồ sơ ứng tuyển nhìn từ phía nhà tuyển dụng. Tên và email chỉ có khi hồ sơ đã vào vòng sau.
 */
public record ApplicantItem(Long id, String label, String email, ApplicationStatus status, Integer matchScore,
                            MatchView match, List<String> warnings, String createdText, String cvText, Long jobId,
                            String jobTitle) {
}
