package resumate.source.DTO;

import java.util.List;

/**
 * Một trang kết quả tìm việc. aiUnavailable: không tìm theo từ khóa được nên đang hiện tin mới nhất.
 */
public record JobSearchResult(List<JobCard> jobs, long total, int page, int totalPages, boolean aiUnavailable) {
}
