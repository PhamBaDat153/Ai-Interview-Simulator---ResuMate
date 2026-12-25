import pytest

from textutil import blank, fold, mostly_vietnamese, nfc, phrases, segments, words


def test_fold_keeps_length_so_offsets_stay_valid():
    text = nfc("Đặng Thùy: C++/.NET ½ ﬁ İstanbul 中文")
    assert len(fold(text)) == len(text)
    assert fold("Đường Nguyễn Huệ") == "duong nguyen hue"


def test_words_keep_technical_names_together():
    assert [word for word, _, _ in words("C++, C#, Node.js và CI/CD")] == ["c++", "c#", "node.js", "va", "ci/cd"]


def test_segments_split_lines_sentences_and_bullets():
    text = "Kỹ năng:\n- Java\n• SQL • Docker\nLàm API. Viết test; sửa lỗi"
    assert [text[start:end] for start, end in segments(text)] == [
        "Kỹ năng:", "Java", "SQL", "Docker", "Làm API.", "Viết test;", "sửa lỗi"]


def test_blank_keeps_length_and_line_breaks():
    assert blank("ab\ncd ef", [(1, 5)]) == "a \n   ef"[:8]
    assert blank("ab\ncd", [(0, 5)]).count("\n") == 1


def test_language_guess():
    assert mostly_vietnamese("Lập trình viên có kinh nghiệm với Java")
    assert not mostly_vietnamese("Senior engineer in Đà Nẵng with eight years of experience building backend services in Java")


@pytest.mark.parametrize("text, wanted", [
    ("Java, Spring Boot, Git", ["Java", "Spring Boot", "Git"]), ("Ngôn ngữ: Java / Go", ["Java", "Go"]),
    ("PostgreSQL (JSONB, partitioning), Kafka", ["PostgreSQL (JSONB, partitioning)", "Kafka"]),
    ("Tối ưu truy vấn PostgreSQL, giảm thời gian báo cáo từ 12 giây xuống 2 giây", ["Tối ưu truy vấn PostgreSQL, giảm thời gian báo cáo từ 12 giây xuống 2 giây"]),
    ("KINH NGHIỆM LÀM VIỆC\nKỹ năng:\n- SQL", ["SQL"]), ("Tiếng Anh", ["Tiếng Anh"]), ("", [])])
def test_phrases_take_lists_apart_and_skip_headings(text, wanted):
    assert [text[start:end] for start, end in phrases(text)] == wanted
