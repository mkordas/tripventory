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

    def test_unshare_closes_organization_port_before_reporting_other_exposure(self):
        for other_visibility in ('private', 'public'):
            with self.subTest(other_visibility=other_visibility), tempfile.TemporaryDirectory() as d:
                ports = '[{"sourcePort":8081,"visibility":"%s"},{"sourcePort":8082,"visibility":"%%s"}]' % other_visibility
                with patch.object(tv, 'LOCAL', Path(d)), \
                     patch.object(tv.sys, 'argv', ['tripventory', 'unshare']), \
                     patch.object(tv, 'choose', return_value=('machine', {'state':'Available'})), \
                     patch.object(tv, 'gh', side_effect=[ports % 'org', ports % 'private']), \
                     patch.object(tv, 'visibility') as change:
                    if other_visibility == 'public':
                        with self.assertRaisesRegex(RuntimeError, '8081'):
                            tv.client()
                    else:
                        tv.client()
                    change.assert_called_once_with('machine', 'private')
                    self.assertIs(tv.read(Path(d)/'machine'/'unshared.json'), True)

    def test_rollback_requires_confirmed_private_port_before_remote_change(self):
        for after in ('private', 'org'):
            with self.subTest(after=after), tempfile.TemporaryDirectory() as d:
                ports = '[{"sourcePort":8082,"visibility":"%s"}]'
                with patch.object(tv, 'LOCAL', Path(d)), \
                     patch.object(tv.sys, 'argv', ['tripventory', 'rollback']), \
                     patch.object(tv, 'choose', return_value=('machine', {'state':'Available'})), \
                     patch.object(tv, 'gh', side_effect=[ports % 'org', ports % after]), \
                     patch.object(tv, 'visibility') as change, patch.object(tv, 'credentials'), \
                     patch.object(tv, 'wake'), patch.object(tv, 'upload'), patch.object(tv, 'arm'), \
                     patch.object(tv, 'execute_remote', return_value=None) as execute:
                    if after == 'private':
                        tv.client()
                        execute.assert_called_once()
                    else:
                        with self.assertRaisesRegex(RuntimeError, '8082'):
                            tv.client()
                        execute.assert_not_called()
                    change.assert_called_once_with('machine', 'private')

    def test_backup_checks_database_ports_without_unsharing_and_repair_preserves_visibility(self):
        for action, port in (('backup', 54329), ('repair', 8082)):
            with self.subTest(action=action), tempfile.TemporaryDirectory() as d:
                with patch.object(tv, 'LOCAL', Path(d)), \
                     patch.object(tv.sys, 'argv', ['tripventory', action]), \
                     patch.object(tv, 'choose', return_value=('machine', {'state':'Available'})), \
                     patch.object(tv, 'gh', return_value='[{"sourcePort":%d,"visibility":"org"}]' % port), \
                     patch.object(tv, 'visibility') as change, patch.object(tv, 'wake'), \
                     patch.object(tv, 'upload'), patch.object(tv, 'execute_remote') as execute:
                    with self.assertRaisesRegex(RuntimeError, str(port)):
                        tv.client()
                    change.assert_not_called()
                    execute.assert_not_called()

    def test_organization_visibility_revokes_stale_public_opt_in_across_restarts(self):
        with tempfile.TemporaryDirectory() as d:
            folder = Path(d)/'machine'
            folder.mkdir()
            tv.atomic(folder/'unshared.json', False)
            ports = '[{"sourcePort":8082,"visibility":"%s"}]'
            def verified_copy(name, action, packet):
                packet['verified_shared'] = True
            with patch.object(tv, 'LOCAL', Path(d)), \
                 patch.object(tv.sys, 'argv', ['tripventory', 'rollback']), \
                 patch.object(tv, 'choose', return_value=('machine', {'state':'Available'})), \
                 patch.object(tv, 'gh', side_effect=[ports % 'org', ports % 'private', ports % 'private']), \
                 patch.object(tv, 'visibility') as change, patch.object(tv, 'credentials'), \
                 patch.object(tv, 'wake'), patch.object(tv, 'upload'), patch.object(tv, 'arm'), \
                 patch.object(tv, 'execute_remote', side_effect=verified_copy), patch.object(tv, 'publish') as publish:
                tv.client()
                tv.client()
                change.assert_called_once_with('machine', 'private')
                self.assertIs(tv.read(folder/'unshared.json'), True)
                publish.assert_not_called()
