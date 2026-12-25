package resumate.source.Service;

import resumate.source.Model.PlannedQuestion;
import resumate.source.Model.TranscriptTurn;
import resumate.source.Model.TurnRole;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Nhận ra câu hỏi chính đang được hỏi từ lời thoại của người phỏng vấn.
 * Cần thiết vì AI có thể quên gọi công cụ mark_question, khiến tiến độ đứng yên.
 */
final class QuestionTracker {

    // AI được phép diễn đạt lại câu hỏi, nên chỉ cần trùng một phần các từ đặc trưng.
    static final double MIN_OVERLAP = 0.4;
    // Người hướng dẫn giảng giải nhiều nên dễ nhắc tới từ của câu khác: đòi hỏi trùng nhiều hơn.
    static final double COACHING_MIN_OVERLAP = 0.7;
    private static final int MIN_SHARED_WORDS = 3;

    private static final Pattern NOT_A_WORD = Pattern.compile("[^\\p{L}\\p{N}+#]+");

    private static final Set<String> COMMON_WORDS = Set.of(
            "bạn", "em", "anh", "chị", "mình", "tôi", "hãy", "kể", "về", "một", "các", "những", "và", "là",
            "có", "cho", "của", "trong", "ra", "sao", "gì", "nào", "như", "thế", "khi", "không", "được", "đã",
            "với", "này", "đó", "để", "thì", "mà", "hay", "hoặc", "từng", "nếu", "vì", "tại", "ở", "từ",
            "the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with", "you", "your", "how", "what",
            "why", "when", "did", "do", "does", "is", "are", "was", "were", "have", "has", "me", "about",
            "tell", "that", "this", "it", "can", "would", "could", "describe", "explain", "time");

    private QuestionTracker() {
    }

    /**
     * Trả về vị trí câu hỏi hiện tại (từ 0; -1 khi chưa hỏi câu nào). Tiến độ chỉ tiến, không lùi.
     */
    static int currentIndex(List<PlannedQuestion> questions, List<TranscriptTurn> turns, int knownIndex) {
        return currentIndex(questions, turns, knownIndex, MIN_OVERLAP);
    }

    static int currentIndex(List<PlannedQuestion> questions, List<TranscriptTurn> turns, int knownIndex,
                            double minOverlap) {
        List<Set<String>> keywords = distinctiveWords(questions);
        int current = knownIndex;

        for (TranscriptTurn turn : turns) {
            if (turn.getRole() != TurnRole.INTERVIEWER) {
                continue;
            }

            // Lượt nói đầu tiên của người phỏng vấn luôn mở đầu bằng câu hỏi 1.
            current = Math.max(current, 0);
            current = bestMatchAfter(current, keywords, words(turn.getText()), minOverlap);
        }

        return Math.min(current, questions.size() - 1);
    }

    private static int bestMatchAfter(int current, List<Set<String>> keywords, Set<String> spoken,
                                      double minOverlap) {
        int best = current;
        double bestOverlap = 0;

        for (int index = current + 1; index < keywords.size(); index++) {
            Set<String> expected = keywords.get(index);
            long shared = expected.stream().filter(spoken::contains).count();
            double overlap = expected.isEmpty() ? 0 : (double) shared / expected.size();

            if (shared >= MIN_SHARED_WORDS && overlap >= minOverlap && overlap > bestOverlap) {
                best = index;
                bestOverlap = overlap;
            }
        }

        return best;
    }

    /**
     * Các từ chỉ xuất hiện trong một câu hỏi, để không nhầm giữa những câu có cùng chủ đề.
     */
    private static List<Set<String>> distinctiveWords(List<PlannedQuestion> questions) {
        List<Set<String>> all = questions.stream().map(question -> words(question.getQuestion())).toList();
        List<Set<String>> result = new ArrayList<>();

        for (int index = 0; index < all.size(); index++) {
            Set<String> own = new HashSet<>(all.get(index));

            for (int other = 0; other < all.size(); other++) {
                if (other != index) {
                    own.removeAll(all.get(other));
                }
            }

            result.add(own);
        }

        return result;
    }

    private static Set<String> words(String text) {
        Set<String> words = new HashSet<>();

        if (text != null) {
            String normalized = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);

            for (String word : NOT_A_WORD.split(normalized)) {
                if (!word.isEmpty() && !COMMON_WORDS.contains(word)) {
                    words.add(word);
                }
            }
        }

        return words;
    }
}
