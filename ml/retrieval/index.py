"""R1: job index with dense + learned-sparse scores.

Searches read one immutable snapshot, so indexing never blocks or half-updates a search. Changes build a new
snapshot and swap the reference. Vectors are saved to disk and reused as long as the posting text is unchanged.
"""

from __future__ import annotations

import json
import os
import shutil
import threading
import time
import weakref
import zlib
from dataclasses import dataclass, replace
from datetime import datetime, timezone
from pathlib import Path
from typing import Iterable, MutableMapping

import numpy as np

from retrieval.coverage import Phrase, RequirementVectors
from retrieval.encoder import SPARSE_SIZE, Encoded, Encoder
from retrieval.job_store import Job, checksum
from textutil import accented, content_words, fold

_ENCODE_BATCH = 64
_SAVE_INTERVAL = 30.0


@dataclass
class Entry:
    job: Job
    content_hash: str
    dense: np.ndarray
    sparse_ids: np.ndarray
    sparse_weights: np.ndarray
    requirements: RequirementVectors
    words: "WordWeights"


@dataclass(frozen=True)
class WordWeights:
    """Words of a posting (with accents, without, and as pairs), weighted by where they appear. For the search box only."""

    ids: np.ndarray
    weights: np.ndarray

    @classmethod
    def of(cls, job: Job) -> "WordWeights":
        found: dict[int, float] = {}
        fields = [(job.description, 0.4), (job.location, 0.7), (job.company, 0.9), *((item.text, 0.9) for item in job.requirements), (job.title, 1.0)]
        for text, weight in fields:
            found_here = content_words(text)
            exact = ["=" + text[start:end].lower() for _, start, end in found_here]
            for key in [word for word, _, _ in found_here] + exact + _pairs(exact):
                found[_word_id(key)] = weight
        return cls(np.fromiter(found.keys(), np.int32, len(found)), np.fromiter(found.values(), np.float32, len(found)))


def _skills(job: Job) -> list[str]:
    return [part for item in job.requirements for part in item.parts]


def _pairs(exact: list[str]) -> list[str]:
    """Neighbouring syllables: most Vietnamese words have two, and "luật" plus "sư" elsewhere is no "luật sư"."""
    return [first + second for first, second in zip(exact, exact[1:]) if not (first + second).isascii()]


def _word_id(word: str) -> int:
    return zlib.crc32(word.encode()) % SPARSE_SIZE


@dataclass(frozen=True)
class Filters:
    location: str | None = None
    level: str | None = None
    salary_min: float | None = None
    only_active: bool = True
    allowed_ids: frozenset[str] | None = None

    def accepts(self, job: Job, now: datetime) -> bool:
        salary = job.salary_max if job.salary_max is not None else job.salary_min
        return ((not self.only_active or job.active(now))
                and (not self.location or fold(self.location) in fold(job.location))
                and (not self.level or self.level.upper() == job.level)
                and (not self.salary_min or salary is not None and salary >= self.salary_min)
                and (self.allowed_ids is None or job.job_id in self.allowed_ids))


@dataclass(frozen=True)
class Hit:
    entry: Entry
    score: float
    dense: float
    sparse: float


class Snapshot:
    def __init__(self, entries: dict[str, Entry]):
        self.entries = entries
        self.rows = list(entries.values())
        self.dense = np.stack([row.dense for row in self.rows]) if self.rows else np.zeros((0, 1), np.float32)
        self.sparse_ids = np.concatenate([row.sparse_ids for row in self.rows]) if self.rows else np.zeros(0, np.int32)
        self.sparse_weights = np.concatenate([row.sparse_weights for row in self.rows]) if self.rows else np.zeros(0, np.float32)
        self.sparse_rows = np.repeat(np.arange(len(self.rows)), [len(row.sparse_ids) for row in self.rows])
        # Sparse scores grow with text length, so they are divided by the norm of both sides.
        self.sparse_norm = np.sqrt(np.bincount(self.sparse_rows, self.sparse_weights ** 2, len(self.rows))) + 1e-9
        self.word_ids = np.concatenate([row.words.ids for row in self.rows]) if self.rows else np.zeros(0, np.int32)
        self.word_weights = np.concatenate([row.words.weights for row in self.rows]) if self.rows else np.zeros(0, np.float32)
        self.word_rows = np.repeat(np.arange(len(self.rows)), [len(row.words.ids) for row in self.rows])
        self.vietnamese = np.array([row.job.vietnamese for row in self.rows], dtype=bool)
        self.checksum = checksum(row.job for row in self.rows)

    def word_match(self, query: str) -> np.ndarray:
        """Share of the query's words that each posting contains; rare words count more.

        Accents count once the query uses any: "phi công" is not "chi phí ... công", but "phi cong" may be anything.
        """
        found = content_words(query)
        if not found or not self.rows:
            return np.zeros(len(self.rows))
        if not accented(query):
            return self._share([word for word, _, _ in found])
        exact = ["=" + query[start:end].lower() for _, start, end in found]
        pairs = _pairs(exact)
        return self._share(exact) * (0.4 + 0.6 * self._share(pairs) if pairs else 1.0)

    def _share(self, words: list[str]) -> np.ndarray:
        ids = np.array(sorted({_word_id(word) for word in words}), dtype=np.int64)
        frequency = np.array([(self.word_ids == word).sum() for word in ids])
        rarity = np.log(1.0 + len(self.rows) / (1.0 + frequency))
        lookup = np.zeros(SPARSE_SIZE, dtype=np.float32)
        lookup[ids] = rarity / rarity.sum()
        return np.bincount(self.word_rows, lookup[self.word_ids] * self.word_weights, len(self.rows))

    def search(self, query: Encoded, filters: Filters, top_k: int, w_dense: float, w_sparse: float, bonus: float = 0.0,
               vietnamese: bool = False) -> list[Hit]:
        """``bonus`` goes to postings in another language than the query, which look less alike than they are."""
        now = datetime.now(timezone.utc)
        rows = np.array([index for index, row in enumerate(self.rows) if filters.accepts(row.job, now)], dtype=np.int64)
        if not len(rows):
            return []

        dense = self.dense @ query.dense
        lookup = np.zeros(SPARSE_SIZE, dtype=np.float32)
        lookup[query.sparse_ids] = query.sparse_weights
        sparse = np.bincount(self.sparse_rows, lookup[self.sparse_ids] * self.sparse_weights, len(self.rows))
        sparse = sparse / (self.sparse_norm * (np.linalg.norm(query.sparse_weights) + 1e-9))

        score = w_dense * dense + w_sparse * sparse + bonus * (self.vietnamese != vietnamese)
        best = rows[np.argsort(-score[rows], kind="stable")[:top_k]]
        return [Hit(self.rows[i], float(score[i]), float(dense[i]), float(sparse[i])) for i in best]


class JobIndex:
    def __init__(self, encoder: Encoder, directory: Path | str | None = None):
        self.encoder = encoder
        self.directory = Path(directory) if directory else None
        self.snapshot = Snapshot({})
        self.version = 0
        # Vectors by requirement wording; an entry disappears with the last posting that uses it.
        self._phrases: MutableMapping[str, Phrase] = weakref.WeakValueDictionary()
        self._write_lock = threading.Lock()
        self._saved_version = 0
        self._saved_at = 0.0

    @property
    def _signature(self) -> str:
        # Raise the number when the text given to the encoder changes.
        return f"{self.encoder.signature}/4"

    # ===================== Changes =====================

    def upsert(self, job: Job) -> bool:
        """Returns False when the same or a newer version is already indexed."""
        with self._write_lock:
            current = self.snapshot.entries.get(job.job_id)
            if current and job.updated_at and current.job.updated_at >= job.updated_at:
                return False
            entries = dict(self.snapshot.entries)
            entries[job.job_id] = self._entries([job])[0]
            self._swap(entries)
            return True

    def delete(self, job_id: str) -> bool:
        with self._write_lock:
            if job_id not in self.snapshot.entries:
                return False
            self._swap({key: value for key, value in self.snapshot.entries.items() if key != job_id})
            return True

    def rebuild(self, jobs: Iterable[Job]) -> None:
        """Replace everything. Only postings with new text are encoded again."""
        with self._write_lock:
            self._swap({entry.job.job_id: entry for entry in self._entries(list({job.job_id: job for job in jobs}.values()))})
            self.save()

    def _swap(self, entries: dict[str, Entry]) -> None:
        self.snapshot = Snapshot(entries)
        self.version += 1

    def _entries(self, jobs: list[Job]) -> list[Entry]:
        known = {entry.content_hash: entry for entry in self.snapshot.rows}
        new = {job.content_hash: job for job in jobs if job.content_hash not in known}
        pending = list(new.values())

        for start in range(0, len(pending), _ENCODE_BATCH):
            batch = pending[start:start + _ENCODE_BATCH]
            texts = self.encoder.encode([job.text for job in batch])
            for job, text, requirements in zip(batch, texts, self._requirements(batch)):
                known[job.content_hash] = Entry(job, job.content_hash, text.dense, text.sparse_ids, text.sparse_weights,
                                                requirements, WordWeights.of(job))

        # Company and location are not part of the hash, so the words are taken again when the posting changed.
        return [replace(known[job.content_hash], job=job, words=known[job.content_hash].words
                        if known[job.content_hash].job == job else WordWeights.of(job)) for job in jobs]

    def _requirements(self, jobs: list[Job]) -> list[RequirementVectors]:
        """Each skill is encoded on its own, so neighbours in the list do not leak into its vectors."""
        wanted = [_skills(job) for job in jobs]
        # Held here as well, because the dictionary alone does not keep them alive.
        vectors = {skill: self._phrases.get(skill) for skills in wanted for skill in skills}
        missing = [skill for skill, phrase in vectors.items() if phrase is None]
        for skill, encoded in zip(missing, self.encoder.encode(missing, tokens=True)):
            vectors[skill] = self._phrases[skill] = Phrase(encoded.tokens, accented(skill))
        return [tuple(vectors[skill] for skill in skills) for skills in wanted]

    # ===================== Reading =====================

    def search(self, query: Encoded, filters: Filters = Filters(), *, top_k: int = 100, w_dense: float = 0.7,
               w_sparse: float = 0.3, bonus: float = 0.0, vietnamese: bool = False) -> list[Hit]:
        return self.snapshot.search(query, filters, top_k, w_dense, w_sparse, bonus, vietnamese)

    def get(self, job_id: str) -> Entry | None:
        return self.snapshot.entries.get(job_id)

    def entry(self, job: Job) -> Entry:
        """Any posting with its vectors, without storing it. Text that is already indexed is not encoded again."""
        return self._entries([job])[0]

    def stats(self) -> dict[str, object]:
        snapshot = self.snapshot
        now = datetime.now(timezone.utc)
        languages: dict[str, int] = {}
        for row in snapshot.rows:
            languages[row.job.language or "unknown"] = languages.get(row.job.language or "unknown", 0) + 1
        return {"count_total": len(snapshot.rows), "count_active": sum(row.job.active(now) for row in snapshot.rows),
                "by_language": languages, "checksum": snapshot.checksum, "index_version": str(self.version)}

    # ===================== Disk =====================

    def save_if_due(self) -> None:
        """Called after small changes; writes at most once per interval."""
        if time.monotonic() - self._saved_at >= _SAVE_INTERVAL and self._write_lock.acquire(blocking=False):
            try:
                self.save()
            finally:
                self._write_lock.release()

    def save(self) -> None:
        snapshot, version = self.snapshot, self.version
        if self.directory is None or version == self._saved_version:
            return

        name = f"{int(time.time() * 1000)}-{version}"
        target = self.directory / name
        target.mkdir(parents=True)
        rows = snapshot.rows
        phrases = {id(phrase): phrase for row in rows for phrase in row.requirements}
        position = {key: index for index, key in enumerate(phrases)}
        filled = [phrase.tokens for phrase in phrases.values() if len(phrase.tokens)]
        (target / "jobs.jsonl").write_text(
            "".join(json.dumps(row.job.to_dict(), ensure_ascii=False) + "\n" for row in rows), encoding="utf-8")
        np.savez(target / "vectors.npz", dense=snapshot.dense.astype(np.float32), sparse_ids=snapshot.sparse_ids,
                 sparse_weights=snapshot.sparse_weights, sparse_sizes=np.array([len(row.sparse_ids) for row in rows], np.int64),
                 tokens=np.concatenate(filled).astype(np.float16) if filled else np.zeros((0, 1), np.float16),
                 phrase_sizes=np.array([len(phrase.tokens) for phrase in phrases.values()], np.int64),
                 requirement_phrases=np.array([position[id(phrase)] for row in rows for phrase in row.requirements], np.int64),
                 requirement_counts=np.array([len(row.requirements) for row in rows], np.int64))
        (target / "meta.json").write_text(json.dumps({"signature": self._signature, "version": version}), encoding="utf-8")

        # The pointer file is replaced in one step, so a crash leaves the previous index usable.
        pointer = self.directory / "CURRENT.tmp"
        pointer.write_text(name, encoding="utf-8")
        os.replace(pointer, self.directory / "CURRENT")
        self._saved_version, self._saved_at = version, time.monotonic()

        for old in self.directory.iterdir():
            if old.is_dir() and old.name != name and (old / "meta.json").is_file():
                shutil.rmtree(old, ignore_errors=True)

    def load(self) -> bool:
        """Load the saved index if it was built with the same encoder."""
        if self.directory is None or not (self.directory / "CURRENT").is_file():
            return False

        source = self.directory / (self.directory / "CURRENT").read_text(encoding="utf-8").strip()
        try:
            meta = json.loads((source / "meta.json").read_text(encoding="utf-8"))
            if meta["signature"] != self._signature:
                return False
            jobs = [Job.from_dict(json.loads(line)) for line in (source / "jobs.jsonl").read_text(encoding="utf-8").splitlines()]
            with np.load(source / "vectors.npz") as data:
                sparse_ends = np.cumsum(data["sparse_sizes"])
                requirement_ends = np.cumsum(data["requirement_counts"])
                used = data["requirement_phrases"]
                dense, ids, weights = data["dense"], data["sparse_ids"], data["sparse_weights"]
                tokens = np.split(data["tokens"].astype(np.float32), np.cumsum(data["phrase_sizes"])[:-1]) if len(used) else []
                wording = dict(zip(used.tolist(), (skill for job in jobs for skill in _skills(job))))
                phrases = [Phrase(rows, accented(wording[index])) for index, rows in enumerate(tokens)]
        except (OSError, KeyError, ValueError):
            return False

        entries = {}
        for row, job in enumerate(jobs):
            sparse = slice(sparse_ends[row - 1] if row else 0, sparse_ends[row])
            requirements = tuple(phrases[index] for index in used[requirement_ends[row - 1] if row else 0:requirement_ends[row]])
            self._phrases.update(zip(_skills(job), requirements))
            entries[job.job_id] = Entry(job, job.content_hash, dense[row], ids[sparse], weights[sparse], requirements, WordWeights.of(job))
        with self._write_lock:
            self.snapshot = Snapshot(entries)
            self.version = self._saved_version = int(meta["version"])
        return True
