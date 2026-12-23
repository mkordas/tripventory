#!/usr/bin/env python3
"""Offline-first STT benchmark harness for Tripventory Travel Story (§7).

Compares configured speech-to-text providers (Gemini multimodal audio vs OpenAI
`gpt-4o-transcribe` / `whisper-1`) on:
- Word Error Rate (WER)
- Travel entity recall (place names, Polish inflected forms, exonyms, typos)
- Year / number accuracy
- Chunk-boundary retention
- Latency & estimated USD per audio minute

Never invents results: when API credentials or audio fixtures are absent, outputs
an explicit PENDING report and exits 0 (with --allow-pending) or 2.
"""
from __future__ import annotations

import argparse
import base64
from collections import Counter
import dataclasses
import json
import os
import pathlib
import re
import sys
import time
import unicodedata
import urllib.error
import urllib.request
import uuid
from typing import Callable, Iterable, Sequence

# Public list prices per audio minute (USD) as reference baselines; override via --pricing-json.
# Update from official provider pricing pages before running a live benchmark.
DEFAULT_COST_PER_MINUTE_USD: dict[str, float] = {
    "openai:gpt-4o-transcribe": 0.006,
    "openai:gpt-4o-mini-transcribe": 0.003,
    "openai:whisper-1": 0.006,
    "gemini:gemini-2.5-flash": 0.002,
}

_PUNCT_RE = re.compile(r"[^\w\s]", re.UNICODE)
_SPACE_RE = re.compile(r"\s+")
_YEAR_RE = re.compile(r"\b(?:19|20)\d{2}\b")


def normalize_text(text: str) -> str:
    """Lowercase, strip punctuation, normalize Unicode NFC and collapse whitespace."""
    nfc = unicodedata.normalize("NFC", text).lower()
    no_punct = _PUNCT_RE.sub(" ", nfc)
    return _SPACE_RE.sub(" ", no_punct).strip()


def tokenize(text: str) -> list[str]:
    norm = normalize_text(text)
    return norm.split(" ") if norm else []


def word_error_rate(reference: str, hypothesis: str) -> float:
    """Compute Levenshtein WER on normalized word tokens."""
    ref = tokenize(reference)
    hyp = tokenize(hypothesis)
    if not ref:
        return 0.0 if not hyp else 1.0
    prev = list(range(len(hyp) + 1))
    for i, r_tok in enumerate(ref, start=1):
        curr = [i] + [0] * len(hyp)
        for j, h_tok in enumerate(hyp, start=1):
            cost = 0 if r_tok == h_tok else 1
            curr[j] = min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
        prev = curr
    return round(prev[-1] / len(ref), 4)


def entity_recall(expected_entities: Sequence[str], hypothesis: str) -> float:
    """Fraction of expected place names/terms present (normalized token-boundary match)."""
    if not expected_entities:
        return 1.0
    hyp_norm = f" {normalize_text(hypothesis)} "
    found = 0
    for ent in expected_entities:
        cleaned = normalize_text(ent)
        if cleaned and f" {cleaned} " in hyp_norm:
            found += 1
    return round(found / len(expected_entities), 4)


def year_accuracy(reference: str, hypothesis: str) -> float:
    """Multiset recall of 4-digit years (1900-2099) appearing in the reference transcript."""
    ref_years = _YEAR_RE.findall(reference)
    if not ref_years:
        return 1.0
    ref_counts = Counter(ref_years)
    hyp_counts = Counter(_YEAR_RE.findall(hypothesis))
    matched = sum((ref_counts & hyp_counts).values())
    return round(matched / len(ref_years), 4)


def load_pricing(pricing_path: pathlib.Path | None) -> dict[str, float]:
    rates = dict(DEFAULT_COST_PER_MINUTE_USD)
    if pricing_path is None:
        return rates
    overrides = json.loads(pricing_path.read_text(encoding="utf-8"))
    for key, value in overrides.items():
        rates[str(key)] = float(value)
    return rates


def estimate_cost_usd(provider_model: str, total_duration_seconds: float, pricing: dict[str, float] | None = None) -> float | None:
    rates = pricing if pricing is not None else DEFAULT_COST_PER_MINUTE_USD
    rate = rates.get(provider_model)
    if rate is None:
        return None
    return round((total_duration_seconds / 60.0) * rate, 6)


@dataclasses.dataclass(frozen=True)
class Fixture:
    fixture_id: str
    audio_path: pathlib.Path
    mime_type: str
    duration_seconds: float
    language: str
    reference: str
    expected_entities: tuple[str, ...]
    boundary_phrase: str | None = None


def load_manifest(manifest_path: pathlib.Path) -> list[Fixture]:
    raw = json.loads(manifest_path.read_text(encoding="utf-8"))
    base_dir = manifest_path.parent
    fixtures: list[Fixture] = []
    for entry in raw.get("fixtures", []):
        fixtures.append(
            Fixture(
                fixture_id=entry["id"],
                audio_path=(base_dir / entry["audio"]).resolve(),
                mime_type=entry.get("mimeType", "audio/webm"),
                duration_seconds=float(entry.get("durationSeconds", 0.0)),
                language=entry.get("language", ""),
                reference=entry["reference"],
                expected_entities=tuple(entry.get("expectedEntities", ())),
                boundary_phrase=entry.get("boundaryPhrase"),
            )
        )
    return fixtures


def score_hypothesis(
    fixture: Fixture,
    hypothesis: str,
    latency_ms: int,
    provider_model: str,
    pricing: dict[str, float] | None = None,
) -> dict:
    boundary_retained = None
    if fixture.boundary_phrase:
        boundary_retained = normalize_text(fixture.boundary_phrase) in normalize_text(hypothesis)
    return {
        "fixtureId": fixture.fixture_id,
        "language": fixture.language,
        "durationSeconds": fixture.duration_seconds,
        "latencyMs": latency_ms,
        "wer": word_error_rate(fixture.reference, hypothesis),
        "entityRecall": entity_recall(fixture.expected_entities, hypothesis),
        "yearAccuracy": year_accuracy(fixture.reference, hypothesis),
        "boundaryRetained": boundary_retained,
        "estimatedCostUsd": estimate_cost_usd(provider_model, fixture.duration_seconds, pricing=pricing),
    }


def summarize_results(provider_model: str, rows: Iterable[dict]) -> dict:
    items = list(rows)
    if not items:
        return {"providerModel": provider_model, "status": "PENDING", "samples": 0}
    total_dur = sum(r["durationSeconds"] for r in items)
    total_cost = sum(r["estimatedCostUsd"] for r in items if r["estimatedCostUsd"] is not None)
    has_cost = any(r["estimatedCostUsd"] is not None for r in items)
    boundary_items = [r["boundaryRetained"] for r in items if r["boundaryRetained"] is not None]
    return {
        "providerModel": provider_model,
        "status": "MEASURED",
        "samples": len(items),
        "totalDurationSeconds": round(total_dur, 2),
        "meanWer": round(sum(r["wer"] for r in items) / len(items), 4),
        "meanEntityRecall": round(sum(r["entityRecall"] for r in items) / len(items), 4),
        "meanYearAccuracy": round(sum(r["yearAccuracy"] for r in items) / len(items), 4),
        "meanLatencyMs": round(sum(r["latencyMs"] for r in items) / len(items), 1),
        "boundaryRetention": round(sum(1 for b in boundary_items if b) / len(boundary_items), 4) if boundary_items else None,
        "estimatedCostPerMinuteUsd": round(total_cost / (total_dur / 60.0), 6) if (has_cost and total_dur > 0) else None,
        "perFixture": items,
    }


def _call_gemini(fixture: Fixture, model: str, api_key: str) -> str:
    b64 = base64.b64encode(fixture.audio_path.read_bytes()).decode("ascii")
    payload = {
        "contents": [{
            "role": "user",
            "parts": [
                {"inlineData": {"mimeType": fixture.mime_type, "data": b64}},
                {"text": "Transcribe the spoken travel story verbatim. Preserve place names, years, and self-corrections. Return plain text only."},
            ],
        }],
        "generationConfig": {"temperature": 0},
    }
    url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json", "x-goog-api-key": api_key},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=90) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    parts = data.get("candidates", [{}])[0].get("content", {}).get("parts", [])
    return "".join(p.get("text", "") for p in parts if not p.get("thought")).strip()


def _multipart_openai(fixture: Fixture, model: str) -> tuple[bytes, str]:
    boundary = f"----TripventorySttBench{uuid.uuid4().hex}"
    lines: list[bytes] = []
    def field(name: str, value: str) -> None:
        lines.extend([
            f"--{boundary}\r\n".encode(),
            f'Content-Disposition: form-data; name="{name}"\r\n\r\n'.encode(),
            f"{value}\r\n".encode("utf-8"),
        ])
    field("model", model)
    if fixture.language:
        field("language", fixture.language.split("-")[0].lower())
    ext = fixture.audio_path.suffix.lstrip(".") or "webm"
    lines.extend([
        f"--{boundary}\r\n".encode(),
        f'Content-Disposition: form-data; name="file"; filename="clip.{ext}"\r\n'.encode(),
        f"Content-Type: {fixture.mime_type}\r\n\r\n".encode(),
        fixture.audio_path.read_bytes(),
        b"\r\n",
        f"--{boundary}--\r\n".encode(),
    ])
    return b"".join(lines), f"multipart/form-data; boundary={boundary}"


def _call_openai(fixture: Fixture, model: str, api_key: str) -> str:
    body, content_type = _multipart_openai(fixture, model)
    req = urllib.request.Request(
        "https://api.openai.com/v1/audio/transcriptions",
        data=body,
        headers={"Content-Type": content_type, "Authorization": f"Bearer {api_key}"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=90) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    return str(data.get("text", "")).strip()


def run_benchmark(
    manifest_path: pathlib.Path | None,
    providers: Sequence[str],
    env: dict[str, str] | None = None,
    transcriber: Callable[[str, str, Fixture], str] | None = None,
    pricing: dict[str, float] | None = None,
) -> tuple[dict, int]:
    environ = env if env is not None else dict(os.environ)
    if manifest_path is None or not manifest_path.exists():
        return {
            "status": "PENDING",
            "reason": "No audio fixture manifest supplied or file does not exist.",
            "providersRequested": list(providers),
            "results": [],
        }, 2

    fixtures = load_manifest(manifest_path)
    missing_audio = [f.fixture_id for f in fixtures if not f.audio_path.exists()]
    if not fixtures or missing_audio:
        return {
            "status": "PENDING",
            "reason": f"Missing audio fixtures: {missing_audio}" if missing_audio else "Manifest has zero fixtures.",
            "providersRequested": list(providers),
            "results": [],
        }, 2

    summaries: list[dict] = []
    any_pending = False
    for spec in providers:
        provider, _, model = spec.partition(":")
        provider = provider.strip().lower()
        model = model.strip()
        if not model:
            summaries.append({"providerModel": spec, "status": "PENDING", "reason": "Model name missing"})
            any_pending = True
            continue
        if transcriber is None:
            if provider == "gemini" and not environ.get("GEMINI_API_KEY"):
                summaries.append({"providerModel": spec, "status": "PENDING", "reason": "GEMINI_API_KEY not set"})
                any_pending = True
                continue
            if provider == "openai" and not environ.get("OPENAI_API_KEY"):
                summaries.append({"providerModel": spec, "status": "PENDING", "reason": "OPENAI_API_KEY not set"})
                any_pending = True
                continue
            if provider not in ("gemini", "openai"):
                summaries.append({"providerModel": spec, "status": "PENDING", "reason": f"Unsupported provider: {provider}"})
                any_pending = True
                continue

        rows: list[dict] = []
        for fix in fixtures:
            start = time.monotonic()
            try:
                if transcriber is not None:
                    hyp = transcriber(provider, model, fix)
                elif provider == "gemini":
                    hyp = _call_gemini(fix, model, environ["GEMINI_API_KEY"])
                else:
                    hyp = _call_openai(fix, model, environ["OPENAI_API_KEY"])
                latency_ms = int((time.monotonic() - start) * 1000)
                rows.append(score_hypothesis(fix, hyp, latency_ms, spec, pricing=pricing))
            except (urllib.error.URLError, TimeoutError, OSError) as exc:
                rows.append({"fixtureId": fix.fixture_id, "error": type(exc).__name__, "wer": 1.0, "entityRecall": 0.0, "yearAccuracy": 0.0, "durationSeconds": fix.duration_seconds, "latencyMs": int((time.monotonic() - start) * 1000), "estimatedCostUsd": None, "boundaryRetained": False if fix.boundary_phrase else None})
        summaries.append(summarize_results(spec, rows))

    status = "PENDING" if any_pending and not any(s.get("status") == "MEASURED" for s in summaries) else ("PARTIAL" if any_pending else "MEASURED")
    return {"status": status, "results": summaries}, (0 if status == "MEASURED" else 2)


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Benchmark Travel Story STT providers without fabricating results.")
    parser.add_argument("--manifest", type=pathlib.Path, help="Path to synthetic audio benchmark manifest JSON.")
    parser.add_argument(
        "--providers",
        default="gemini:gemini-2.5-flash,openai:gpt-4o-transcribe,openai:whisper-1",
        help="Comma-separated provider:model list.",
    )
    parser.add_argument(
        "--pricing-json",
        type=pathlib.Path,
        help="Optional JSON file mapping provider:model to USD per audio minute.",
    )
    parser.add_argument("--output", type=pathlib.Path, help="Optional JSON report path.")
    parser.add_argument("--allow-pending", action="store_true", help="Exit 0 even when report status is PENDING.")
    args = parser.parse_args(argv)

    providers = [p.strip() for p in args.providers.split(",") if p.strip()]
    pricing = load_pricing(args.pricing_json)
    report, code = run_benchmark(args.manifest, providers, pricing=pricing)
    rendered = json.dumps(report, indent=2, ensure_ascii=False)
    if args.output:
        args.output.write_text(rendered + "\n", encoding="utf-8")
    print(rendered)
    return 0 if args.allow_pending else code


if __name__ == "__main__":
    sys.exit(main())
