package resumate.source.DTO;

import java.util.List;

/**
 * Một tin được gợi ý theo CV, kèm lời giải thích. score từ 0 đến 100.
 */
public record RecommendedJob(JobCard card, int score, MatchView match) {

    public record Result(List<RecommendedJob> jobs, boolean piiScrubbed, boolean injectionFlagged) {
    }
}
