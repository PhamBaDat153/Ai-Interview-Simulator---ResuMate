from xai.rationale_verify import find_quote, verify_evidence_spans

CV = "Kỹ sư\nPhát triển API với Spring Boot\nvà PostgreSQL"


def test_exact_quote():
    start, end = find_quote(CV, "Spring Boot")
    assert CV[start:end] == "Spring Boot"


def test_quote_may_span_a_line_break_and_use_other_unicode_form():
    import unicodedata

    assert find_quote(CV, "Spring Boot và PostgreSQL")
    assert find_quote(CV, unicodedata.normalize("NFD", "Phát triển API"))


def test_invented_or_changed_quotes_fail():
    report = verify_evidence_spans([
        {"source": "cv", "text": "Spring Boot"}, {"source": "CV", "text": "spring boot"}, {"source": "CV", "text": "Kafka"},
        {"source": "CV", "text": ""}, {"source": "LETTER", "text": "Spring Boot"}, {"text": "Spring Boot"}], {"CV": CV})
    assert [check.ok for check in report.checks] == [True, False, False, False, False, False]
    assert report.verified == 1 and report.total == 6 and report.rate == 1 / 6


def test_no_quotes_is_not_a_failure():
    assert verify_evidence_spans(None, {}).rate == 1.0
