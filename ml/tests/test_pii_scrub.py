import pytest

from security.pii_scrub import scrub


@pytest.mark.parametrize("value, kind", [
    ("an.nguyen@gmail.com", "EMAIL"), ("an(at)mail(dot)com", "EMAIL"), ("an [at] mail [dot] com", "EMAIL"), ("a.b+c@sub.abc.com.vn", "EMAIL"),
    ("0912 345 678", "PHONE"), ("0912.345.678", "PHONE"), ("+84 912 345 678", "PHONE"), ("(+84) 98-765-4321", "PHONE"),
    ("0389123456", "PHONE"), ("024 3795 1234", "PHONE"), ("(028) 3822 1234", "PHONE"), ("+1 415-555-0132", "PHONE"),
    ("https://github.com/annguyen", "URL"), ("linkedin.com/in/annguyen", "URL"), ("www.annguyen.dev/cv", "URL"),
    ("001203004567", "ID_NUMBER"),
])
def test_formats(value, kind):
    result = scrub(f"Liên hệ: {value}\nKinh nghiệm Java", "CV")
    assert value not in result.text and result.counts == {kind: 1}
    assert f"[{kind}_1]" in result.text


@pytest.mark.parametrize("line, kind", [
    ("CCCD: 001 203 004 567", "ID_NUMBER"), ("Số CMND 123456789", "ID_NUMBER"), ("Passport: B1234567", "ID_NUMBER"),
    ("Ngày sinh: 12/03/2001", "DATE_OF_BIRTH"), ("Sinh ngày 5 tháng 9 năm 1998", "DATE_OF_BIRTH"), ("DOB: March 5, 1990", "DATE_OF_BIRTH"),
    ("Năm sinh: 1999", "DATE_OF_BIRTH"), ("Year of birth: 1999", "DATE_OF_BIRTH"), ("Address: 221B Baker Street, London", "ADDRESS"),
    ("Số 12 ngõ 34 Cầu Giấy, Quận Cầu Giấy, Hà Nội", "ADDRESS"), ("Họ và tên: Trần Thị Bích Ngọc", "NAME"), ("Full name: John Smith", "NAME"),
])
def test_labelled_values(line, kind):
    result = scrub("Hồ sơ ứng viên\n" + line)
    assert result.counts.get(kind) == 1, result.text


@pytest.mark.parametrize("line, left", [
    ("Giới tính: Nữ", "Giới tính: [PRIVATE_1]"), ("- Dân tộc: Kinh", "- Dân tộc: [PRIVATE_1]"), ("Gender:\tFemale", "Gender:\t[PRIVATE_1]"),
    ("Tình trạng hôn nhân: Đã kết hôn, có hai con nhỏ", "Tình trạng hôn nhân: [PRIVATE_1]"), ("Religion: Buddhist | Java", "Religion: [PRIVATE_1] | Java"),
    ("Ngày sinh: 12/03/2001 Giới tính: Nam SĐT: 0912345678", "Ngày sinh: [DATE_OF_BIRTH_1] Giới tính: [PRIVATE_1] SĐT: [PHONE_1]"),
    ("Quê quán: Nam Định, Tôn giáo: Không", "Quê quán: [PRIVATE_1], Tôn giáo: [PRIVATE_2]"), ("Chiều cao: 1m70, cân nặng: 60 kg", "Chiều cao: [PRIVATE_1], cân nặng: [PRIVATE_2]"),
    ("Hà Nội | Nam | Độc thân", "Hà Nội | [PRIVATE_1] | [PRIVATE_2]"), ("Nữ", "[PRIVATE_1]"), ("Backend Developer - Female - 25 years old", "Backend Developer - [PRIVATE_1] - [PRIVATE_2]"),
])
def test_what_nobody_may_be_judged_by_is_hidden(line, left):
    result = scrub("[NAME_1]\n" + line)
    assert result.text == "[NAME_1]\n" + left and scrub(result.text).text == result.text


@pytest.mark.parametrize("line", [
    "Phân tích khách hàng theo giới tính: nam chiếm 60%", "Ứng dụng chăm sóc sức khỏe: đặt lịch khám, nhắc uống thuốc", "Công ty Phương Nam", "Hà Nội, Việt Nam",
    "Single Page Application, REST", "line-height: 1.5; font-weight: 500", "Weight: tối ưu trọng số mô hình", "Quản lý 25 người, 3 dự án"])
def test_the_same_words_in_the_work_itself_stay(line):
    text = "[NAME_1]\nLập trình viên\n" + "\n" * 14 + line
    assert scrub(text).text == text


def test_city_stays_readable_because_matching_needs_it():
    assert scrub("CV\nĐịa chỉ: 12/5 Nguyễn Trãi, Phường 7, Quận 5, TP.HCM").text.endswith("[ADDRESS_1], TP.HCM")


def test_name_in_the_first_line_is_hidden_everywhere():
    result = scrub("NGUYỄN VĂN AN\nBackend Developer\n...\n© Nguyễn Văn An 2024")
    assert result.text.count("[NAME_1]") == 2 and "VĂN" not in result.text and "Văn" not in result.text


@pytest.mark.parametrize("line", ["John Smith", "John Smith | Backend Developer", "CV: John Smith", "Curriculum Vitae - John Smith", "Name:\tJohn Smith\tMobile"])
def test_a_foreign_name_in_the_first_line_is_hidden(line):
    result = scrub(line + "\nJava, Spring Boot")
    assert "Smith" not in result.text and result.counts == {"NAME": 1} and "Spring Boot" in result.text


def test_people_named_as_references_are_hidden():
    text = scrub("[NAME_1]\nKinh nghiệm\nNGƯỜI THAM CHIẾU\nTrần Thị Bình - Trưởng phòng IT\nLê Văn Cường - Giám đốc").text
    assert "Bình" not in text and "Cường" not in text and "Trưởng phòng IT" in text


@pytest.mark.parametrize("text", [
    "Lập trình viên Java",
    "Xử lý 1.200.000 đơn hàng mỗi ngày, doanh thu 500000000 đồng",
    "Lương 15.000.000 - 20.000.000",
    "09/2019 - 05/2022: Công ty ABC",
    "Thời gian: 01/09/2019 đến 30/06/2023",
    "Java 17, Spring Boot 3.2.1, uptime 99.99%, GPA 3.6/4.0",
    "Node.js, ASP.NET, Vue.js, kiến trúc 12-factor",
    "Quản Trị Kinh Doanh\nKế Toán Tổng Hợp\nHồ Chí Minh",
    "Tên dự án: Quản lý kho",
    "Đại học Bách Khoa Hà Nội",
    # A part of a CV that opens with skills instead of a name.
    "Kỹ năng: Java, Spring Boot, PostgreSQL\nXây dựng API bằng Spring Boot", "Skills: Apache Kafka, Ruby on Rails",
    "Machine Learning, Python\nDùng Machine Learning để dự báo", "Power BI | Excel", "Google Ads",
])
def test_ordinary_cv_lines_are_left_alone(text):
    assert scrub(text).text == text


def test_postings_keep_everything_but_contact_details():
    text = "Kế toán\nLiên hệ chị Lan 0912345678, hr@abc.vn\nTòa nhà ABC, 12 đường Láng, Hà Nội\nhttps://abc.vn\nGiới tính: Nữ"
    result = scrub(text, "JD")
    assert result.counts == {"PHONE": 1, "EMAIL": 1}
    # The website warns about demands like this one, so it has to see them.
    assert "12 đường Láng" in result.text and "https://abc.vn" in result.text and "Giới tính: Nữ" in result.text


def test_same_value_same_number_and_line_count_is_kept():
    text = "a@b.com\n0912345678\n\n0912 345 678\r\nc@d.com\n"
    result = scrub(text)
    assert result.text == "[EMAIL_1]\n[PHONE_1]\n\n[PHONE_1]\r\n[EMAIL_2]\n"


def test_scrubbing_twice_changes_nothing():
    once = scrub("Nguyễn Văn An\nan@gmail.com | 0912345678\nĐịa chỉ: 12 ngõ 3 Láng, Hà Nội\nNgày sinh: 01/02/2000")
    twice = scrub(once.text)
    assert twice.text == once.text and not twice.pii_scrubbed


def test_result_never_carries_the_original_value():
    result = scrub("Email: secret.person@gmail.com")
    assert "secret" not in repr(result)
