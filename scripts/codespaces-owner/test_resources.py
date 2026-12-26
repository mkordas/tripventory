import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import patch
from urllib.error import HTTPError
import tripventory as tv

class ResourceTests(unittest.TestCase):
    def exercise(self,handler):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder).resolve()
            web=root/'web'
            locale=web/tv.LOCALE
            locale.parent.mkdir(parents=True)
            locale.write_text('title=Tripventory')
            (web/'tv-active.txt').write_text('ok')
            (web/'application.properties').write_text('deny')
            (locale.parent/'leak.properties').symlink_to(web/'application.properties')
            with patch.object(tv,'web',web),patch.object(tv,'STATE',root),tv.Server(('127.0.0.1',0),handler) as server:
                threading.Thread(target=server.serve_forever,daemon=True).start()
                base='http://127.0.0.1:%d/'%server.server_port
                try:
                    tv.verify_resources(lambda p:tv.get(base+p))
                    self.assertTrue((root/'active').is_file())
                    for p in ['application.properties',tv.LOCALE.replace('en.properties','leak.properties'),
                              tv.LOCALE.replace('en.properties','%2e%2e/application.properties')]:
                        with self.assertRaises(HTTPError):tv.get(base+p)
                finally:server.shutdown()

    def test_shared(self): self.exercise(tv.SharedHandler)
    def test_demo(self): self.exercise(tv.Handler)
    def test_invalid_translation(self):
        with self.assertRaises(RuntimeError):
            tv.verify_resources(lambda path:b'ok' if path=='tv-active.txt' else b'<html>login</html>')
