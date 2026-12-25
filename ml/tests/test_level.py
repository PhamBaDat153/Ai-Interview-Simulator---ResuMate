from datetime import date

import pytest

from retrieval.level import level_fit, years_of_experience, years_wanted

TODAY = date(2026, 12, 24)


@pytest.mark.parametrize("text, years", [
    ("Lập trình viên với 3 năm kinh nghiệm Java", 3), ("5+ years of professional experience", 5), ("Kinh nghiệm: 2 năm", 2),
    ("KINH NGHIỆM LÀM VIỆC\nCông ty A (01/2023 - 01/2025)\nCông ty B (01/2024 - 01/2026)", 3),
    ("WORK EXPERIENCE\nA (2022 - present)", 4.9),
    ("Sinh viên năm cuối, đang tìm vị trí thực tập", 0), ("Fresh graduate looking for a first job", 0),
    ("HỌC VẤN\nĐại học Mẫu (2018 - 2022)", None), ("Yêu công việc, thích đọc sách", None), ("Dự án chạy 99 năm kinh nghiệm", None)])
def test_years_are_read_only_when_the_cv_says_so(text, years):
    found = years_of_experience(text, TODAY)
    assert found is None if years is None else found == pytest.approx(years, abs=0.1)


@pytest.mark.parametrize("requirement, years", [
    ("Từ 2 năm kinh nghiệm Java", 2), ("3-5 years of experience in SQL", 3), ("5+ years' experience", 5), ("Kinh nghiệm kế toán tối thiểu 10 năm", 10),
    ("Dưới 1 năm kinh nghiệm", 0), ("Less than 2 years of experience", 0), ("Có kinh nghiệm với Java", 0), ("Cam kết làm việc tối thiểu 2 năm", 0),
    ("Sinh viên năm 3, 4", 0), ("Java", 0)])
def test_years_that_a_requirement_asks_for(requirement, years):
    assert years_wanted(requirement) == years


def test_only_distant_levels_cost_something():
    assert [level_fit(0, level, 0.15).factor for level in ("INTERN", "FRESHER", "JUNIOR", "MIDDLE", "SENIOR")] == pytest.approx([1, 1, 1, 0.85, 0.7])
    assert [level_fit(6, level, 0.15).factor for level in ("INTERN", "FRESHER", "JUNIOR", "MIDDLE", "SENIOR", "LEAD")] == pytest.approx([0.55, 0.7, 0.85, 1, 1, 1])
    assert level_fit(None, "SENIOR", 0.15) is None and level_fit(3, "", 0.15) is None
