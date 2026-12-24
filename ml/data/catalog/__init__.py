"""Bilingual skill catalog: the single source behind synthetic jobs, CVs and their labels."""

from __future__ import annotations

from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path
from typing import Any

FOLDER = Path(__file__).resolve().parent
LEVELS = ("intern", "fresher", "junior", "middle", "senior", "lead")


@dataclass(frozen=True)
class Skill:
    id: str
    vi: str
    en: str
    aliases: tuple[str, ...]
    evidence_vi: str
    evidence_en: str

    def name(self, language: str) -> str:
        return self.vi if language == "vi" else self.en

    def evidence(self, language: str) -> str:
        return self.evidence_vi if language == "vi" else self.evidence_en

    def names(self, language: str) -> list[str]:
        """The canonical name and the aliases that make sense in this language."""
        marked = [alias for alias in self.aliases if not alias.isascii()]
        plain = [alias for alias in self.aliases if alias.isascii()]
        return [self.name(language), *plain, *(marked if language == "vi" else [])]


@lru_cache(maxsize=1)
def skills() -> dict[str, Skill]:
    result = {}
    for line in (FOLDER / "skills.psv").read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        key, vi, en, aliases, evidence_vi, evidence_en = (part.strip() for part in line.split("|"))
        if key in result:
            raise ValueError(f"skills.psv: trùng mã {key}")
        result[key] = Skill(key, vi, en, tuple(item.strip() for item in aliases.split(";") if item.strip()),
                            evidence_vi, evidence_en)
    return result


@lru_cache(maxsize=1)
def occupations() -> dict[str, dict[str, Any]]:
    import yaml

    result = yaml.safe_load((FOLDER / "occupations.yaml").read_text(encoding="utf-8"))
    unknown = {skill for item in result.values() for skill in item["skills"] + item["common"]} - set(skills())
    unknown |= {name for item in result.values() for name in item["related"]} - set(result)
    if unknown:
        raise ValueError(f"occupations.yaml nhắc tới mã không tồn tại: {sorted(unknown)}")
    return result
