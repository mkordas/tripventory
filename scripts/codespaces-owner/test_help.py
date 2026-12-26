import contextlib
import fcntl
import io
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import tripventory as tv


class CommandTests(unittest.TestCase):
    def test_all_topics_are_read_only(self):
        with patch.object(tv, 'choose', side_effect=AssertionError('unexpected GitHub access')):
            for action in tv.TOPICS:
                for args in [['help', action], [action, '--help']]:
                    with self.subTest(args=args), patch.object(tv.sys, 'argv', ['tripventory', *args]):
                        out = io.StringIO()
                        with contextlib.redirect_stdout(out):
                            tv.client()
                        self.assertIn('tripventory ' + action, out.getvalue())
                        self.assertNotIn('/demo', out.getvalue())

    def test_invalid_options_fail_before_choosing_machine(self):
        with patch.object(tv, 'choose', side_effect=AssertionError('unexpected GitHub access')):
            for args in [['stop', '--reset-keys'], ['public', '--byair', 'data.json'],
                         ['update', '--no-open'], ['start', '--full'], ['rollback', 'latest']]:
                with self.subTest(args=args), patch.object(tv.sys, 'argv', ['tripventory', *args]):
                    with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as failure:
                        tv.client()
                    self.assertEqual(failure.exception.code, 2)

    def test_watcher_cannot_interrupt_backup_or_new_session(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(tv, 'gh') as gh:
            flag = Path(folder) / 'watch.json'
            tv.atomic(flag, 'current')
            with (flag.parent / 'client.lock').open('a') as lock:
                fcntl.flock(lock, fcntl.LOCK_EX)
                self.assertFalse(tv.stop_if_idle('machine', 'current', flag))
            self.assertTrue(tv.stop_if_idle('machine', 'stale', flag))
            gh.assert_not_called()
            self.assertTrue(tv.stop_if_idle('machine', 'current', flag))
            gh.assert_called_once_with('codespace', 'stop', '-c', 'machine', timeout=90)
