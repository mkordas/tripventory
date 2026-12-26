import io
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch
import tripventory as tv

def archive(entries):
    b=io.BytesIO()
    with zipfile.ZipFile(b,'w') as z:
        for path,data in entries.items():
            z.writestr(path,data)
    return b.getvalue()

class CITests(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)
        state=patch.object(tv,'STATE',self.root/'.tv-launcher')
        state.start()
        self.addCleanup(state.stop)
        tv.STATE.mkdir()
        self.sha='a'*40
        self.job='success'
        self.jar=archive({'BOOT-INF/classes/io/tripventory/backend/TripventoryApplicationKt.class':b'class'})
        self.entries=[{'web-e2e-revision.txt':self.sha},
                      {'index.html':'<head></head>composeApp.js','composeApp.js':'-8081[.]app[.]github[.]dev',
                       'app.wasm':b'wasm','preview-web-mode.txt':'production-v1'},
                      {'backend-1.jar':self.jar}]
        self.data=[archive(e) for e in self.entries]
        self.runs=[dict(run_number=i,id=i,head_sha=self.sha,repository={'id':88},head_repository={'full_name':tv.REPO},
                        head_branch='main',event='push',status='in_progress',conclusion=None) for i in [3,2]]
        self.arts={3:[],2:[dict(id=i,name=k,expired=False,digest='sha256:'+tv.hashlib.sha256(self.data[i]).hexdigest(),
                                size_in_bytes=len(self.data[i]),workflow_run=dict(id=2,head_sha=self.sha,head_branch='main',
                                repository_id=88,head_repository_id=88)) for i,k in enumerate(tv.BUNDLES)]}
        def api(endpoint):
            if endpoint.startswith('git/ref'):return {'object':{'sha':'b'*40}}
            if 'workflows/' in endpoint: return {'workflow_runs':self.runs}
            if 'artifacts?' in endpoint:return {'artifacts':self.arts[int(endpoint.split('/')[2])]}
            return {'jobs':[dict(name='Build web E2E bundle',conclusion=self.job)]}
        mock=patch.object(tv,'api_json',side_effect=api)
        mock.start()
        self.addCleanup(mock.stop)

    def test_latest_complete(self):
        self.assertEqual(tv.select_ci()['run'],2)
    def test_expired_only_resumes_on_start(self):
        self.arts[2][0]['expired']=True
        packet={}
        self.assertEqual(tv.select_release('start',packet),'resume')
        self.assertEqual(packet,{'ci_fallback':True})
        for action in ['update','public']:
            with self.assertRaises(tv.NoBundle): tv.select_release(action,{})

    def test_start_does_not_hide_api_failures(self):
        with patch.object(tv,'api_json',side_effect=RuntimeError('API unavailable')):
            with self.assertRaisesRegex(RuntimeError,'API unavailable'):
                tv.select_release('start',{})

    def test_wrong_sha(self):
        self.arts[2][0]['workflow_run']['head_sha']='b'*40
        with self.assertRaises(RuntimeError): tv.select_ci()
    def test_expired(self):
        self.arts[2][0]['expired']=True
        with self.assertRaises(RuntimeError): tv.select_ci()
    def test_reject_pr(self):
        self.runs[-1]['event']='pull_request'
        with self.assertRaises(RuntimeError): tv.select_ci()
    def test_failed_job(self):
        self.job='failure'
        with self.assertRaises(RuntimeError): tv.select_ci()
    def test_path_escape(self):
        path=self.root/'escape.zip'
        path.write_bytes(archive({'../outside':'x'}))
        with self.assertRaises(RuntimeError): tv.extract_ci(path,self.root/'dir')
    def send(self):
        ci=tv.select_ci()
        def local(name,cmd):
            return ['env','HOME='+str(self.root),'bash','-c',cmd]
        run=tv.run
        def fake(*args,**kw):
            if args[0]=='gh':
                kw['stdout'].write(self.data[int(args[2].split('/')[-2])])
            else: return run(*args,**kw)
        with patch.object(tv,'ssh',side_effect=local),patch.object(tv,'run',side_effect=fake):
            tv.transfer_ci('test',self.root,ci)
            tv.transfer_ci('test',self.root,ci)
        return ci
    def test_end_to_end_and_resume(self):
        ci=self.send()
        root=tv.install_ci(ci)
        self.assertEqual(tv.install_ci(ci),root)
        self.assertEqual(tv.backend_command(root),['-jar',str(root/'app.jar')])
        self.assertEqual(tv.distribution(root),root/'web')
        self.assertEqual((root/'app.jar').read_bytes(),self.jar)
    def test_corrupted_transfer(self):
        ci=self.send()
        next((tv.STATE/'archives').glob('*.zip')).write_bytes(b'damaged')
        with self.assertRaises(RuntimeError): tv.install_ci(ci)
    def test_corrupted_download(self):
        self.data[1]=b'damaged'
        with self.assertRaises(RuntimeError): self.send()
