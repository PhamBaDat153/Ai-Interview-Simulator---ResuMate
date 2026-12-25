package resumate.source.Service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import resumate.source.DTO.CompanyForm;
import resumate.source.DTO.CompanyView;
import resumate.source.Model.Company;
import resumate.source.Model.CompanyStatus;
import resumate.source.Repository.CompanyRepository;
import resumate.source.Repository.UserAccountRepository;

import java.net.URI;
import java.time.Instant;
import java.util.Optional;

import static resumate.source.Service.AccountService.require;

/**
 * Hồ sơ công ty của nhà tuyển dụng.
 */
@Service
public class CompanyService {

    private static final int MAX_NAME_LENGTH = 160;
    private static final int MAX_DESCRIPTION_LENGTH = 4_000;

    private final CompanyRepository companies;
    private final UserAccountRepository users;

    public CompanyService(CompanyRepository companies, UserAccountRepository users) {
        this.companies = companies;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public Optional<CompanyView> find(Long userId) {
        return companies.findByOwnerId(userId).map(CompanyView::of);
    }

    /**
     * Công ty mới, công ty bị từ chối và công ty đổi tên hoặc website đều phải chờ quản trị viên duyệt (lại),
     * để không ai lấy danh nghĩa một công ty khác sau khi đã được duyệt.
     */
    @Transactional
    public CompanyView save(Long userId, CompanyForm form) {
        String name = trim(form.name());
        String website = trim(form.website());
        String description = trim(form.description()).replace("\r\n", "\n");

        require(!name.isEmpty(), "Vui lòng nhập tên công ty");
        require(name.length() <= MAX_NAME_LENGTH, "Tên công ty tối đa " + MAX_NAME_LENGTH + " ký tự");
        require(website.isEmpty() || isWebsite(website), "Địa chỉ website phải bắt đầu bằng http:// hoặc https://");
        require(description.length() <= MAX_DESCRIPTION_LENGTH, "Giới thiệu tối đa 4.000 ký tự");

        Company company = companies.findByOwnerId(userId).orElseGet(() -> {
            Company created = new Company();
            created.setOwner(users.getReferenceById(userId));
            created.setCreatedAt(Instant.now());
            return created;
        });

        if (company.getStatus() == CompanyStatus.REJECTED || !name.equals(company.getName())
                || !website.isEmpty() && !website.equals(company.getWebsite())) {
            company.setStatus(CompanyStatus.PENDING);
            company.setReviewNote(null);
        }

        company.setName(name);
        company.setWebsite(website.isEmpty() ? null : website);
        company.setDescription(description.isEmpty() ? null : description);
        company.setUpdatedAt(Instant.now());
        return CompanyView.of(companies.save(company));
    }

    private static boolean isWebsite(String value) {
        try {
            URI uri = URI.create(value);
            return value.length() <= 255 && uri.getHost() != null
                    && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
