import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import tripventory as tv

class TunnelTests(unittest.TestCase):
    def test_timeout_before_connect(self):
        fail=[sys.executable,'-c','import sys;sys.exit("error connecting to codespace: error getting tunnel client: dial tcp: i/o timeout")']
        ok=[sys.executable,'-c','import json,sys; print("TV_CONNECTED",flush=True);json.load(sys.stdin);print("BACKUP_ID 20261225-182456")']
        with patch.object(tv,'ssh',side_effect=[fail,ok]) as ssh, patch.object(tv.time,'sleep') as sleep:
            self.assertEqual(tv.retry_tunnel(lambda: tv.execute_remote('name','start',{'data':'x'*45000})),'20261225-182456')
            sleep.assert_called_once_with(5)
            self.assertEqual(ssh.call_count,2)

    def test_no_replay_after_start(self):
        interrupted=[sys.executable,'-c','import sys; print("TV_CONNECTED",flush=True);sys.stdin.read();sys.exit("error connecting to codespace: tunnel: i/o timeout")']
        with patch.object(tv,'ssh',return_value=interrupted) as ssh:
            with self.assertRaises(RuntimeError):
                tv.retry_tunnel(lambda: tv.execute_remote('name','update',{}))
            self.assertEqual(ssh.call_count,1)

    def test_no_retry_auth(self):
        with patch.object(tv,'run',side_effect=subprocess.CalledProcessError(1,'gh',stderr=b'HTTP 403')) as run:
            with self.assertRaises(subprocess.CalledProcessError): tv.upload('name')
            self.assertEqual(run.call_count,1)

    def test_bounded_timeout(self):
        with patch.object(tv,'run',side_effect=subprocess.TimeoutExpired('gh',90)) as run, patch.object(tv.time,'sleep'):
            with self.assertRaises(RuntimeError): tv.upload('name')
            self.assertEqual(run.call_count,5)

    def test_upload_checksum(self):
        with tempfile.TemporaryDirectory() as home:
            def local(name,cmd):
                return ['env','HOME='+home,'bash','-c',cmd.replace('$(id -un)','dev')]
            with patch.object(tv,'ssh',side_effect=local):
                tv.upload('test')
                self.assertEqual((Path(home)/'.tv-launcher/launcher.py').read_bytes(),tv.SELF.read_bytes())
