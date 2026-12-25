package resumate.source.Service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Bản trước có phần tuyển dụng. Trang web không dùng các bảng của phần đó nữa nhưng cũng không tự xóa chúng,
 * nên CSDL cũ còn CV, hồ sơ ứng tuyển và công ty gắn với tài khoản. Lớp này xóa chúng cùng dữ liệu của người dùng;
 * thiếu bước này thì khóa ngoại còn chặn việc xóa tài khoản. CSDL mới không có các bảng này nên không phải làm gì.
 */
@Component
public class OldRecruitingData {

    private static final String JOBS_OF_USER =
            "(select id from job_postings where company_id in (select id from companies where owner_id = ?))";

    private final JdbcTemplate jdbc;

    public OldRecruitingData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void deleteCandidateDataOf(Long userId) {
        delete("job_applications", "candidate_id = ?", userId);
        delete("candidate_cvs", "user_id = ?", userId);
    }

    /**
     * Công ty, mọi tin của công ty và hồ sơ ứng tuyển vào các tin đó.
     */
    void deleteCompanyOf(Long userId) {
        delete("job_applications", "job_id in " + JOBS_OF_USER, userId);
        delete("job_requirements", "job_id in " + JOBS_OF_USER, userId);
        delete("job_postings", "company_id in (select id from companies where owner_id = ?)", userId);
        delete("companies", "owner_id = ?", userId);
    }

    private void delete(String table, String condition, Long userId) {
        // Chạy được trên cả H2 và MySQL 8.
        List<String> found = jdbc.queryForList("""
                select table_name from information_schema.tables
                where table_schema = schema() and lower(table_name) = ?""", String.class, table);

        if (!found.isEmpty()) {
            jdbc.update("delete from " + table + " where " + condition, userId);
        }
    }
}
