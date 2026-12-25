package resumate.source.DTO;

import resumate.source.Model.Company;
import resumate.source.Model.CompanyStatus;
import resumate.source.Model.RoleName;
import resumate.source.Ultilities.VietnamTime;

/**
 * Công ty hiển thị cho chủ công ty và quản trị viên.
 * version là bản đang xem, để quản trị viên không duyệt nhầm bản vừa bị sửa.
 */
public record CompanyView(Long id, String name, String website, String description, CompanyStatus status,
                          String reviewNote, String ownerName, String ownerEmail, String updatedText,
                          long version, boolean approvedBefore) {

    public static CompanyView of(Company company) {
        return new CompanyView(company.getId(), company.getName(), company.getWebsite(), company.getDescription(),
                company.getStatus(), company.getReviewNote(), company.getOwner().getDisplayName(),
                company.getOwner().getEmail(), VietnamTime.format(company.getUpdatedAt()),
                company.getUpdatedAt().toEpochMilli(),
                // Quyền này chỉ có khi công ty được duyệt và mất khi bị từ chối.
                company.getOwner().getRoles().stream().anyMatch(role -> role.getName() == RoleName.RECRUITER));
    }

    public boolean approved() {
        return status == CompanyStatus.APPROVED;
    }
}
