package resumate.source.Ultilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ContactDetailsTest {

    @Test
    void hidesWhatIdentifiesAPersonAndKeepsTheRest() {
        String cv = """
                Nguyễn Văn An
                an.nguyen+cv@gmail.com | 0912 345 678 | an.nguyen+cv@gmail.com
                CCCD: 012345678901
                Lập trình viên Java, 3 năm kinh nghiệm (2021 - 2024)
                """;

        assertThat(ContactDetails.hide(cv)).isEqualTo("""
                Nguyễn Văn An
                [EMAIL_1] | [PHONE_1] | [EMAIL_1]
                CCCD: [ID_NUMBER_1]
                Lập trình viên Java, 3 năm kinh nghiệm (2021 - 2024)
                """);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0912345678", "0912.345.678", "091-234-5678", "+84 912 345 678", "(+84) 912 345 678", "+84912345678", "84912345678",
            "(024) 3825 1234", "02838251234", "+1 415 555 2671", "+84 (0)912 345 678"})
    void recognisesTheUsualWaysToWriteAPhoneNumber(String phone) {
        assertThat(ContactDetails.hide("Điện thoại: " + phone + ", Hà Nội")).isEqualTo("Điện thoại: [PHONE_1], Hà Nội");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2019 - 2023", "01/2020 - 12/2022", "Doanh thu 1.200.000.000 đồng", "Tăng 30%, từ 0.75 lên 0.92", "GPA 3.6/4.0",
            "Xử lý 20000000 bản ghi", "Mã dự án 1234567", "Java 8, 11, 17, 21", "Chứng chỉ số 2023-0912"})
    void leavesOtherNumbersAlone(String text) {
        assertThat(ContactDetails.hide(text)).isEqualTo(text);
    }

    @Test
    void hidesWhatNobodyMayBeJudgedBy() {
        assertThat(ContactDetails.hide("""
                Ngày sinh: 12/03/2001 Giới tính: Nữ SĐT: 0912345678
                Tình trạng hôn nhân: Đã kết hôn, có hai con nhỏ
                Dân tộc: Kinh   Tôn giáo: Không
                Gender: Male | Marital status: Single
                Ứng dụng chăm sóc sức khỏe: đặt lịch khám
                Quản lý hồ sơ dân tộc thiểu số
                """)).isEqualTo("""
                Ngày sinh: [PRIVATE_1] Giới tính: [PRIVATE_2] SĐT: [PHONE_1]
                Tình trạng hôn nhân: [PRIVATE_3]
                Dân tộc: [PRIVATE_4]   Tôn giáo: [PRIVATE_5]
                Gender: [PRIVATE_6] | Marital status: [PRIVATE_7]
                Ứng dụng chăm sóc sức khỏe: đặt lịch khám
                Quản lý hồ sơ dân tộc thiểu số
                """);
    }

    @Test
    void sentenceAfterThePhoneNumberIsNotSwallowed() {
        assertThat(ContactDetails.hide("0912345678 5 năm kinh nghiệm")).isEqualTo("[PHONE_1] 5 năm kinh nghiệm");
        assertThat(ContactDetails.hide(null)).isNull();
    }
}
