package resumate.source.DTO;

import resumate.source.Model.JobStatus;

/**
 * Một dòng trong danh sách tin của nhà tuyển dụng.
 */
public record RecruiterJobItem(JobCard card, JobStatus status, boolean active, String reviewNote, long applicants) {
}
