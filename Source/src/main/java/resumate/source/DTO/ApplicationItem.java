package resumate.source.DTO;

import resumate.source.Model.ApplicationStatus;

/**
 * Một dòng trong danh sách việc đã ứng tuyển của ứng viên.
 */
public record ApplicationItem(Long id, JobCard job, ApplicationStatus status, boolean jobActive, String createdText) {
}
