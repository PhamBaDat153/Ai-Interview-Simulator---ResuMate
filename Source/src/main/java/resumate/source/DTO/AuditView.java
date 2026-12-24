package resumate.source.DTO;

import java.util.List;

public record AuditView(String chartTitle, List<AuditBucket> buckets,
                        List<AuditItem> items, long total, int page, int totalPages) {
}
