"""R2: how much of each job requirement the CV shows, and which CV phrase shows it (XAI layer L1).

For a requirement r and a CV phrase k, S(r, k) is the mean over the tokens of r of their best cosine similarity
within k, plus a constant when one of them is Vietnamese and the other is not. The coverage of r is
sigmoid((max_k S(r, k) - midpoint) / scale): the probability, fitted on the dev split, that the CV shows r. The score is
the weighted mean over requirements, so it splits exactly into one contribution per requirement: the explanation is the
computation, not a story told afterwards.

A requirement that lists several skills ("Java, Spring Boot") is compared skill by skill; its coverage is their mean, or
the best one when the posting says "or". One that also asks for years of experience is half about the skill and half about
the years, as far as the CV shows how many there are.

Phrases are encoded one by one: in a CV encoded as a whole every token absorbs its surroundings, and shown and
missing skills become much harder to tell apart. The same holds for lists of skills, see textutil.phrases.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Sequence

import numpy as np

from retrieval.encoder import Encoder
from retrieval.job_store import NICE, Requirement
from retrieval.level import years_of_experience
from textutil import accented, phrases


@dataclass(frozen=True)
class CoverageConfig:
    # Similarity at which "shown" and "not shown" are equally likely, and how sharply that changes. Fitted per encoder.
    midpoint: float = 0.6
    scale: float = 0.06
    # The same skill looks this much less alike when requirement and CV name it in different languages. Without it, people
    # who do not write their CV in the language of the posting seem to know less than they do.
    other_language: float = 0.0
    # A missing "nice to have" should cost less than a missing "must have".
    nice_weight: float = 0.5
    # Below this a requirement is listed as a gap. The website uses the same number (MatchView.COVERED).
    covered: float = 0.6


@dataclass(frozen=True, eq=False)
class Phrase:
    """A skill that postings ask for. Postings with the same wording hold the same object."""

    tokens: np.ndarray
    accented: bool


# Every part of every requirement of a posting.
RequirementVectors = Sequence[Phrase]


@dataclass
class CvVectors:
    text: str
    # Offsets of the phrases that have tokens, and the index of the first token of each.
    segments: list[tuple[int, int]]
    starts: np.ndarray
    tokens: np.ndarray
    # One flag per phrase.
    accented: np.ndarray
    # Years of experience, None when the CV does not say.
    years: float | None = None

    @classmethod
    def encode(cls, texts: list[str], encoder: Encoder) -> list["CvVectors"]:
        parts = [phrases(text) for text in texts]
        encoded = iter(encoder.encode([text[start:end] for text, spans in zip(texts, parts) for start, end in spans], tokens=True))
        result = []

        for text, spans in zip(texts, parts):
            rows = [(span, vectors.tokens) for span, vectors in zip(spans, [next(encoded) for _ in spans]) if len(vectors.tokens)]
            sizes = [len(tokens) for _, tokens in rows]
            result.append(cls(text, [span for span, _ in rows], np.cumsum([0, *sizes[:-1]]) if rows else np.zeros(0, np.int64),
                              np.concatenate([tokens for _, tokens in rows]) if rows else np.zeros((0, 1), np.float32),
                              np.array([accented(text[start:end]) for (start, end), _ in rows], dtype=bool), years_of_experience(text)))
        return result

    def plus(self, added: RequirementVectors) -> "CvVectors":
        """The same CV with more phrases, for counterfactuals."""
        known, extra = [self.tokens] if len(self.tokens) else [], [phrase.tokens for phrase in added]
        sizes = [len(tokens) for tokens in [*known, *extra]]
        starts = np.cumsum([0, *sizes[:-1]])
        return CvVectors(self.text, [*self.segments, *[(0, 0)] * len(added)], np.concatenate([self.starts, starts[len(known):]]).astype(np.int64),
                         np.concatenate([*known, *extra]),
                         np.concatenate([self.accented, np.array([phrase.accented for phrase in added], dtype=bool)]), self.years)


@dataclass
class CoverageItem:
    requirement: Requirement
    # Offsets of the requirement in "\n".join(requirement texts).
    start: int
    end: int
    coverage: float
    contribution: float
    # Best supporting CV phrase.
    cv_start: int | None
    cv_end: int | None
    # Skills of a requirement with several skills that the CV does not show.
    missing: tuple[str, ...] = ()
    # What the years of experience left of the coverage.
    experience: float = 1.0

    @property
    def skill(self) -> float:
        """Coverage of the skill alone, whatever the years."""
        return self.coverage / self.experience


@dataclass
class CoverageResult:
    score: float
    items: list[CoverageItem]
    years: float | None = None


def similarities(vectors: RequirementVectors, cv: CvVectors, config: CoverageConfig) -> np.ndarray:
    """S(r, k): parts of requirements x CV phrases."""
    sizes = np.array([len(phrase.tokens) for phrase in vectors], dtype=np.int64)
    result = np.zeros((len(vectors), max(len(cv.starts), 1)), dtype=np.float32)
    filled = np.flatnonzero(sizes)
    if not len(filled) or not len(cv.tokens):
        return result

    products = np.concatenate([vectors[row].tokens for row in filled]) @ cv.tokens.T
    by_token = np.maximum.reduceat(products, cv.starts, axis=1)
    first = np.append(0, np.cumsum(sizes[filled])[:-1])
    other_language = np.array([vectors[row].accented for row in filled])[:, None] != cv.accented
    result[filled] = np.add.reduceat(by_token, first, axis=0) / sizes[filled][:, None] + config.other_language * other_language
    return result


def best_similarities(postings: Sequence[RequirementVectors], cv: CvVectors, config: CoverageConfig) -> list[np.ndarray]:
    """max_k S(r, k) for the requirement parts of many postings. Wording they share ("Java") is compared once."""
    position: dict[int, int] = {}
    unique: list[Phrase] = []
    for vectors in postings:
        for phrase in vectors:
            if position.setdefault(id(phrase), len(unique)) == len(unique):
                unique.append(phrase)

    best = similarities(unique, cv, config).max(axis=1)
    return [best[[position[id(phrase)] for phrase in vectors]] for vectors in postings]


def probability(similarity: np.ndarray, config: CoverageConfig) -> np.ndarray:
    return 1.0 / (1.0 + np.exp((config.midpoint - similarity) / config.scale))


def _weights(requirements: tuple[Requirement, ...], config: CoverageConfig) -> np.ndarray:
    return np.array([config.nice_weight if item.kind == NICE else 1.0 for item in requirements])


def experience(requirements: tuple[Requirement, ...], years: float | None) -> np.ndarray:
    """1.0 for enough years, 0.5 for none at all. Years that the CV does not state are not held against anybody."""
    if years is None:
        return np.ones(len(requirements))
    return np.array([(1.0 + min(1.0, years / item.years)) / 2 if item.years else 1.0 for item in requirements])


def _by_requirement(requirements: tuple[Requirement, ...], shown: np.ndarray, years: float | None) -> np.ndarray:
    """From the parts to the requirements."""
    if len(shown) != len(requirements):
        sizes = np.array([len(item.parts) for item in requirements])
        starts = np.append(0, np.cumsum(sizes)[:-1])
        shown = np.where([item.either for item in requirements], np.maximum.reduceat(shown, starts), np.add.reduceat(shown, starts) / sizes)
    return shown * experience(requirements, years)


def coverage_score(requirements: tuple[Requirement, ...], best: np.ndarray, config: CoverageConfig, years: float | None = None) -> float:
    """Score of one posting from its best similarities, without the explanation."""
    if not requirements:
        return 0.0
    weight = _weights(requirements, config)
    return float(_by_requirement(requirements, probability(best, config), years) @ weight / weight.sum())


def explain_coverage(requirements: tuple[Requirement, ...], vectors: RequirementVectors, cv: CvVectors,
                     config: CoverageConfig) -> CoverageResult:
    if not requirements:
        return CoverageResult(0.0, [])

    matrix = similarities(vectors, cv, config)
    shown = probability(matrix.max(axis=1), config)
    match, enough = _by_requirement(requirements, shown, cv.years), experience(requirements, cv.years)
    weight = _weights(requirements, config)
    contribution = match * weight / weight.sum()

    items = []
    offset = first = 0
    for index, requirement in enumerate(requirements):
        rows = range(first, first + len(requirement.parts))
        # The part that the CV shows best is the one that is quoted.
        best = matrix[max(rows, key=lambda row: shown[row])]
        start, end = cv.segments[int(best.argmax())] if best.max() > 0 and cv.segments else (None, None)
        missing = tuple(part for part, row in zip(requirement.parts, rows) if shown[row] < config.covered)
        items.append(CoverageItem(requirement=requirement, start=offset, end=offset + len(requirement.text),
                                  coverage=float(match[index]), contribution=float(contribution[index]), cv_start=start, cv_end=end,
                                  missing=missing if len(rows) > 1 and not requirement.either else (), experience=float(enough[index])))
        offset += len(requirement.text) + 1
        first = rows.stop

    return CoverageResult(float(contribution.sum()), items, cv.years)
