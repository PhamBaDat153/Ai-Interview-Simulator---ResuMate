"""L3: is every quote the model gives really in the text it claims to quote?

The website runs the same check on its side (EvidenceVerifier) and hides quotes that fail; this module is for
/v2/generate metadata, for filtering training data and for the grounding-rate metric.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any, Iterable, Mapping

from textutil import nfc

_SPACE = re.compile(r"\s+")


@dataclass(frozen=True)
class SpanCheck:
    ok: bool
    reason: str = ""
    # Offsets found in the source, which may differ from the ones claimed.
    start: int = -1
    end: int = -1


@dataclass
class GroundingReport:
    checks: list[SpanCheck] = field(default_factory=list)

    @property
    def verified(self) -> int:
        return sum(check.ok for check in self.checks)

    @property
    def total(self) -> int:
        return len(self.checks)

    @property
    def rate(self) -> float:
        return self.verified / self.total if self.total else 1.0


def find_quote(source: str, quote: str) -> tuple[int, int] | None:
    """Exact match after NFC; only the amount of white space may differ (a quote can span a line break)."""
    source, quote = nfc(source), nfc(quote).strip()
    if not quote:
        return None
    position = source.find(quote)
    if position >= 0:
        return position, position + len(quote)
    match = re.search(r"\s+".join(map(re.escape, _SPACE.split(quote))), source)
    return match.span() if match else None


def verify_span(span: Mapping[str, Any], sources: Mapping[str, str]) -> SpanCheck:
    source = {key.upper(): value for key, value in sources.items()}.get(str(span.get("source") or "").upper())
    if source is None:
        return SpanCheck(False, "unknown_source")
    found = find_quote(source, str(span.get("text") or ""))
    return SpanCheck(True, start=found[0], end=found[1]) if found else SpanCheck(False, "not_in_source")


def verify_evidence_spans(spans: Iterable[Mapping[str, Any]] | None, sources: Mapping[str, str]) -> GroundingReport:
    return GroundingReport([verify_span(span, sources) for span in spans or []])
