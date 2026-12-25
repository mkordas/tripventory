import unittest
import tempfile
from pathlib import Path
from unittest.mock import patch,call
import tripventory as tv

class PublicTests(unittest.TestCase):
    def test_isolated_deploy(self):
        with tempfile.TemporaryDirectory() as d,patch.object(tv,'STATE',Path(d)), \
             patch.object(tv,'install_ci',return_value=Path(d)),patch.object(tv,'databases') as db, \
             patch.object(tv,'pg',return_value='1') as pg,patch.object(tv,'halt') as stop, \
             patch.object(tv,'start_pair') as start:
            tv.deploy('public',{'ci':{'sha':'f'*40,'run':4}})
            db.assert_called_once_with(public_only=True)
            stop.assert_called_once_with(public_only=True)
            self.assertEqual(pg.call_args.args[0],1)
            self.assertTrue(start.call_args.kwargs['public_only'])
            self.assertEqual(start.call_args.args[1:],(None,[]))
            self.assertIsNone(start.call_args.args[0]['db'][0])
            self.assertFalse((Path(d)/'current.json').exists())

    def test_register_missing(self):
        with patch.object(tv,'check_ports',side_effect=[None,'private','private']), \
             patch.object(tv.subprocess,'Popen') as sub,patch.object(tv.time,'sleep'):
            tv.register_demo('test')
            self.assertTrue(sub.call_args.args[0][4].startswith('8082:'))
            self.assertNotIn('8081',sub.call_args.args[0])

    def test_auth_redirect_is_failure(self):
        with patch.object(tv,'register_demo'),patch.object(tv,'anonymous',return_value=b'login'), \
             patch.object(tv,'visibility') as vis,patch.object(tv.time,'sleep'):
            with self.assertRaises(RuntimeError): tv.publish('test')
            self.assertEqual(vis.call_args_list,[call('test','public'),call('test','private')])

    def test_public_ok(self):
        with patch.object(tv,'check_ports',return_value='public'),patch.object(tv,'visibility') as vis, \
             patch.object(tv,'anonymous',side_effect=[b'composeApp.js',b'ok',b'title=Tripventory',b'[1,2,3,4,5,6,7,8,9,10]']) as anon:
            tv.publish('test')
            self.assertEqual(anon.call_count,4)
            vis.assert_called_once_with('test','public')

    def test_private_exposure_blocks(self):
        with patch.object(tv,'gh',return_value='[{"sourcePort":8081,"visibility":"public"}]'):
            with self.assertRaises(RuntimeError): tv.check_ports('test')
