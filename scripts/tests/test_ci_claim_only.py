import importlib.util
import os
import re
import subprocess
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location('claim_only', ROOT / 'scripts/check-claim-only.py')
CLAIM = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CLAIM)
REPO = 'mkordas/tripventory'
PATH = 'docs/implementation/status/TV-123.md'
META = ('## Claim metadata\n- agent: `codex`\n- model: `gpt-6-luna`\n'
        '- tier: `med`\n- reasoning_effort: `high`\n'
        '- session_id: `tv-claim-0123456789abcdef0123456789abcdef`')


class ClaimOnlyTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.old = Path.cwd()
        os.chdir(self.tmp.name)
        self.addCleanup(os.chdir, self.old)
        self.git('init', '-q', '-b', 'main')
        self.git('config', 'user.email', 'test@example.invalid')
        self.git('config', 'user.name', 'test')
        Path('README').write_text('base\n')
        backlog = Path('docs/implementation/NEXT_BACKLOG.md')
        backlog.parent.mkdir(parents=True, exist_ok=True)
        backlog.write_text('### TV-123 - Test work\n**PLANNED** · Med · S · P1 · Depends: none\n')
        self.git('add', '.')
        self.git('commit', '-qm', 'base')

    def git(self, *args):
        return subprocess.check_output(['git', *args], stderr=subprocess.DEVNULL).decode().strip()

    def claim(self, *, previous=False, file=PATH, suffix='', subject=None, advance=False):
        if previous:
            p = Path(PATH)
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text('old status\n')
            self.git('add', '.')
            self.git('commit', '-qm', 'previous status')
        base = self.git('rev-parse', 'HEAD')
        self.git('switch', '-qc', 'tv-123-demo')
        p = Path(file)
        p.parent.mkdir(parents=True, exist_ok=True)
        status = '# TV-123 status\n\n**Status:** IN_PROGRESS (claimed 2026-12-26)\n\n'
        if previous:
            status += f'Previous status and evidence: [status at claim base](https://github.com/{REPO}/blob/{base}/{PATH}).\n\n'
        p.write_text(status + META + '\n' + suffix)
        self.git('add', '.')
        self.git('commit', '-qm', subject or 'chore(workflow): claim TV-123 (TV-123)')
        head = self.git('rev-parse', 'HEAD')
        self.git('switch', '-q', 'main')
        if advance:
            Path('README').write_text('base advanced\n')
            self.git('add', '.')
            self.git('commit', '-qm', 'advance main')
        tested_base = self.git('rev-parse', 'HEAD')
        self.git('merge', '--no-ff', '--no-edit', 'tv-123-demo')
        merge = self.git('rev-parse', 'HEAD')
        event = {'action': 'opened', 'pull_request': {
            'draft': True, 'commits': 1, 'changed_files': 1,
            'base': {'ref': 'main', 'sha': base},
            'head': {'ref': 'tv-123-demo', 'sha': head, 'repo': {'full_name': REPO}},
            'title': 'chore(workflow): Test work (TV-123)', 'body': CLAIM.PREFIX + META,
        }}
        return event, tested_base, merge

    def test_exact_initial_claim(self):
        event, base, merge = self.claim()
        CLAIM.verify(event, REPO, base, merge)

    def test_exact_reclaim_after_base_advance(self):
        event, base, merge = self.claim(previous=True, advance=True)
        CLAIM.verify(event, REPO, base, merge)

    def test_forged_one_file_product_diff_fails(self):
        event, base, merge = self.claim(file='composeApp/Source.kt')
        self.assertTrue(CLAIM.candidate(event, REPO))
        with self.assertRaisesRegex(ValueError, 'only the ticket status'):
            CLAIM.verify(event, REPO, base, merge)

    def test_extra_status_content_refused(self):
        event, base, merge = self.claim(suffix='\nother content\n')
        with self.assertRaisesRegex(ValueError, 'non-claim content'):
            CLAIM.verify(event, REPO, base, merge)

    def test_wrong_commit_subject_refused(self):
        event, base, merge = self.claim(subject='feat: real product work')
        with self.assertRaisesRegex(ValueError, 'commit subject'):
            CLAIM.verify(event, REPO, base, merge)

    def test_extra_body_and_wrong_ticket_refused(self):
        event, base, merge = self.claim()
        event['pull_request']['body'] += '\nextra narrative'
        with self.assertRaisesRegex(ValueError, 'extra or malformed'):
            CLAIM.verify(event, REPO, base, merge)
        event['pull_request']['body'] = CLAIM.PREFIX + META
        event['pull_request']['title'] = 'chore(workflow): Test work (TV-124)'
        with self.assertRaisesRegex(ValueError, 'title does not identify'):
            CLAIM.verify(event, REPO, base, merge)

    def test_title_and_tier_match_ancestor_backlog(self):
        event, base, merge = self.claim()
        event['pull_request']['title'] = 'chore(workflow): Forged title (TV-123)'
        with self.assertRaisesRegex(ValueError, 'ticket/title does not match'):
            CLAIM.verify(event, REPO, base, merge)
        event['pull_request']['title'] = 'chore(workflow): Test work (TV-123)'
        event['pull_request']['body'] = CLAIM.PREFIX + META.replace('tier: `med`', 'tier: `low`')
        with self.assertRaisesRegex(ValueError, 'tier does not match'):
            CLAIM.verify(event, REPO, base, merge)

    def test_unverified_merge_parent_refused(self):
        event, base, merge = self.claim()
        with self.assertRaisesRegex(ValueError, 'tested merge does not match'):
            CLAIM.verify(event, REPO, base, event['pull_request']['head']['sha'])

    def test_normal_events_and_missing_metadata_full_ci(self):
        from copy import deepcopy
        event, _, _ = self.claim()
        for action in ('synchronize', 'reopened', 'ready_for_review', 'edited', 'closed'):
            changed = deepcopy(event); changed['action'] = action
            self.assertFalse(CLAIM.candidate(changed, REPO), action)
        for key, value in (('draft', False), ('commits', 2), ('changed_files', 2), ('commits', None), ('changed_files', None), ('body', ''), ('title', 'feat: real work')):
            changed = deepcopy(event); changed['pull_request'][key] = value
            self.assertFalse(CLAIM.candidate(changed, REPO), key)
        for repo, branch in (('fork/tripventory', 'tv-123-demo'), (REPO, 'feature/topic')):
            changed = deepcopy(event); changed['pull_request']['head']['repo']['full_name'] = repo; changed['pull_request']['head']['ref'] = branch
            self.assertFalse(CLAIM.candidate(changed, REPO))
        self.assertFalse(CLAIM.candidate({'action': 'push'}, REPO))


class WorkflowFastPathTest(unittest.TestCase):
    # The full integrity suite also runs on a developer Mac without PyYAML.
    # Read the deliberately narrow, indentation-stable workflow blocks with the standard library.
    @staticmethod
    def workflow(name):
        return (ROOT / '.github/workflows' / name).read_text()

    @staticmethod
    def block(source, header, indent):
        lines = source.splitlines()
        index = lines.index(' ' * indent + header)
        end = index + 1
        while end < len(lines):
            line = lines[end]
            if line.strip() and len(line) - len(line.lstrip()) <= indent:
                break
            end += 1
        return '\n'.join(lines[index + 1:end])

    @staticmethod
    def normalize(text):
        return re.sub(r'\s+', ' ', text).strip()

    def test_only_initial_claim_candidate_has_all_extra_runner_gates(self):
        checks = self.workflow('pr-checks.yml')
        predicate = self.normalize(self.block(checks, 'CLAIM_ONLY_CANDIDATE: >-', 6)).removeprefix('${{ ').removesuffix(' }}').strip()
        self.assertIn("github.event.action == 'opened'", predicate)
        self.assertIn('github.event.pull_request.draft == true', predicate)
        self.assertIn('github.event.pull_request.commits == 1', predicate)
        self.assertIn('github.event.pull_request.changed_files == 1', predicate)
        self.assertIn("github.event.pull_request.base.ref == 'main'", predicate)
        for name, job in (('ci.yml', 'changes'), ('gcp-iac-check.yml', 'gcp-iac-check'), ('ops-restore-drill.yml', 'operations')):
            workflow = self.workflow(name)
            guard = self.normalize(self.block(self.block(workflow, job+':', 2), 'if: >-', 4))
            self.assertIn('!( '+predicate+' )', guard, name)
            trigger = self.block(workflow, 'pull_request:', 2)
            self.assertIn('ready_for_review', trigger)
            self.assertIn('synchronize', trigger)
        screenshot = self.workflow('pr-screenshots.yml')
        request = self.normalize(self.block(self.block(screenshot, 'request:', 2), 'if: >-', 4))
        self.assertIn('!( '+predicate.replace("github.event_name == 'pull_request'", "github.event_name == 'pull_request_target'", 1)+' )', request)
        self.assertIn("github.event_name == 'issue_comment'", request)
        self.assertIn("github.event_name == 'workflow_dispatch'", request)

    def test_single_pr_runner_still_runs_authoritative_gates(self):
        checks = self.workflow('pr-checks.yml')
        def step(name):
            return self.block(checks, '- name: '+name, 6)
        claim = step('Confirm exact initial claim-only diff and status')
        self.assertIn('git show "$tested_base:scripts/check-claim-only.py"', claim)
        self.assertIn('confirmed=true', claim)
        body = step('Check PR body')
        self.assertIn('bash scripts/check-pr-body.sh', body)
        self.assertIn('bash scripts/test-check-pr-body.sh', body)
        self.assertIn('--context-only', step('Verify agent context digest is current'))
        self.assertIn('--doctor', step('Validate backlog graph'))
        self.assertNotIn('confirmed', step('Validate backlog graph'))
        for name in ('Validate country profile evidence and native font coverage', 'Observe privacy findings on the PR head', 'Owner decision consistency and regression tests', 'Review policy consistency and regression tests'):
            self.assertIn("steps.claim-only.outputs.confirmed != 'true'", step(name))
        self.assertIn('exit 1', step('Reject a claim placeholder on a ready PR'))


if __name__ == '__main__':
    unittest.main()
