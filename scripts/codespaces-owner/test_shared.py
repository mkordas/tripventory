from unittest.mock import patch, call
import unittest,threading,tempfile,json,http.client
from pathlib import Path
import tripventory as tv

class SharedTests(unittest.TestCase):
    def test_write_only_to_copy(self):
        real=http.client.HTTPConnection
        with tempfile.TemporaryDirectory() as d,patch.object(tv,'STATE',Path(d)),patch.object(tv,'scope','/test'),patch.object(tv.http.client,'HTTPConnection') as conn:
            upstream=conn.return_value
            response=upstream.getresponse.return_value
            response.status=200
            response.read.return_value=b'{}'
            response.getheader.return_value='application/json'
            with tv.Server(('127.0.0.1',0),tv.SharedHandler) as server:
                threading.Thread(target=server.serve_forever,daemon=True).start()
                try:
                    for m in ['POST','PUT','PATCH','DELETE']:
                        c=real(*server.server_address)
                        c.request(m,'/api/v1/flights/1',body=b'{}',headers={'Cookie':'test','Authorization':'test','Content-Type':'application/json'})
                        result=c.getresponse()
                        self.assertEqual(result.status,200)
                        result.read()
                        c.close()
                        self.assertEqual(conn.call_args.args,('127.0.0.1',18082))
                        self.assertEqual(upstream.request.call_args.args,(m,'/test/api/v1/flights/1'))
                        self.assertEqual(upstream.request.call_args.kwargs['headers'],{'Content-Type':'application/json'})
                    for path in ['/api/v1/dev/status','/api/v1/../secret','/actuator/env','/api/v1/%2e%2e/test']:
                        c=real(*server.server_address)
                        c.request('DELETE',path)
                        response=c.getresponse()
                        self.assertEqual(response.status,403)
                        response.read()
                        c.close()
                    self.assertEqual(upstream.request.call_count,4)
                finally:server.shutdown()

    def test_copy_direction(self):
        with patch.object(tv,'pg') as pg, tempfile.TemporaryDirectory() as d,patch.object(tv,'STATE',Path(d)):
            db=tv.copy_public('owner')
            self.assertTrue(db.startswith('shared_'))
            self.assertEqual([x.args[:2] for x in pg.call_args_list],[(0,'pg_dump'),(1,'createdb'),(1,'pg_restore')])
            self.assertIn(db,pg.call_args.args)

    def test_public_status(self):
        with patch.object(tv,'check_ports',return_value='public'),patch.object(tv,'visibility'),patch.object(tv,'anonymous',side_effect=[b'composeApp.js',b'ok',b'title=Tripventory',b'{"available":true,"flightLookupAvailable":true}']) as get:
            tv.publish('test',True)
            self.assertEqual(get.call_args.args[1],'api/v1/proposals/travel-text/status')

    def test_share_and_update(self):
        with tempfile.TemporaryDirectory() as d,patch.object(tv,'STATE',Path(d)),patch.object(tv,'install_ci',return_value=Path(d)),patch.object(tv,'databases'),patch.object(tv,'halt'),patch.object(tv,'snapshot',return_value=Path(d)/'snapshot'),patch.object(tv,'clone',return_value=['owner2','old-demo']),patch.object(tv,'switch') as swap:
            current=Path(d)/'current.json'
            old=dict(db=['a','b'],sha='old',root=d)
            tv.atomic(current,old)
            packet={'ci':dict(sha='new',run=1),'full':True}
            tv.deploy('public',packet)
            state=swap.call_args.args[1]
            self.assertTrue(state.pop('initial_share'))
            state['db'][1]='shared_1234'
            tv.atomic(current,state)
            tv.deploy('update',{'ci':packet['ci']})
            next_state=swap.call_args.args[1]
            self.assertNotIn('initial_share',next_state)
            self.assertEqual(next_state['db'][1],'shared_1234')
            self.assertTrue(next_state['shared'])

    def test_publication_requires_previous_opt_in_and_verified_copy(self):
        for preference, verified, expected in [(None, True, False), (True, True, False),
                                                (False, False, False), (False, True, True)]:
            with self.subTest(preference=preference, verified=verified), tempfile.TemporaryDirectory() as d:
                folder = Path(d)/'machine'
                folder.mkdir()
                if preference is not None:
                    tv.atomic(folder/'unshared.json', preference)
                def execute(name, action, packet):
                    packet['verified_shared'] = verified
                    return '20250101-010101'
                from contextlib import ExitStack
                with ExitStack() as stack:
                    stack.enter_context(patch.object(tv, 'LOCAL', Path(d)))
                    stack.enter_context(patch.object(tv.sys, 'argv', ['tripventory', 'rollback']))
                    stack.enter_context(patch.object(tv, 'choose', return_value=('machine', {})))
                    stack.enter_context(patch.object(tv, 'execute_remote', side_effect=execute))
                    for fn in ('credentials','wake','upload','check_ports','arm','local_backup'):
                        stack.enter_context(patch.object(tv, fn, return_value=None))
                    publish = stack.enter_context(patch.object(tv, 'publish'))
                    tv.client()
                    self.assertEqual(publish.called, expected)
