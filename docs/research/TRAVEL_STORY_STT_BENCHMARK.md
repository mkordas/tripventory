# Travel Story Speech-to-Text Architecture & Benchmark (`TV-1170`, §7)

**Live audio benchmark status:** **PENDING** (no provider API credentials or recorded multilingual audio fixture pack are present in this environment; zero synthetic or invented accuracy figures are claimed).

## Architecture: Decoupled Transcription vs Interpretation

1. **Transcription (`SpeechTranscriber`)** converts bounded audio chunks (≤ 60 s per chunk, ~1.5 s overlap) into verbatim text.
2. **Boundary stitching (`TranscriptStitcher`)** removes normalized cross-boundary word overlap while preserving Polish diacritics, deliberate repeats, and self-corrections.
3. **Interpretation (`StoryExtractor`)** runs once on the stitched transcript (never on raw audio chunks), so references, moves, negations, and self-corrections survive across the entire 30+ minute story.
4. **Provider selection** is strictly server-side via environment configuration without rebuilding any client app:
   - `tripventory.intelligence.stt.provider=gemini` (`GeminiSpeechTranscriberAdapter`, uses `tripventory.intelligence.gemini.api-key`)
   - `tripventory.intelligence.stt.provider=openai` (`OpenAiSpeechTranscriberAdapter`, uses `tripventory.intelligence.stt.open-ai-api-key`, default model `gpt-4o-transcribe`, configurable to `whisper-1` or `gpt-4o-mini-transcribe`)
   - `none` or missing credentials disables audio transcription cleanly without falling back to a materially worse engine.
5. **Quota isolation:** Internal audio chunks consume the dedicated daily audio-seconds quota (`story-audio`, see `docs/api/ABUSE_LIMITS.md`) so a 30-minute recording never exhausts the daily narrative parse quota.

## Candidate Comparison (From Official Provider Documentation — Unmeasured Locally)

| Dimension | Gemini Multimodal Audio (`gemini-2.5-flash`) | OpenAI `gpt-4o-transcribe` | OpenAI `whisper-1` |
|---|---|---|---|
| API shape | Inline Base64 JSON (`:generateContent`) | Multipart upload (`/v1/audio/transcriptions`) | Multipart upload (`/v1/audio/transcriptions`) |
| Prompt steering (names, self-corrections) | Supported in prompt text | Dedicated transcription endpoint | Limited prompt hint |
| Code-switching (PL/EN/DE + foreign place names) | **PENDING** (live test required) | **PENDING** (live test required) | **PENDING** (live test required) |
| Polish inflected place names & typos | **PENDING** | **PENDING** | **PENDING** |
| Year/number accuracy & noise robustness | **PENDING** | **PENDING** | **PENDING** |
| Cost baseline (USD / min, verify before activation) | ~$0.002/min (audio token estimate; check current pricing page) | ~$0.006/min (reference list price) | ~$0.006/min (reference list price) |
| Audio retention for drafts | NULLed immediately after transcript stored (OD-61) | NULLed immediately after transcript stored (OD-61) | NULLed immediately after transcript stored (OD-61) |

## How to Run the Live Benchmark

1. Record synthetic spoken travel stories (PL, EN, DE, code-switching, background noise, self-corrections, chunk boundary split across two clips) with **synthetic dates/details** (no real personal history).
2. Create a local `manifest.json` (do NOT commit personal audio):
   ```json
   {
     "fixtures": [
       {
         "id": "pl-synth-story-01",
         "audio": "pl-synth-story-01.webm",
         "mimeType": "audio/webm",
         "durationSeconds": 65,
         "language": "pl",
         "reference": "Synthetic verbatim transcript ...",
         "expectedEntities": ["Sieny", "Asyżu", "Mariacel", "Wenecji", "Rzymie"],
         "boundaryPhrase": "jeszcze raz w Asyżu"
       }
     ]
   }
   ```
3. Export `GEMINI_API_KEY` and/or `OPENAI_API_KEY` and run:
   ```bash
   python3 scripts/benchmark-stt.py --manifest /path/to/manifest.json --output /tmp/stt-report.json
   ```
4. Commit only the anonymized aggregate metrics table back into this document. Choose the production default provider based on measured end-to-end **entity recall**, **year accuracy**, **Polish inflection**, **chunk boundary retention**, **latency**, and **USD/min cost**.

## Verification Completed Offline

- Unit tests for `TranscriptStitcher` (`shared/src/commonTest/.../TranscriptStitcherTest.kt`).
- Unit tests for `scripts/benchmark-stt.py` (`scripts/tests/test_benchmark_stt.py`).
- Deterministic mock HTTP tests for both `GeminiSpeechTranscriberAdapter` and `OpenAiSpeechTranscriberAdapter`.
