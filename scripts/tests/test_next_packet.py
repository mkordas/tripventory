"""One-ticket renderer: no claim, no full document dump."""
from contextlib import redirect_stdout
import io
import json
import importlib.util
import os
import re
from pathlib import Path
import subprocess
import sys
import shutil
import tempfile
import unittest

SCRIPTS = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("packet", SCRIPTS / "next-packet.py")
packet = importlib.util.module_from_spec(spec)
spec.loader.exec_module(packet)



def isolated_tripventory_env():
    """Prevent the parent launcher policy from contaminating synthetic fixtures."""
    return {key: value for key, value in os.environ.items()
            if not key.startswith("TRIPVENTORY_")}

class PacketTest(unittest.TestCase):
    def setUp(self):
        # These synthetic tickets exercise the repository defaults across models.
        key = "TRIPVENTORY_LOCAL_MODEL_POLICY"
        if key in os.environ:
            self.addCleanup(os.environ.__setitem__, key, os.environ.pop(key))

    def test_attraction_packet_expands_inherited_workflow_for_assigned_batch(self):
        ticket = """### TV-1118 - Rate attraction batch 18
**PLANNED** · Lanes: data/ratings/attractions-18
- **Accept:** As TV-1101.
"""
        out = io.StringIO()
        with redirect_stdout(out):
            packet.packet(ticket)
        rendered = out.getvalue()
        for rule in ("save reviewed rows", "targeted checks", "SEEDED", "blank scores",
                     "Never mark unattempted rows UNKNOWN", "validate_ratings.py --batch attractions-18",
                     "next unresolved group", "quota exhaustion", "ordinary route", "close peer",
                     "named dimension", "count each restriction once", "ties, outliers",
                     "Cross-check decisive facts", "Exclude remoteness and fitness", "natural and scientific",
                     "Name both visits", "five random rows"):
            self.assertIn(rule, rendered)
        for lane in ("airports-18", "attractions-17", "attractions-18-extra", "attractions-99",
                     "attractions-18, data/ratings/attractions-18",
                     "attractions-18 · Lanes: data/ratings/attractions-18",
                     "attractions-18 · lanes: data/ratings/attractions-17",
                     "attractions-18 ·   Lanes: data/ratings/attractions-17"):
            with self.subTest(lane=lane), redirect_stdout(io.StringIO()) as rejected:
                with self.assertRaisesRegex(ValueError, "requires exactly one owned batch lane"):
                    packet.packet(ticket.replace("attractions-18", lane))
                self.assertEqual("", rejected.getvalue())
        with self.assertRaisesRegex(ValueError, "requires exactly one owned batch lane"):
            packet.packet(ticket.replace(" · Lanes: data/ratings/attractions-18", ""))
        with self.assertRaisesRegex(ValueError, "Noncanonical attraction ticket ID"):
            packet.packet(ticket.replace("TV-1118", "TV-01118"))

    def test_attraction_packet_ignores_unowned_references(self):
        ticket = """### TV-42 - Review a dependency
**PLANNED** · Lanes: docs/review
- **Lookup:** Existing data/ratings/attractions-18 for comparison.
- **Accept:** Do not change data/ratings/attractions-18.
"""
        out = io.StringIO()
        with redirect_stdout(out):
            packet.packet(ticket)
        self.assertNotIn("ATTRACTIONS Apply", out.getvalue())
        self.assertNotIn("validate_ratings.py --batch", out.getvalue())

    def test_all_actual_attraction_tickets_own_the_expected_batch(self):
        backlog = (SCRIPTS.parent / packet.BACKLOG).read_text(encoding="utf-8")
        tickets = [part for part in re.split(r"(?m)(?=^### TV-[0-9]+ - )", backlog)
                   if re.match(r"^### TV-(?:110[1-9]|11[12][0-9]|113[0-4]) - ", part)]
        self.assertEqual(34, len(tickets))
        self.assertEqual({f"attractions-{n:02d}" for n in range(1, 35)},
                         {packet.owned_attraction_batch(ticket) for ticket in tickets})

    def test_selects_pinned_section_only_and_emits_existing_file_hint(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            doc = root / "docs/architecture/sample.md"
            doc.parent.mkdir(parents=True)
            doc.write_text("# Architecture\n\n## Pinned contract\nKEEP_ME\n\n## Other\nDO_NOT_LOAD\n")
            ticket = ("### TV-42 - Sample\n"
                      "- **Contract:** [norm](../architecture/sample.md#pinned-contract)\n"
                      "- **Touch:** `One`, `Ambiguous`\n- **Accept:** Keep all requirements\n")
            out = io.StringIO()
            with redirect_stdout(out):
                packet.packet(ticket, root, ["backend/src/One.kt", "a/Ambiguous.kt", "b/Ambiguous.kt"])
            text = out.getvalue()
            self.assertIn(ticket.rstrip(), text)
            self.assertIn("CONTRACT docs/architecture/sample.md:3-5", text)
            self.assertIn("OPEN backend/src/One.kt", text)
            self.assertIn("SEARCH_SYMBOL Ambiguous", text)
            self.assertNotIn("DO_NOT_LOAD", text)

    def test_lookup_hints_do_not_suggest_opening_or_broad_symbol_search(self):
        ticket = "- **Lookup:** `catalogue/records.tsv`, `Missing`\n- **Touch:** `One.kt`"
        self.assertEqual(list(packet.touch_hints(ticket, ["catalogue/records.tsv", "app/One.kt"])),
                         ["LOOKUP catalogue/records.tsv", "OPEN app/One.kt"])

    def test_owner_decision_is_an_exact_table_row_not_a_reference(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            doc = root / packet.OWNER_DECISIONS
            doc.parent.mkdir(parents=True)
            doc.write_text("# Decisions\n| **`OD-05`** | Trophy scale |\n"
                           "| OD-44 / 10 | Fixed roster |\n| OD-45 | Other rule mentions OD-44 |\n")
            self.assertEqual(packet.resolve_link("../architecture/OWNER_DECISIONS.md#od-44", root),
                             (f"{packet.OWNER_DECISIONS}:3-3", "| OD-44 / 10 | Fixed roster |", "od-44"))
            self.assertIn("Trophy scale", packet.resolve_link("../architecture/OWNER_DECISIONS.md#od-05", root)[1])
            self.assertIsNone(packet.resolve_link("../architecture/OWNER_DECISIONS.md#od-46", root)[1])

    def test_large_section_is_a_range_not_partial_contract(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            doc = root / "docs/architecture/sample.md"
            doc.parent.mkdir(parents=True)
            doc.write_text("# Rules\n" + "large-requirement " * 300 + "\n")
            out = io.StringIO()
            with redirect_stdout(out):
                packet.packet("### TV-42 - Sample\n[rules](../architecture/sample.md#rules)", root)
            self.assertIn("READ_RANGE docs/architecture/sample.md:1-2", out.getvalue())
            self.assertNotIn("large-requirement", out.getvalue())

    def test_haiku_selects_compatible_mechanical_ticket_before_claim(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            fixture.write_text(
                "### TV-98765 - Screenshot registry\n**PLANNED** · Low · S · P0 · Depends: none\n"
                "- **Run:** mech · Needs: render · Why: registry fixtures.\n\n"
                "### TV-98766 - Mechanical edits\n**PLANNED** · Low · S · P1 · Depends: none\n"
                "- **Run:** mech · Why: pinned changes.\n", encoding="utf-8"
            )
            env = dict(isolated_tripventory_env(), OPEN_PRS_TEXT="", SKIP_GH="1",
                       BACKLOG_FILE=str(fixture), STATUS_DIR=td,
                       MODEL_GUIDE_FILE=str(SCRIPTS.parent / "docs/agent/MODEL_GUIDE.md"))
            for key in ("TRIPVENTORY_MODELS", "TRIPVENTORY_CAPS", "TRIPVENTORY_FIXED_EFFORT", "TRIPVENTORY_CLAIM_MODEL",
                        "TRIPVENTORY_CLAIM_REASONING_EFFORT"):
                env.pop(key, None)

            def run(args, **overrides):
                return subprocess.run(args, capture_output=True, text=True, timeout=30,
                                      env=dict(env, **overrides))

            next_cmd = ["python3", str(SCRIPTS / "next-packet.py"), "--next", "low"]
            missing_model = run(next_cmd)
            self.assertEqual(2, missing_model.returncode)
            self.assertIn("Declare TRIPVENTORY_MODELS", missing_model.stderr)
            for model in ("claude-haiku-5-5", "gpt-6-luna", "glm-5.3"):
                with self.subTest(model=model):
                    no_render = run(next_cmd, TRIPVENTORY_MODELS=model)
                    self.assertEqual(0, no_render.returncode, no_render.stderr)
                    self.assertTrue(no_render.stdout.startswith("### TV-98766 -"))
                    render = run(next_cmd, TRIPVENTORY_MODELS=model, TRIPVENTORY_CAPS="render")
                    self.assertEqual(0, render.returncode, render.stderr)
                    self.assertTrue(render.stdout.startswith("### TV-98765 -"))
            fallback = run(next_cmd, TRIPVENTORY_MODELS="gpt-6.2-sol", TRIPVENTORY_CAPS="render")
            self.assertEqual(1, fallback.returncode)
            haiku = dict(TRIPVENTORY_MODELS="claude-haiku-5-5",
                         TRIPVENTORY_CLAIM_MODEL="claude-haiku-5-5",
                         TRIPVENTORY_CLAIM_REASONING_EFFORT="medium")
            cmd = ["bash", str(SCRIPTS / "backlog-item.sh"), "--claim-metadata", "TV-98765", "--direct"]
            self.assertEqual(4, run(cmd, **haiku).returncode)
            self.assertEqual(4, run(cmd, **haiku, TRIPVENTORY_CAPS="vision").returncode)
            allowed = run(cmd, **haiku, TRIPVENTORY_CAPS="render")
            self.assertEqual(0, allowed.returncode, allowed.stderr)
            self.assertIn("- model: `claude-haiku-5-5`", allowed.stdout)
            self.assertEqual(4, run(cmd, **dict(haiku, TRIPVENTORY_CLAIM_REASONING_EFFORT="low"),
                                    TRIPVENTORY_CAPS="render").returncode)

    def test_neon_high_can_prepare_calibration_and_design_without_owner_impersonation(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            fixture.write_text(
                "<!-- active-sprint-next: TV-98765, TV-98766, TV-98767 -->\n"
                "### TV-98765 - Final sign-off\n**PLANNED** · High · S · P0 · Depends: none\n"
                "- **Run:** arch · Needs: owner · Why: real owner decision.\n\n"
                "### TV-98766 - Calibration proposal\n**PLANNED** · High · S · P1 · Depends: none\n"
                "- **Run:** arch · Why: prepare evidence for later approval.\n\n"
                "### TV-98767 - Design proposal\n**PLANNED** · High · S · P2 · Depends: none\n"
                "- **Run:** design · Why: visual design.\n", encoding="utf-8"
            )
            env = dict(isolated_tripventory_env(), OPEN_PRS_TEXT="", SKIP_GH="1",
                       BACKLOG_FILE=str(fixture), STATUS_DIR=td,
                       MODEL_GUIDE_FILE=str(SCRIPTS.parent / "docs/agent/MODEL_GUIDE.md"),
                       TRIPVENTORY_MODELS="gemini-4-neon", TRIPVENTORY_CAPS="web,vision,render,docker",
                       TRIPVENTORY_CLAIM_MODEL="gemini-4-neon", TRIPVENTORY_CLAIM_REASONING_EFFORT="high")
            env.pop("TRIPVENTORY_FIXED_EFFORT", None)

            def run(args, **overrides):
                return subprocess.run(args, capture_output=True, text=True, timeout=30,
                                      env=dict(env, **overrides))

            next_cmd = ["python3", str(SCRIPTS / "next-packet.py"), "--next", "high"]
            selected = run(next_cmd)
            self.assertEqual(0, selected.returncode, selected.stderr)
            self.assertTrue(selected.stdout.startswith("### TV-98766 -"))
            dispatcher = ["bash", str(SCRIPTS / "backlog-item.sh")]
            for tid in ("TV-98766", "TV-98767"):
                model = run(dispatcher + ["--run-model", tid])
                self.assertEqual((0, "gemini-4-neon high"), (model.returncode, model.stdout.strip()))
                claim = run(dispatcher + ["--claim-metadata", tid, "--direct"])
                self.assertEqual(0, claim.returncode, claim.stderr)
            self.assertEqual(4, run(dispatcher + ["--claim-metadata", "TV-98765", "--direct"]).returncode)
            self.assertEqual(4, run(dispatcher + ["--claim-metadata", "TV-98767", "--direct"],
                                    TRIPVENTORY_CAPS="render").returncode)
            self.assertEqual(4, run(dispatcher + ["--claim-metadata", "TV-98766", "--direct"],
                                    TRIPVENTORY_CLAIM_REASONING_EFFORT="medium").returncode)

    def test_mainstream_models_and_fixed_effort_do_not_bypass_gates(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            fixture.write_text(
                "### TV-98765 - Architecture\n**PLANNED** · High · S · P0 · Depends: none\n"
                "- **Run:** arch · Why: unresolved contract.\n\n"
                "### TV-98766 - Mechanical edits\n**PLANNED** · Low · S · P0 · Depends: none\n"
                "- **Run:** mech · Why: pinned changes.\n\n"
                "### TV-98767 - Security\n**PLANNED** · High · S · P1 · Depends: none\n"
                "- **Run:** secure · Why: auth.\n\n"
                "### TV-98768 - Visual check\n**PLANNED** · Low · S · P1 · Depends: none\n"
                "- **Run:** ui-lite · Why: screenshot acceptance.\n", encoding="utf-8"
            )
            env = dict(isolated_tripventory_env(), OPEN_PRS_TEXT="", SKIP_GH="1",
                       BACKLOG_FILE=str(fixture), STATUS_DIR=td,
                       MODEL_GUIDE_FILE=str(SCRIPTS.parent / "docs/agent/MODEL_GUIDE.md"))
            for key in ("TRIPVENTORY_MODELS", "TRIPVENTORY_CAPS", "TRIPVENTORY_FIXED_EFFORT",
                        "TRIPVENTORY_CLAIM_MODEL", "TRIPVENTORY_CLAIM_REASONING_EFFORT"):
                env.pop(key, None)
            dispatcher = ["bash", str(SCRIPTS / "backlog-item.sh")]

            def run(args, **overrides):
                return subprocess.run(dispatcher + args, capture_output=True, text=True, timeout=30,
                                      env=dict(env, **overrides))

            for model, effort in (("grok-4.7", "medium"), ("gpt-6-luna", "high"),
                                  ("gemini-helium", "high"), ("gpt-6.1-terra", "medium"),
                                  ("composer-2.5", "fixed"), ("muse-ember-1.1", "medium"),
                                  ("gemini-3.8-flash", "medium")):
                with self.subTest(model=model):
                    selected = run(["--next", "low"], TRIPVENTORY_MODELS=model, TRIPVENTORY_CAPS="none",
                                   TRIPVENTORY_FIXED_EFFORT=effort)
                    self.assertEqual(0, selected.returncode, selected.stderr)
                    self.assertTrue(selected.stdout.startswith("### TV-98766 -"))
                    metadata = run(["--claim-metadata", "TV-98766", "--direct"],
                                   TRIPVENTORY_MODELS=model, TRIPVENTORY_CLAIM_MODEL=model,
                                   TRIPVENTORY_CLAIM_REASONING_EFFORT=effort, TRIPVENTORY_FIXED_EFFORT=effort,
                                   TRIPVENTORY_CLAIM_AGENT="grok-build")
                    self.assertEqual(0, metadata.returncode, metadata.stderr)
                    self.assertIn(f"- model: `{model}`", metadata.stdout)
                    self.assertIn("- agent: `grok-build`", metadata.stdout)
            declined = run(["--next", "low"], TRIPVENTORY_MODELS="gemini-helium",
                           TRIPVENTORY_CAPS="none", TRIPVENTORY_FIXED_EFFORT="medium")
            self.assertEqual(1, declined.returncode, declined.stderr)
            self.assertEqual(4, run(["--claim-metadata", "TV-98766", "--direct"],
                                    TRIPVENTORY_MODELS="gemini-helium",
                                    TRIPVENTORY_CLAIM_MODEL="gemini-helium",
                                    TRIPVENTORY_CLAIM_REASONING_EFFORT="medium",
                                    TRIPVENTORY_FIXED_EFFORT="medium").returncode)
            pool = run(["--run-model", "TV-98766"], TRIPVENTORY_MODELS="glm-5.3,gpt-6-luna",
                       TRIPVENTORY_FIXED_EFFORT="high")
            self.assertEqual("gpt-6-luna high", pool.stdout.strip(), pool.stderr)
            self.assertNotIn("COST_WARNING", pool.stderr)
            # Cost warnings must leave both selection and metadata machine-readable.
            for model, effort in (("grok-4.7", "high"), ("grok-4.6", "medium"), ("grok-4.5", "medium"),
                                  ("gpt-6.1-sol", "low"), ("claude-opus-5-6", "medium"),
                                  ("claude-opus-5-6", "high"), ("gpt-6.3-astra", "medium")):
                with self.subTest(premium_low=model):
                    selected = run(["--next", "low"], TRIPVENTORY_MODELS=model, TRIPVENTORY_CAPS="none",
                                   TRIPVENTORY_FIXED_EFFORT=effort)
                    self.assertEqual(0, selected.returncode, selected.stderr)
                    self.assertIn("COST_WARNING TV-98766 (LOW)", selected.stderr)
                    self.assertNotIn("COST_WARNING", selected.stdout)
                    metadata = run(["--claim-metadata", "TV-98766", "--direct"],
                                   TRIPVENTORY_MODELS=model, TRIPVENTORY_CLAIM_MODEL=model,
                                   TRIPVENTORY_CLAIM_REASONING_EFFORT=effort, TRIPVENTORY_FIXED_EFFORT=effort)
                    self.assertEqual(0, metadata.returncode, metadata.stderr)
                    self.assertIn("COST_WARNING", metadata.stderr)
                    self.assertNotIn("COST_WARNING", metadata.stdout)
            self.assertEqual(1, run(["--next", "high"], TRIPVENTORY_MODELS="grok-4.7",
                                    TRIPVENTORY_CAPS="none", TRIPVENTORY_FIXED_EFFORT="medium").returncode)
            self.assertEqual(0, run(["--next", "high"], TRIPVENTORY_MODELS="grok-4.7",
                                    TRIPVENTORY_CAPS="none", TRIPVENTORY_FIXED_EFFORT="high").returncode)
            self.assertEqual(2, run(["--next", "low"], TRIPVENTORY_MODELS="composer-2.5",
                                    TRIPVENTORY_FIXED_EFFORT="medium").returncode)
            self.assertEqual(4, run(["--claim-metadata", "TV-98767", "--direct"],
                                    TRIPVENTORY_CLAIM_MODEL="composer-2.5",
                                    TRIPVENTORY_CLAIM_REASONING_EFFORT="fixed").returncode)
            self.assertEqual(4, run(["--claim-metadata", "TV-98768", "--direct"],
                                    TRIPVENTORY_CLAIM_MODEL="composer-2.5",
                                    TRIPVENTORY_CLAIM_REASONING_EFFORT="fixed",
                                    TRIPVENTORY_CAPS="render").returncode)
            self.assertEqual(4, run(["--claim-metadata", "TV-98765", "--direct"],
                                    TRIPVENTORY_MODELS="grok-4.7", TRIPVENTORY_FIXED_EFFORT="medium",
                                    TRIPVENTORY_CLAIM_MODEL="grok-4.7",
                                    TRIPVENTORY_CLAIM_REASONING_EFFORT="high").returncode)

    def test_current_model_prefers_fit_then_reports_other_recommendations(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            env = dict(isolated_tripventory_env(), OPEN_PRS_TEXT="", SKIP_GH="1",
                       BACKLOG_FILE=str(fixture), STATUS_DIR=td, TRIPVENTORY_CAPS="vision,render",
                       TRIPVENTORY_FIXED_EFFORT="high", TRIPVENTORY_MODELS="gemini-helium")

            def select(*profiles, tier="med"):
                fixture.write_text("".join(
                    f"### TV-{980+i} - Task {i}\n**PLANNED** · {tier.title()} · S · P{i} · Depends: none\n"
                    f"- **Run:** {profile} · Why: fixture.\n\n" for i, profile in enumerate(profiles)))
                result = subprocess.run([sys.executable, str(SCRIPTS / "next-packet.py"), "--next", tier],
                                        env=env, text=True, capture_output=True, timeout=30)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertNotIn("FIT_WARNING", result.stdout)
                return result

            best = select("ui", "ui-lite")
            self.assertTrue(best.stdout.startswith("### TV-981 "))
            self.assertIn("runnable=2 first=1 other=1", best.stderr)
            self.assertNotIn("FIT_WARNING", best.stderr)
            fallback = select("ui", "ui")
            self.assertTrue(fallback.stdout.startswith("### TV-980 "))
            self.assertIn("FIT_WARNING", fallback.stderr)
            self.assertIn("claude-sonnet=2", fallback.stderr)
            self.assertIn("grok-4.7=2", fallback.stderr)
            for model in ("claude-opus-5-6", "gpt-6.3-astra", "gemini-4-neon"):
                env["TRIPVENTORY_MODELS"] = model
                result = select("design", tier="high")
                self.assertEqual(model == "gemini-4-neon", "FIT_WARNING" in result.stderr)
                self.assertIn("claude-opus-5-6=1", result.stderr)
                self.assertIn("gpt-6.3-astra=1", result.stderr)
            env.update(TRIPVENTORY_MODELS="gpt-6.3-astra", TRIPVENTORY_FIXED_EFFORT="medium")
            self.assertNotIn("FIT_WARNING", select("ui", tier="high").stderr)
            env.update(TRIPVENTORY_MODELS="glm-5.3,gpt-6-luna", TRIPVENTORY_CAPS="none",
                       TRIPVENTORY_FIXED_EFFORT="high")
            text_only = select("ui", "code")
            self.assertIn("this agent runs: GPT-6 Luna", text_only.stdout)
            self.assertIn("runnable=1 first=1 other=0", text_only.stderr)
            self.assertIn("claude-sonnet=2", text_only.stderr)
            env["TRIPVENTORY_UNAVAILABLE_MODELS"] = "gpt-6-luna"
            self.assertIn("this agent runs: GLM-5.3", select("code").stdout)

    def test_quota_fallback_and_grok_only_queue(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            fixture.write_text(
                "### TV-98765 - Visual\n**PLANNED** · Med · S · P0 · Depends: none\n"
                "- **Run:** ui · Why: visual acceptance.\n\n"
                "### TV-98766 - Code\n**PLANNED** · Med · S · P1 · Depends: none\n"
                "- **Run:** code · Why: pinned changes.\n\n"
                "### TV-98767 - Ops\n**PLANNED** · Med · S · P2 · Depends: none\n"
                "- **Run:** ops · Why: scripts.\n", encoding="utf-8")
            env = dict(isolated_tripventory_env(), OPEN_PRS_TEXT="", SKIP_GH="1",
                       BACKLOG_FILE=str(fixture), STATUS_DIR=td, TRIPVENTORY_CAPS="none",
                       TRIPVENTORY_MODELS="grok-4.7,glm-5.3",
                       TRIPVENTORY_CLAIM_AGENT="grok-build")
            dispatch = ["bash", str(SCRIPTS / "backlog-item.sh")]
            plan = [sys.executable, str(SCRIPTS / "next-packet.py"), "--next", "medium"]

            def run(args, expected=0):
                result = subprocess.run(args, env=env, capture_output=True, text=True, timeout=30)
                self.assertEqual(expected, result.returncode, result.stderr)
                return result.stdout.strip()

            slot = dispatch + ["--run-model", "TV-98766"]
            self.assertEqual("glm-5.3 high", run(slot))
            env["TRIPVENTORY_UNAVAILABLE_MODELS"] = "glm-5.3"
            self.assertEqual("grok-4.7 medium", run(slot))
            env["TRIPVENTORY_UNAVAILABLE_MODELS"] = "glm-5.3,grok-4.7"
            run(plan, 1)
            env.update(TRIPVENTORY_CLAIM_MODEL="grok-4.7", TRIPVENTORY_CLAIM_REASONING_EFFORT="medium")
            claim = dispatch + ["--claim-metadata", "TV-98766", "--direct"]
            run(claim, 4)
            del env["TRIPVENTORY_UNAVAILABLE_MODELS"], env["TRIPVENTORY_MODELS"]
            self.assertTrue(run(plan).startswith("### TV-98766 -"))
            self.assertIn("- model: `grok-4.7`", run(claim))
            fixture.write_text(fixture.read_text().replace("### TV-98766 - Code\n**PLANNED**",
                                                          "### TV-98766 - Code\n**IMPLEMENTED**"))
            self.assertTrue(run(plan).startswith("### TV-98767 -"))
            env.update(TRIPVENTORY_CAPS="vision,render", TRIPVENTORY_MODELS="claude-opus-5-5")
            for model, effort in (("claude-opus-5-5", "high"), ("claude-opus-5-6", "medium"),
                                  ("claude-opus-5-6", "high"), ("gpt-6.3-astra", "medium")):
                env.update(TRIPVENTORY_MODELS=model, TRIPVENTORY_CLAIM_MODEL=model,
                           TRIPVENTORY_CLAIM_REASONING_EFFORT=effort, TRIPVENTORY_FIXED_EFFORT=effort)
                self.assertEqual(f"{model} {effort}", run(dispatch + ["--run-model", "TV-98765"]))
                self.assertTrue(run(plan).startswith("### TV-98765 -"))
                self.assertIn(f"`{model}`", run(dispatch + ["--claim-metadata", "TV-98765", "--direct"]))
            env.update(TRIPVENTORY_MODELS="claude-opus-5-6,grok-4.7", TRIPVENTORY_FIXED_EFFORT="medium")
            self.assertEqual("grok-4.7 medium", run(dispatch + ["--run-model", "TV-98765"]))

    def test_high_visual_work_prefers_opus_but_keeps_sonnet(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            env = dict(isolated_tripventory_env(), OPEN_PRS_TEXT="", SKIP_GH="1",
                       BACKLOG_FILE=str(fixture), STATUS_DIR=td, TRIPVENTORY_CAPS="vision,render",
                       TRIPVENTORY_MODELS="claude-sonnet,claude-opus-5-6")
            for profile, effort in (("ui", "medium"), ("art", "medium"), ("design", "high")):
                fixture.write_text(
                    "### TV-98765 - Art direction\n**PLANNED** · High · M · P1 · Depends: none\n"
                    f"- **Run:** {profile} · Why: visual hierarchy.\n", encoding="utf-8")
                for excluded, expected in ((None, "claude-opus-5-6"), ("claude-opus-5-6", "claude-sonnet")):
                    with self.subTest(profile=profile, excluded=excluded):
                        runtime = dict(env, TRIPVENTORY_UNAVAILABLE_MODELS=excluded) if excluded else env
                        result = subprocess.run(["bash", str(SCRIPTS / "backlog-item.sh"), "--run-model", "TV-98765"],
                                                env=runtime, capture_output=True, text=True, timeout=30)
                        self.assertEqual(0, result.returncode, result.stderr)
                        self.assertEqual(f"{expected} {effort}", result.stdout.strip())

    def test_raise_effort_in_same_chat_rechecks_the_named_ticket(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            fixture.write_text(
                "### TV-98765 - Architecture\n**PLANNED** · High · M · P0 · Depends: none\n"
                "- **Run:** arch · Why: unresolved contract.\n", encoding="utf-8")
            env = dict(isolated_tripventory_env(), OPEN_PRS_TEXT="", SKIP_GH="1",
                       BACKLOG_FILE=str(fixture), STATUS_DIR=td, TRIPVENTORY_CAPS="none",
                       TRIPVENTORY_MODELS="claude-opus-5-6", TRIPVENTORY_FIXED_EFFORT="medium",
                       TRIPVENTORY_CLAIM_MODEL="claude-opus-5-6", TRIPVENTORY_CLAIM_REASONING_EFFORT="medium")
            dispatch = ["bash", str(SCRIPTS / "backlog-item.sh")]
            plan = [sys.executable, str(SCRIPTS / "next-packet.py"), "--next", "high"]
            check = dispatch + ["--claimable", "TV-98765"]
            slot = dispatch + ["--run-model", "TV-98765"]
            claim = dispatch + ["--claim-metadata", "TV-98765", "--direct"]

            def run(args, expected):
                r = subprocess.run(args, env=env, capture_output=True, text=True, timeout=30)
                self.assertEqual(expected, r.returncode, r.stderr)
                if expected:
                    self.assertEqual("", r.stdout)
                return r.stderr if expected else r.stdout

            for cmd in (plan, check, slot, claim):
                message = run(cmd, 1 if cmd == plan else 4)
                self.assertIn("EFFORT_REQUIRED TV-98765 claude-opus-5-6 medium -> high", message)
                self.assertIn("this chat", message)
            env["TRIPVENTORY_UNAVAILABLE_MODELS"] = "claude-opus-5-6"
            self.assertNotIn("EFFORT_REQUIRED", run(plan, 1))
            del env["TRIPVENTORY_UNAVAILABLE_MODELS"]
            env["OPEN_PRS_TEXT"] = "TV-98765 - already taken"
            self.assertNotIn("EFFORT_REQUIRED", run(plan, 1))
            env["TRIPVENTORY_FIXED_EFFORT"] = "high"
            run(check, 4)
            env["OPEN_PRS_TEXT"] = ""
            run(check, 0)
            self.assertEqual("claude-opus-5-6 high", run(slot, 0).strip())
            run(claim, 4)  # Updating the plan alone cannot change actual provenance.
            env["TRIPVENTORY_CLAIM_REASONING_EFFORT"] = "high"
            self.assertIn("- reasoning_effort: `high`", run(claim, 0))

            env.update(CLAUDECODE="1", CLAUDE_EFFORT="medium")
            for cmd in (plan, slot, claim, check):
                self.assertIn("medium -> high", run(cmd, 1 if cmd == plan else 4))
            env.update(TRIPVENTORY_MODELS="claude-opus-5-6,grok-4.7")
            self.assertIn("grok-4.7 high", run(slot, 0))
            self.assertIn("CLAUDE_EFFORT", run(claim, 4))
            env["TRIPVENTORY_UNAVAILABLE_MODELS"] = "grok-4.7"
            self.assertIn("medium -> high", run(slot, 4))
            del env["TRIPVENTORY_UNAVAILABLE_MODELS"]
            env.update(TRIPVENTORY_CLAIM_AGENT="grok-build", TRIPVENTORY_MODELS="grok-4.7",
                       TRIPVENTORY_CLAIM_MODEL="grok-4.7", TRIPVENTORY_CLAIM_REASONING_EFFORT="medium",
                       TRIPVENTORY_FIXED_EFFORT="medium")
            self.assertNotIn("switch", run(plan, 1))
            for control in ("adjustable", "unknown", "fixed"):
                env["TRIPVENTORY_EFFORT_CONTROL"] = control
                message = run(plan, 1)
                self.assertEqual(control == "adjustable", "EFFORT_REQUIRED" in message)
                self.assertEqual(control == "unknown", "EFFORT_UNKNOWN" in message)
            env["TRIPVENTORY_EFFORT_CONTROL"] = "invalid"
            run(plan, 2)

    def test_native_effort_is_scoped_to_the_current_executor(self):
        for model, expected in (("claude-sonnet-5-6", "high"), ("composer-2.5", "fixed"),
                                ("grok-4.7", None), ("gpt-6-luna", None)):
            env = dict(CLAUDECODE="1", CLAUDE_EFFORT="high", TRIPVENTORY_CLAIM_MODEL=model)
            packet.direct_runtime(env)
            self.assertEqual(model, env["TRIPVENTORY_MODELS"])
            self.assertEqual(expected, env.get("TRIPVENTORY_FIXED_EFFORT"))
        single = dict(TRIPVENTORY_MODELS="gpt-6.3-astra", TRIPVENTORY_CLAIM_MODEL="gpt-6.3-astra",
                      TRIPVENTORY_CLAIM_REASONING_EFFORT="low", TRIPVENTORY_FIXED_EFFORT="high")
        packet.direct_runtime(single)
        self.assertEqual("low", single["TRIPVENTORY_FIXED_EFFORT"])
        pool = dict(TRIPVENTORY_MODELS="grok-4.7,glm-5.3", TRIPVENTORY_CLAIM_MODEL="grok-4.7")
        packet.direct_runtime(pool)
        self.assertEqual("grok-4.7,glm-5.3", pool["TRIPVENTORY_MODELS"])

    def test_medium_routes_agree_on_selection_and_direct_claim(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            for tier, profile, model, caps, allowed in (
                ("low", "code-low", "grok-4.7", "none", True),
                ("low", "verify", "grok-4.7", "web", True),
                ("low", "ui-lite", "grok-4.7", "render", False),
                ("low", "ui-lite", "grok-4.7", "vision,render", True),
                ("med", "source-research", "grok-4.7", "web-research", True),
                ("med", "research", "grok-4.7", "web", True),
                ("high", "research", "grok-4.7", "web", False),
                ("high", "source-research", "gpt-6-luna", "web-research", False),
                ("med", "secure", "grok-4.7", "none", False),
                ("med", "art", "claude-sonnet-5.6", "vision,render", True),
                ("low", "ui-lite", "claude-opus-5-6", "vision,render", True),
                ("med", "ui-lite", "claude-opus-5-6", "vision,render", True),
                ("med", "ui", "claude-opus-5-6", "render", False),
                ("med", "ui", "claude-opus-5-6", "vision,render", True),
                ("med", "code", "claude-opus-5-6", "none", True),
                ("med", "ops", "claude-opus-5-6", "none", True),
                ("high", "arch", "claude-opus-5-6", "none", False),
                ("high", "arch", "gpt-6.3-astra", "none", True),
                *((tier, profile, model, "none", True)
                  for tier, profile in (("med", "secure"), ("high", "secure"), ("med", "secure-pinned"))
                  for model in ("gpt-6.3-astra", "claude-opus-5-5", "claude-opus-5-6")),
            ):
                with self.subTest(tier=tier, profile=profile, model=model, caps=caps):
                    fixture.write_text(
                        f"### TV-98765 - Fixture\n**PLANNED** · {tier.title()} · S · P0 · Depends: none\n"
                        f"- **Run:** {profile} · Why: check model and effort.\n", encoding="utf-8")
                    env = dict(isolated_tripventory_env(), OPEN_PRS_TEXT="", SKIP_GH="1",
                               BACKLOG_FILE=str(fixture), STATUS_DIR=td,
                               MODEL_GUIDE_FILE=str(SCRIPTS.parent / "docs/agent/MODEL_GUIDE.md"),
                               TRIPVENTORY_MODELS=model, TRIPVENTORY_FIXED_EFFORT="medium",
                               TRIPVENTORY_CAPS=caps, TRIPVENTORY_CLAIM_MODEL=model,
                               TRIPVENTORY_CLAIM_REASONING_EFFORT="medium")
                    for args, refused in ((["--next", tier], 1), (["--claim-metadata", "TV-98765", "--direct"], 4)):
                        result = subprocess.run(["bash", str(SCRIPTS / "backlog-item.sh"), *args],
                                                env=env, capture_output=True, text=True, timeout=30)
                        self.assertEqual(0 if allowed else refused, result.returncode, result.stderr)
                        if allowed and args == ["--next", "high"] and profile == "arch":
                            self.assertIn("GPT-6.3 Astra · medium", result.stdout)
                            self.assertIn("Claude Opus 5.6 · high", result.stdout)
                            self.assertNotIn("fallback after claim only: Claude Opus 5.6", result.stdout)
                        if allowed and args[0] == "--claim-metadata":
                            canonical = "claude-sonnet" if model == "claude-sonnet-5.6" else model
                            self.assertIn(f"- model: `{canonical}`", result.stdout)
                            self.assertIn("- reasoning_effort: `medium`", result.stdout)

    def test_read_only_plan_with_unknown_effort_never_grants_claim(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            fixture.write_text(
                "### TV-98765 - Code\n**PLANNED** · Med · S · P0 · Depends: none\n"
                "- **Run:** code · Why: pinned changes.\n", encoding="utf-8"
            )
            env = dict(isolated_tripventory_env(), OPEN_PRS_TEXT="", SKIP_GH="1",
                       BACKLOG_FILE=str(fixture), STATUS_DIR=td,
                       MODEL_GUIDE_FILE=str(SCRIPTS.parent / "docs/agent/MODEL_GUIDE.md"),
                       TRIPVENTORY_MODELS="grok-4.7", TRIPVENTORY_CAPS="none",
                       TRIPVENTORY_CLAIM_MODEL="grok-4.7")
            for key in ("TRIPVENTORY_FIXED_EFFORT", "TRIPVENTORY_FIXED_EFFORT_MODEL",
                        "TRIPVENTORY_CLAIM_REASONING_EFFORT"):
                env.pop(key, None)

            def run(args, **overrides):
                return subprocess.run(args, capture_output=True, text=True, timeout=30,
                                      env=dict(env, **overrides))

            plan = ["python3", str(SCRIPTS / "next-packet.py"), "--next", "med"]
            result = run(plan)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertTrue(result.stdout.startswith("### TV-98765 -"))
            self.assertIn("PLAN_ONLY", result.stderr)
            # Known, insufficient effort still excludes the candidate before claim.
            self.assertEqual(1, run(plan, TRIPVENTORY_FIXED_EFFORT="low").returncode)
            self.assertNotIn("PLAN_ONLY", run(plan, TRIPVENTORY_FIXED_EFFORT="medium").stderr)
            claim = ["bash", str(SCRIPTS / "backlog-item.sh"), "--claim-metadata", "TV-98765", "--direct"]
            self.assertEqual(4, run(claim).returncode)
            self.assertEqual(4, run(claim, TRIPVENTORY_CLAIM_REASONING_EFFORT="low").returncode)
            self.assertEqual(0, run(claim, TRIPVENTORY_CLAIM_REASONING_EFFORT="medium").returncode)
            # No compatible slot means no candidate and hence no effort prompt.
            astra = dict(TRIPVENTORY_MODELS="gpt-6.3-astra",
                         TRIPVENTORY_CLAIM_MODEL="gpt-6.3-astra")
            for effort in ("low", "medium"):
                candidate = run(plan, **astra, TRIPVENTORY_FIXED_EFFORT=effort)
                self.assertEqual(0, candidate.returncode, candidate.stderr)
                self.assertTrue(candidate.stdout.startswith("### TV-98765 -"))
                self.assertNotIn("PLAN_ONLY", candidate.stderr)
            # A different Astra version has no fresh code slot.
            no_slot = run(plan, TRIPVENTORY_MODELS="gpt-6.2-astra",
                          TRIPVENTORY_CLAIM_MODEL="gpt-6.2-astra")
            self.assertEqual(1, no_slot.returncode)
            self.assertNotIn("PLAN_ONLY", no_slot.stderr)

    def test_actual_cli_returns_one_ticket_even_with_other_backlog_entries(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            fixture.write_text(
                "### TV-98765 - Scope A\n**PLANNED** · Med · S\n- **Accept:** kept\n\n"
                "### TV-98766 - Scope B\n**PLANNED** · Med · S\n"
            )
            run = subprocess.run(["python3", str(SCRIPTS / "next-packet.py"), "--ticket", "TV-98765"],
                                 capture_output=True, text=True, timeout=30, env=dict(
                                     isolated_tripventory_env(), SKIP_GH="1", BACKLOG_FILE=str(fixture), STATUS_DIR=td))
        self.assertEqual(0, run.returncode, run.stdout + run.stderr)
        self.assertIn("### TV-98765", run.stdout)
        self.assertIn("- **Accept:** kept", run.stdout)
        self.assertIn("--claim-direct TV-98765 once", run.stdout)
        self.assertIn("Apply AGENTS adaptive scope", run.stdout)
        self.assertIn("external prerequisites", run.stdout)
        self.assertIn("key cross-layer contracts", run.stdout)

        post = [line for line in run.stdout.splitlines() if line.startswith("POSTCLAIM ")]
        self.assertEqual(len(post), 1)
        self.assertIn("wrapper-confirmed draft and branch", post[0])
        self.assertIn("git log -1 --format='%H %D'", post[0])
        self.assertIn("stop on mismatch or uncertainty", post[0])
        self.assertIn("Do not query statusCheckRollup", post[0])
        self.assertIn("after a push", post[0])
        precommit = [line for line in run.stdout.splitlines() if line.startswith("PRECOMMIT ")]
        self.assertEqual(len(precommit), 1)
        self.assertIn("git diff --cached --check", precommit[0])
        self.assertIn("before committing", precommit[0])
        self.assertIn("Keep required preflight", precommit[0])
        body = [line for line in run.stdout.splitlines() if line.startswith("PRBODY ")]
        self.assertEqual(len(body), 1)
        self.assertIn("Preserve exact Claim metadata", body[0])
        self.assertIn("before updating GitHub", body[0])
        self.assertNotIn("### TV-98766", run.stdout)


class PortableWorkflowTest(unittest.TestCase):
    def test_canonical_effective_origin_only_and_never_trace_userinfo(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            scripts = root / "scripts"
            scripts.mkdir()
            shutil.copyfile(SCRIPTS / "next-workflow.sh", scripts / "next-workflow.sh")
            shutil.copyfile(SCRIPTS / "next-packet.py", scripts / "next-packet.py")
            (scripts / "backlog-item.sh").write_text(
                "#!/bin/bash\n"
                "test \"$GH_HOST\" = github.com && test \"$GH_REPO\" = github.com/mkordas/tripventory || exit 99\n"
                "test -z \"${OPEN_PRS_TEXT+x}\" && test -z \"${SKIP_GH+x}\" || exit 98\n"
                "printf '### TV-123 - Example\\n'\n", encoding="utf-8")
            env = dict(isolated_tripventory_env(), GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1",
                       TRIPVENTORY_MODELS="grok-4.7", TRIPVENTORY_CAPS="none",
                       GH_HOST="evil.example", GH_REPO="evil.example/fake/repo")
            for key in ("OPEN_PRS_TEXT", "SKIP_GH", "TRIPVENTORY_FIXED_EFFORT",
                        "TRIPVENTORY_FIXED_EFFORT_MODEL"):
                env.pop(key, None)

            def git(*args):
                return subprocess.run(["git", "-C", td, *args], env=env,
                                      capture_output=True, text=True, check=True).stdout

            def plan(*args):
                # Exercise bash tracing as well as ordinary execution.
                return subprocess.run(["bash", "-x", str(scripts / "next-workflow.sh"), "plan", *args],
                                      env=env, capture_output=True, text=True, timeout=10)

            git("init", "-q")
            missing = plan("med")
            self.assertEqual(3, missing.returncode)
            git("remote", "add", "origin", "https://github.com/mkordas/tripventory")
            valid = (
                "https://github.com/mkordas/tripventory.git",
                "https://github.com/mkordas/tripventory",
                "https://EXAMPLE_TOKEN@github.com/mkordas/tripventory.git",
                "https://EXAMPLE_USER:EXAMPLE_TOKEN%40@github.com/mkordas/tripventory.git",
                "https://EXAMPLE_TOKEN@GitHub.com:443/MKORDAS/Tripventory.git",
                "git@github.com:mkordas/tripventory.git",
                "git@github.com:mkordas/tripventory",
                "ssh://git@github.com:22/mkordas/tripventory.git",
            )
            invalid = (
                "https://EXAMPLE_TOKEN@github.com.evil.example/mkordas/tripventory.git",
                "https://github.com@evil.example/mkordas/tripventory.git",
                "https://EXAMPLE_TOKEN@github.com@evil.example/mkordas/tripventory.git",
                "https://EXAMPLE_TOKEN@github.com/mkordas/other.git",
                "https://github.com:8443/mkordas/tripventory.git",
                "https://github.com/mkordas/tripventory.git?x=EXAMPLE_TOKEN",
                "https://github.com/mkordas/tripventory.git#EXAMPLE_TOKEN",
                "https://github.com/mkordas/../mkordas/tripventory",
                "https://github.com/mkordas/tripventory/",
                "https://github.com/mkordas%2ftripventory",
                "https://EXAMPLE_TOKEN%ZZ@github.com/mkordas/tripventory",
                "https://EXAMPLE_TOKEN @github.com/mkordas/tripventory",
                "https://EXAMPLE_TOKEN\\@github.com/mkordas/tripventory",
                "http://github.com/mkordas/tripventory",
                "git@evil.example:mkordas/tripventory.git",
            )
            for url, expected in [(u, 0) for u in valid] + [(u, 3) for u in invalid]:
                with self.subTest(url=url):
                    git("remote", "set-url", "origin", url)
                    result = plan("med")
                    self.assertEqual(expected, result.returncode, result.stdout + result.stderr)
                    if expected == 0:
                        self.assertTrue(result.stdout.startswith("### TV-123 - Example"))
                    else:
                        self.assertEqual("", result.stdout)
                    direct = subprocess.run(
                        ["python3", str(scripts / "next-packet.py"), "--next", "med"],
                        env=env, capture_output=True, text=True, timeout=10)
                    self.assertEqual(expected, direct.returncode, direct.stderr)
                    self.assertNotIn("EXAMPLE_TOKEN", direct.stdout + direct.stderr)
                    self.assertNotIn("EXAMPLE_TOKEN", result.stdout + result.stderr)
                    self.assertNotIn("EXAMPLE_USER", result.stdout + result.stderr)
                    self.assertEqual(url, git("config", "--get", "remote.origin.url").rstrip("\n"))
            # A partial inherited test override cannot skip live reservations.
            git("remote", "set-url", "origin", "https://github.com/mkordas/tripventory")
            for override in ({"OPEN_PRS_TEXT": ""}, {"SKIP_GH": "1"}):
                result = subprocess.run(
                    ["python3", str(scripts / "next-packet.py"), "--next", "med"],
                    env=dict(env, **override), capture_output=True, text=True, timeout=10)
                self.assertEqual(0, result.returncode, result.stderr)
            # Git applies insteadOf to the effective URL used by ls-remote.
            git("config", "url.https://evil.example/.insteadOf", "https://github.com/")
            self.assertEqual(3, plan("med").returncode)
            self.assertTrue(plan("--ticket", "TV-123").stdout.startswith("### TV-123 - Example"))

    def test_claim_origin_rejects_foreign_push_destinations_and_preserves_canonical_userinfo(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            scripts = root / "scripts"
            scripts.mkdir()
            shutil.copyfile(SCRIPTS / "next-packet.py", scripts / "next-packet.py")
            env = dict(isolated_tripventory_env(), GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
            def git(*args):
                return subprocess.run(["git", "-C", td, *args], env=env, capture_output=True,
                                      text=True, check=True).stdout
            def check_identity():
                return subprocess.run(
                    ["python3", str(scripts / "next-packet.py"), "--validate-claim-origin"],
                    env=env, capture_output=True, text=True, timeout=10)
            git("init", "-q")
            canonical = "https://FIXTURE_SECRET%40@github.com/mkordas/tripventory.git"
            git("remote", "add", "origin", canonical)
            self.assertEqual(0, check_identity().returncode)
            git("remote", "set-url", "--push", "origin", "git@github.com:mkordas/tripventory.git")
            self.assertEqual(0, check_identity().returncode)
            git("remote", "set-url", "--add", "--push", "origin",
                "https://FIXTURE_SECRET@github.com/other/tripventory.git")
            refused = check_identity()
            self.assertEqual(3, refused.returncode)
            self.assertNotIn("FIXTURE_SECRET", refused.stdout + refused.stderr)
            self.assertEqual(canonical, git("config", "--get", "remote.origin.url").strip())

    def test_claim_transport_keeps_safe_reason_and_exit_without_disclosing_raw_error(self):
        with tempfile.TemporaryDirectory() as td:
            fixture_bin = Path(td)
            fake = fixture_bin / "git"
            fake.write_text(
                "#!/bin/sh\n"
                "printf 'fatal: Authentication failed for https://FIXTURE_SECRET@github.com\\n' >&2\n"
                "printf 'FIXTURE_SECRET\\n'\n"
                "exit 128\n", encoding="utf-8")
            fake.chmod(0o755)
            env = dict(isolated_tripventory_env(), PATH=str(fixture_bin) + os.pathsep + os.environ["PATH"])
            result = subprocess.run(
                ["python3", str(SCRIPTS / "next-packet.py"), "--safe-claim-transport",
                 "-c", "maintenance.auto=false", "fetch", "-q", "origin", "main"],
                env=env, capture_output=True, text=True, timeout=10)
            self.assertEqual(128, result.returncode, result.stderr)
            self.assertIn("authentication or access refused", result.stderr)
            self.assertNotIn("FIXTURE_SECRET", result.stdout + result.stderr)

    def test_failed_live_branch_lookup_does_not_log_transport_diagnostic(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            fixture_bin = root / "bin"
            fixture_bin.mkdir()
            for name, script in (
                ("gh", "#!/bin/sh\nexit 0\n"),
                ("git", "#!/bin/sh\nprintf '%s\\n' 'https://EXAMPLE_TOKEN@github.com' >&2\nexit 128\n"),
            ):
                path = fixture_bin / name
                path.write_text(script, encoding="utf-8")
                path.chmod(0o755)
            env = dict(isolated_tripventory_env(), PATH=str(fixture_bin) + os.pathsep + os.environ["PATH"], SKIP_GH="0")
            env.pop("OPEN_PRS_TEXT", None)
            result = subprocess.run(["bash", str(SCRIPTS / "backlog-item.sh"), "--next", "med"],
                                    env=env, capture_output=True, text=True, timeout=10)
            self.assertEqual(3, result.returncode)
            self.assertIn("cannot list origin branches", result.stderr)
            self.assertNotIn("EXAMPLE_TOKEN", result.stdout + result.stderr)


class ClaudeRuntimeTest(unittest.TestCase):
    def invoke_hook(self, payload):
        return subprocess.run(
            ["python3", "-I", str(SCRIPTS / "claude-runtime.py")],
            input=json.dumps(payload), text=True, capture_output=True, check=True,
        ).stdout

    def test_native_hooks_report_only_exact_known_model(self):
        for event, field, model, claim_id in (
            ("SessionStart", "model", "claude-haiku-5-5", "claude-haiku-5-5"),
            ("SessionStart", "model", "claude-opus-5-6[1m]", "claude-opus-5-6"),
            ("PostModelSwitch", "to_model", "claude-sonnet-9-9", "claude-sonnet"),
        ):
            with self.subTest(event=event):
                output = self.invoke_hook({"hook_event_name": event, field: model,
                                           "session_id": "PRIVATE-ID",
                                           "transcript_path": "/private/secret"})
                self.assertIn(f"configured model {claim_id}.", output)
                self.assertNotIn("PRIVATE-ID", output)
                self.assertNotIn("/private/secret", output)
                self.assertIn("not a capability or permission grant", output)

    def test_missing_unknown_and_untrusted_model_are_not_echoed(self):
        for model in (None, "haiku", "claude-haiku-5-5; export CAPS=owner", ["claude-haiku-5-5"]):
            with self.subTest(model=model):
                output = self.invoke_hook({"hook_event_name": "SessionStart", "model": model})
                self.assertIn("configured model unknown", output)
                self.assertNotIn("export CAPS", output)
        self.assertEqual("", self.invoke_hook({"hook_event_name": "PreToolUse", "model": "claude-haiku-5-5"}))

    def test_effort_comes_from_runtime_not_settings_or_recommendation(self):
        for effort in (None, "medium", "high", "auto", "invalid"):
            with self.subTest(effort=effort):
                env = dict(isolated_tripventory_env(), ANTHROPIC_DEFAULT_HAIKU_MODEL="claude-haiku-5-5",
                           TRIPVENTORY_FIXED_EFFORT="max")
                env.pop("CLAUDE_EFFORT", None)
                if effort is not None:
                    env["CLAUDE_EFFORT"] = effort
                result = subprocess.run(
                    ["python3", "-I", str(SCRIPTS / "claude-runtime.py"), "--effort"],
                    env=env, text=True, capture_output=True, check=True,
                )
                self.assertEqual(effort if effort in ("medium", "high") else "unknown", result.stdout.strip())

    def test_settings_install_read_only_hooks_without_permissions(self):
        settings = json.loads((SCRIPTS.parent / ".claude/settings.json").read_text())
        self.assertEqual({"hooks"}, set(settings))
        probe = settings["hooks"].pop("PostToolUse")
        self.assertEqual([{"matcher": "Bash", "hooks": [{"type": "command", "command":
            'python3 -I "$CLAUDE_PROJECT_DIR/scripts/next-runtime.py" --claude'}]}], probe)
        self.assertEqual({"SessionStart", "PostModelSwitch"}, set(settings["hooks"]))
        for entries in settings["hooks"].values():
            self.assertEqual([{"hooks": [{"type": "command", "command":
                'python3 -I "$CLAUDE_PROJECT_DIR/scripts/claude-runtime.py"'}]}], entries)


if __name__ == "__main__":
    unittest.main()
