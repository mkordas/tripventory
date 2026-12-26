import os
import json
import tempfile
import threading
import time
import unittest
import uuid
from pathlib import Path
from unittest.mock import patch
import tripventory as tv

class LauncherTests(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)
        state=patch.object(tv,'STATE',self.root)
        state.start()
        self.addCleanup(state.stop)

    def test_idle_uses_input(self):
        p=self.root/'active'
        p.touch()
        t=int(time.time())
        os.utime(p,(t-1801,t-1801))
        self.assertGreaterEqual(tv.idle_seconds(),1800)
        (self.root/'activity.txt').write_text(f'-\n{t}\n-\n')
        self.assertLess(tv.idle_seconds(),3)

    def test_rollback_on_failure(self):
        old={'sha':'a','db':['a','b']}
        new={'sha':'b','db':['c','d']}
        tv.atomic(self.root/'current.json',old)
        with patch.object(tv,'halt'),patch.object(tv,'start_pair',side_effect=[RuntimeError('test'),None]) as start:
            with self.assertRaises(RuntimeError):
                tv.switch(old,new,[],None,self.root/'snapshot')
            self.assertEqual(start.call_args.args[0],old)
            self.assertEqual(tv.read(self.root/'current.json'),old)

    def test_manual_rollback(self):
        root=self.root/'release'
        (root/tv.ARG).parent.mkdir(parents=True)
        (root/tv.ARG).touch()
        prev={'sha':'one','root':str(root),'db':['a','b']}
        now={'sha':'two','root':str(root),'db':['x','y']}
        tv.atomic(self.root/'current.json',now)
        name='20261225-180000'
        before=self.root/'backups'/name
        before.mkdir(parents=True)
        tv.atomic(before/'manifest.json',prev)
        tv.atomic(self.root/'previous.json',name)
        with patch.object(tv,'verify'),patch.object(tv,'databases'),patch.object(tv,'halt'),patch.object(tv,'start_pair'), \
             patch.object(tv,'snapshot',return_value=self.root/'20261225-193000') as backup, \
             patch.object(tv,'clone',return_value=['newA','newB']) as clone:
            tv.deploy('rollback',{'keys':[]})
            backup.assert_called_once_with(now)
            clone.assert_called_once_with(before)
            self.assertEqual(tv.read(self.root/'current.json')['sha'],'one')
            self.assertEqual(tv.read(self.root/'previous.json'),'20261225-193000')

    def test_backup_covers_both(self):
        def mock_pg(i,*args):
            if '-f' in args: args[args.index('-f')+1].write_bytes(bytes([i]))
        with patch.object(tv,'pg',side_effect=mock_pg) as postgres:
            directory=tv.snapshot(dict(db=['owner','demo']))
            tv.verify(directory)
            (directory/'1.dump').write_bytes(b'damaged')
            with self.assertRaises(RuntimeError): tv.verify(directory)
            self.assertEqual([x.args[1] for x in postgres.call_args_list],['pg_dump','pg_restore']*2)

    def test_assets_and_http(self):
        src=self.root/'src'
        src.mkdir()
        (src/'index.html').write_text('<head></head>composeApp.js')
        (src/'composeApp.js').write_text('-8081[.]app[.]github[.]dev')
        (src/'secret.map').write_text('private')
        dest=self.root/'dest'
        tv.assets(src,dest,True)
        self.assertIn('8082',(dest/'composeApp.js').read_text())
        self.assertIn('8081',(src/'composeApp.js').read_text())
        with patch.object(tv,'web',dest),patch.object(tv,'fetch',return_value=(200,b'[]')) as upstream:
            with tv.Server(('127.0.0.1',0),tv.Handler) as server:
                threading.Thread(target=server.serve_forever,daemon=True).start()
                try:
                    for m,p,c in [('GET','/',200),('GET','/api/v1/flights',200),
                                  ('GET','/api/v1/dev/status',403),('GET','/secret.map',404),
                                  ('GET','/../',400),('GET','/%2e%2e/',400)]+[
                                  (method,'/api/v1/flights',405) for method in ('PUT','DELETE','PATCH','POST')]:
                        client=tv.http.client.HTTPConnection(*server.server_address)
                        client.request(m,p)
                        res=client.getresponse()
                        self.assertEqual(res.status,c)
                        res.read()
                        client.close()
                    upstream.assert_called_once_with('/api/v1/flights')
                finally:
                    server.shutdown()

    def test_import(self):
        rows=[['ZZ'+str(n),'WAW','KRK','2026-03-01T10:00:00+01:00',
               '2026-03-01T11:00:00+01:00', 'landed' if n<12 else 'scheduled' if n<20 else 'cancelled']
              for n in range(23)]
        tv.validate(rows)
        records={}
        def api(method='GET',suffix='',body=None):
            if method=='POST':
                x=body['flight']
                key=body['clientMutationId']
                assert key not in records
                item={'id':key,'rowVersion':1,'status':x['status']}
                fields={k:x[k] for k in ('flightNumber','originIata','destinationIata')}
                if x['timePrecision']=='DATE_ONLY':
                    item.update(fields,departureDate=x['departure']['localDateTime'])
                else:
                    item['flight']=dict(fields,scheduledDeparture=x['departure'])
                records[key]=item
                return item
            if suffix in ('','/date-only'):
                return [r for r in records.values() if ('flight' in r)==(suffix=='')]
            record=records[suffix[1:]]
            if method=='PATCH': record['status']=body['status']
            return record
        for row in rows[:12]: api('POST','/manual',tv.payload(row))
        with patch.object(tv,'api',api):
            tv.reconcile(rows)
            tv.reconcile(rows)
        self.assertEqual(len(records),len(rows))
        self.assertEqual(sum(r['status']=='CANCELLED' for r in records.values()),3)


if __name__=='__main__': unittest.main()
