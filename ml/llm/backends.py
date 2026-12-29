"""Where answers come from: an OpenAI-compatible server, a model loaded in this process, or canned text for tests."""

from __future__ import annotations

import hashlib
import json
import threading
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any, Protocol

from llm.prompts import Message, schema, shorten
from settings import MODEL_REVISIONS, ROOT, Settings


class LlmError(Exception):
    """Base class; the message is safe to log because it never contains prompt text."""


class ModelUnavailable(LlmError):
    def __init__(self, message: str, status: int | None = None):
        super().__init__(message)
        # HTTP status of the model server, when it answered at all.
        self.status = status


class PromptTooLong(LlmError):
    pass


class Backend(Protocol):
    name: str
    model: str

    def generate(self, task: str, messages: list[Message], *, retry: bool = False) -> str: ...

    def info(self) -> dict[str, Any]: ...


def load_backend(settings: Settings) -> Backend:
    if settings.llm_backend == "stub":
        from llm.stub import StubBackend

        return StubBackend()
    if settings.llm_backend == "openai":
        return OpenAiBackend(settings)
    if settings.llm_backend == "transformers":
        return TransformersBackend(settings)
    raise ValueError(f"ML_LLM_BACKEND không hợp lệ: {settings.llm_backend}")


# Structured scoring should be repeatable; an interviewer may vary its wording a little.
TEMPERATURE = {"interview_turn": 0.6, "coach_turn": 0.4, "interview_plan": 0.5, "interview_simulation": 0.9}


def temperature(task: str, retry: bool) -> float:
    return 0.0 if retry else TEMPERATURE.get(task, 0.1)


# ===================== OpenAI-compatible server =====================


class OpenAiBackend:
    """Ollama, vLLM, llama.cpp server or LM Studio. They enforce the JSON schema while generating."""

    name = "openai"
    # Vietnamese text in the Qwen2.5 tokenizer; deliberately low so that estimates err towards "too long".
    chars_per_token = 2.4

    def __init__(self, settings: Settings):
        if not settings.llm_model:
            raise ValueError("Cần đặt ML_LLM_MODEL, ví dụ qwen2.5:7b")
        self.model = settings.llm_model
        self.settings = settings
        self.url = settings.llm_base_url.rstrip("/")
        self._knows_schemas = True

    def generate(self, task: str, messages: list[Message], *, retry: bool = False) -> str:
        settings = self.settings
        budget = settings.llm_context - settings.llm_max_output - 64
        fitted = shorten(messages, self._estimate, budget)
        if fitted is None:
            raise PromptTooLong("prompt does not fit the context window")

        body = {"model": self.model, "messages": [{"role": message.role, "content": message.text} for message in fitted],
                "temperature": temperature(task, retry), "max_tokens": settings.llm_max_output}
        constrained = {"type": "json_schema", "json_schema": {"name": task, "strict": True, "schema": _portable(schema(task))}}
        try:
            reply = self._post("/chat/completions", body | {"response_format": constrained if self._knows_schemas else {"type": "json_object"}})
        except ModelUnavailable as error:
            if error.status != 400 or not self._knows_schemas:
                raise
            # Some servers only know plain JSON mode. The prompt describes the format and every answer is checked anyway.
            reply = self._post("/chat/completions", body | {"response_format": {"type": "json_object"}})
            self._knows_schemas = False
        self._check_not_cut(reply.get("usage") or {}, fitted)
        return str(reply["choices"][0]["message"]["content"] or "")

    def _estimate(self, text: str) -> int:
        return int(len(text) / self.chars_per_token) + 1

    @staticmethod
    def _check_not_cut(usage: dict[str, Any], messages: list[Message]) -> None:
        """Ollama silently drops the start of long prompts when its context is small (4,096 tokens by default)."""
        read = usage.get("prompt_tokens")
        characters = sum(len(message.text) for message in messages)
        if read and characters > 4000 and read < characters / 8:
            raise ModelUnavailable("the model server cut the prompt; raise its context length "
                                   "(Ollama: OLLAMA_CONTEXT_LENGTH=16384)")

    def _post(self, path: str, body: dict[str, Any]) -> dict[str, Any]:
        headers = {"Content-Type": "application/json"}
        if self.settings.llm_api_key:
            headers["Authorization"] = f"Bearer {self.settings.llm_api_key}"
        request = urllib.request.Request(self.url + path, json.dumps(body).encode(), headers, method="POST")

        try:
            with urllib.request.urlopen(request, timeout=self.settings.llm_timeout) as response:
                return json.loads(response.read())
        except urllib.error.HTTPError as error:
            raise ModelUnavailable(f"model server answered {error.code} for {self.model}", error.code) from None
        except (OSError, ValueError) as error:
            raise ModelUnavailable(f"model server at {self.url} is not answering ({type(error).__name__})") from None

    def info(self) -> dict[str, Any]:
        try:
            with urllib.request.urlopen(urllib.request.Request(self.url + "/models"), timeout=2) as response:
                names = [item.get("id") for item in json.loads(response.read()).get("data") or []]
        except (OSError, ValueError):
            return {"ready": False, "server": self.url}
        return {"ready": self.model in names, "server": self.url}


def _portable(node: Any) -> Any:
    """Drop annotations that some grammar compilers reject."""
    if isinstance(node, dict):
        return {key: _portable(value) for key, value in node.items() if key not in ("$schema", "$id", "title") or isinstance(value, dict)}
    return [_portable(item) for item in node] if isinstance(node, list) else node


# ===================== Model in this process =====================


class TransformersBackend:
    """Qwen2.5 in 4-bit with an optional LoRA adapter. Slower than vLLM or Ollama, but needs nothing else running."""

    name = "transformers"

    def __init__(self, settings: Settings):
        import torch
        from transformers import AutoModelForCausalLM, AutoTokenizer, BitsAndBytesConfig

        from retrieval.encoder import model_folder

        if not settings.llm_model:
            raise ValueError("Cần đặt ML_LLM_MODEL")
        self.settings = settings
        self.model = settings.llm_model + (_adapter_name(ROOT / settings.llm_adapter) if settings.llm_adapter else "")
        folder = model_folder(settings.llm_model, MODEL_REVISIONS.get(settings.llm_model))
        cuda = torch.cuda.is_available()
        dtype = torch.bfloat16 if cuda and torch.cuda.is_bf16_supported() else torch.float32

        self.tokenizer = AutoTokenizer.from_pretrained(folder)
        quantization = BitsAndBytesConfig(load_in_4bit=True, bnb_4bit_quant_type="nf4", bnb_4bit_use_double_quant=True,
                                          bnb_4bit_compute_dtype=dtype) if cuda else None
        self.net = AutoModelForCausalLM.from_pretrained(folder, dtype=dtype, quantization_config=quantization,
                                                        device_map={"": 0} if cuda else None)
        if settings.llm_adapter:
            from peft import PeftModel

            self.net = PeftModel.from_pretrained(self.net, ROOT / settings.llm_adapter)
        self.net.eval()
        self.grammars = _Grammars(self.tokenizer, self.net.config.vocab_size)
        self.lock = threading.Lock()

    def generate(self, task: str, messages: list[Message], *, retry: bool = False) -> str:
        import torch
        from transformers import StoppingCriteria, StoppingCriteriaList

        settings = self.settings
        fitted = shorten(messages, lambda text: len(self.tokenizer(text, add_special_tokens=False)["input_ids"]),
                         settings.llm_context - settings.llm_max_output - 64)
        if fitted is None:
            raise PromptTooLong("prompt does not fit the context window")

        ids = self.tokenizer.apply_chat_template([{"role": message.role, "content": message.text} for message in fitted],
                                                 add_generation_prompt=True, return_tensors="pt", return_dict=True).to(self.net.device)
        heat = temperature(task, retry)
        deadline = time.monotonic() + settings.llm_timeout

        class Deadline(StoppingCriteria):
            def __call__(self, input_ids, scores, **kwargs):
                return time.monotonic() > deadline

        with self.lock, torch.inference_mode():
            output = self.net.generate(**ids, max_new_tokens=settings.llm_max_output, do_sample=heat > 0,
                                       temperature=heat or None, top_p=0.9 if heat else None, top_k=None,
                                       logits_processor=self.grammars.processors(task),
                                       stopping_criteria=StoppingCriteriaList([Deadline()]),
                                       pad_token_id=self.tokenizer.pad_token_id)
        if time.monotonic() > deadline:
            raise ModelUnavailable("generation ran out of time")
        return self.tokenizer.decode(output[0][ids["input_ids"].shape[1]:], skip_special_tokens=True)

    def info(self) -> dict[str, Any]:
        return {"ready": True, "constrained_json": self.grammars.available}


def _adapter_name(folder: Path) -> str:
    """Folder and checksum, so that results of an adapter that was trained again are never mixed up with the old ones."""
    return f"+{folder.name}@{hashlib.sha256((folder / 'adapter_model.safetensors').read_bytes()).hexdigest()[:8]}"


class _Grammars:
    """JSON-constrained decoding with xgrammar when it is installed; otherwise the schema check and one retry must do."""

    def __init__(self, tokenizer: Any, vocab_size: int):
        self._compiled: dict[str, Any] = {}
        try:
            import xgrammar

            self._xgrammar = xgrammar
            self._compiler = xgrammar.GrammarCompiler(xgrammar.TokenizerInfo.from_huggingface(tokenizer, vocab_size=vocab_size))
        except ImportError:
            self._xgrammar = None

    @property
    def available(self) -> bool:
        return self._xgrammar is not None

    def processors(self, task: str) -> list[Any]:
        if not self.available:
            return []
        if task not in self._compiled:
            # One line with ", " and ": ", exactly how the training answers are written.
            self._compiled[task] = self._compiler.compile_json_schema(json.dumps(_portable(schema(task)), ensure_ascii=False), any_whitespace=False)
        return [_OnlyValidJson(self._xgrammar, self._compiled[task])]


class _OnlyValidJson:
    """Forbids every next token that would break the format. One object per answer.

    xgrammar has its own version of this class, but on a GPU it needs Triton, which does not exist for Windows.
    """

    def __init__(self, xgrammar: Any, compiled: Any):
        self._matcher = xgrammar.GrammarMatcher(compiled)
        self._allowed = xgrammar.allocate_token_bitmask(1, compiled.tokenizer_info.vocab_size)
        self._apply = xgrammar.apply_token_bitmask_inplace
        self._started = False

    def __call__(self, input_ids: Any, scores: Any) -> Any:
        if self._started and not self._matcher.is_terminated():
            self._matcher.accept_token(int(input_ids[0, -1]))
        self._started = True
        if not self._matcher.is_terminated():
            self._matcher.fill_next_token_bitmask(self._allowed)
            self._apply(scores, self._allowed.to(scores.device), backend="torch_native")
        return scores
