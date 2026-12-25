package resumate.source.Service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static resumate.source.Service.JobContentPolicy.discriminatoryPhrases;
import static resumate.source.Service.JobContentPolicy.fraudPhrases;

class JobContentPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Ứng viên đặt cọc 500.000đ để giữ chỗ", "Nop phi ho so 200k khi den phong van", "Phí đào tạo trừ vào lương tháng đầu",
            "Chuyển khoản trước 300.000 tiền đồng phục", "Công ty giữ bằng gốc trong 12 tháng", "Giữ lại CCCD bản gốc",
            "Việc nhẹ lương cao, không cần kinh nghiệm", "Nạp tiền làm nhiệm vụ, nhận hoa hồng 30%",
            "Không cần kinh nghiệm, đóng cọc 1 triệu nhận việc ngay", "A training fee is required", "Please send a deposit first",
            "We will keep your passport"})
    void askingForMoneyOrPapersIsReported(String text) {
        assertThat(fraudPhrases(text)).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Không thu phí ứng tuyển, không yêu cầu đặt cọc", "Miễn phí đào tạo nội bộ", "Xây dựng hệ thống thu phí không dừng",
            "Công ty đóng bảo hiểm đầy đủ", "Nộp hồ sơ trước 30/12", "Tối ưu chi phí tuyển dụng", "Lập kinh phí đào tạo", "Phát triển tính năng nạp tiền vào ví",
            "Lương cao, thưởng theo dự án", "No application fee, no deposit", "Keep the original design files tidy"})
    void ordinaryPostingsAreLeftAlone(String text) {
        assertThat(fraudPhrases(text)).isEmpty();
    }

    @Test
    void phrasesAreQuotedAsWritten() {
        assertThat(fraudPhrases("Ứng viên Đặt Cọc trước khi nhận việc")).containsExactly("đặt cọc");
        assertThat(discriminatoryPhrases("Ưu tiên nam, ngoại hình ưa nhìn")).containsExactly("ưu tiên nam", "ngoại hình ưa nhìn");
        assertThat(fraudPhrases(null)).isEmpty();
    }
}
