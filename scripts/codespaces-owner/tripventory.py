#!/usr/bin/env python3
"""Tripventory Codespaces deployment for an existing owner preview. Python 3.9+."""
import argparse, collections, datetime, fcntl, getpass, hashlib, json, os, re, secrets
import shutil, signal, subprocess, sys, time, uuid
from pathlib import Path
from urllib import request, error
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import http.client, mimetypes, threading

HOME = Path.home()
STATE = HOME / ".tv-launcher"
ROOT = Path("/workspaces/tripventory")
SELF = Path(__file__).resolve()
ARG = "backend/build/local-demo/classpath.argfile"
WEB = "composeApp/build/dist/wasmJs/developmentExecutable"
REPO = "mkordas/tripventory"
LOCAL = HOME / ".tripventory"
PORTS = (54329, 54330)
IDLE = 1800
web = STATE / "public"
scope = ""
BASE = "http://127.0.0.1:8081/api/v1/flights"

def require(ok, message):
    if not ok:
        raise RuntimeError(message)

def atomic(path, value):
    tmp = path.with_suffix(".tmp-" + secrets.token_hex(4))
    tmp.write_text(json.dumps(value))
    tmp.replace(path)

def read(path):
    return json.loads(path.read_text())

def run(*cmd, **kw):
    return subprocess.run(list(map(str, cmd)), check=True, **kw)

def output(*cmd, **kw):
    return run(*cmd, stdout=subprocess.PIPE, **kw).stdout.decode().strip()

def log(*args):
    print(time.strftime("%H:%M:%S"), *args, flush=True)

def validate(rows):
    require(rows, "Pusty plik byAir.")
    for row in rows:
        number, dep, arr, start, end, status = row
        require(re.fullmatch(r'[A-Z0-9*]{2,4}[0-9]{1,4}[A-Z]?',number)
                and all(re.fullmatch('[A-Z0-9]{3}',v) for v in (dep,arr))
                and status in ('landed','landed_actual','scheduled','cancelled'), "Nieprawidłowy rekord byAir.")
        for t in (start,end):
            require(datetime.datetime.fromisoformat(t.replace("Z","+00:00")).tzinfo, "Brak strefy czasowej.")
    require(len({identity(x) for x in rows})==len(rows),"Niejednoznaczne loty byAir.")

def identity(row):
    return (row[0].replace('*',''),row[1],row[2],row[3][:10])

def flight_key(record):
    x=record.get('flight') or record
    date=x.get('departureDate') or (x.get('scheduledDeparture') or {}).get('localDateTime') or ''
    return (re.sub(r'[ *]','',x.get('flightNumber') or ''),x.get('originIata'),x.get('destinationIata'),date[:10])

def api(method="GET",suffix="",body=None):
    data=None if body is None else json.dumps(body).encode()
    req=request.Request(BASE+suffix, data=data, method=method,headers={"Content-Type":"application/json"})
    with request.build_opener(request.ProxyHandler({})).open(req,timeout=90) as r:
        return json.load(r)

def moment(t):
    x=datetime.datetime.fromisoformat(t.replace("Z","+00:00"))
    if not x.tzinfo: raise ValueError("Missing UTC offset")
    return {"localDateTime":x.isoformat()[:19],"utcOffset":x.isoformat()[-6:]}
def payload(row):
    code,dep,arr,start,end,status=row
    code=code.replace("*","")
    if not re.fullmatch("[A-Z0-9]{2,3}[0-9]{1,4}[A-Z]?",code): raise ValueError("Invalid code")
    date_only=status=="landed"
    def clock(t):
        return {"localDateTime":t[:10]} if date_only else moment(t)
    return {"clientMutationId":str(uuid.uuid5(uuid.NAMESPACE_URL,"tripventory/byair/"+"/".join(row[:5]))),
            "flight":{"flightNumber":code,"originIata":dep,"destinationIata":arr,
                      "departure":clock(start),"arrival":clock(end),"timePrecision":"DATE_ONLY" if date_only else "EXACT_INSTANT",
                      "status":"COMPLETED" if status.startswith("landed") else "PLANNED"}}

def reconcile(rows):
    def index():
        return {flight_key(x):x for x in api()+api('GET','/date-only')}
    before=index()
    added=0
    errors=[]
    for number,row in sorted(enumerate(rows,1),key=lambda item:item[1][-1]=='cancelled'):
        if identity(row) in before:
            continue
        try:
            result=api("POST","/manual",payload(row))
            if row[-1]=="cancelled":
                path="/"+str(uuid.UUID(result["id"]))
                current=api("GET",path)
                if current["status"]=="PLANNED":
                    api("PATCH",path,{"status":"CANCELLED","expectedVersion":current["rowVersion"]})
            added+=1
            if added%25==0: log('Dodano lotów',added)
        except error.HTTPError as exc:
            body=exc.read(8192).decode(errors='replace').lower()
            reason=next((x for x in ('time zone','utc offset','timeline','overlap','airport','iata','closed',
                        'flight number','future','arrival','duration','duplicate','date','invalid') if x in body),'validation')
            errors.append((number,exc.code,reason))
            if exc.code not in (400,409,422): break
    if errors:
        atomic(STATE/'import-errors.json',errors)
        log('Odrzucone rekordy (wiersz, HTTP, kategoria)',errors[:10])
    after=index()
    missing=[r for r in rows if identity(r) not in after]
    require(not errors and not missing, f'Brakuje {len(missing)} lotów po imporcie.')
    statuses={'landed':'COMPLETED','landed_actual':'COMPLETED','scheduled':'PLANNED','cancelled':'CANCELLED'}
    diff=sum(after[identity(r)]['status']!=statuses[r[-1]] for r in rows)
    log("byAir",len(rows),"/",len(rows),"dodano",added,"różnice statusów bez nadpisywania",diff,
        dict(collections.Counter(after[identity(r)]['status'] for r in rows)))

# The anonymous listener has exactly one fixed upstream, never the owner's port.
def fetch(path):
    c=http.client.HTTPConnection('127.0.0.1',18082,timeout=20)
    try:
        c.request('GET',scope+path,headers={'Accept':'application/json'})
        r=c.getresponse()
        if r.status!=200 or 'json' not in r.getheader('Content-Type',''): return 404,b''
        data=r.read(16777217)
        if len(data)>16777216: return 413,b''
        return 200,data
    finally: c.close()
class Handler(BaseHTTPRequestHandler):
    def log_message(self,*a): pass
    def headers_for(self,mime,n):
        self.send_response(200)
        for k,v in [('Content-Type',mime),('Content-Length',str(n)),('Cache-Control','no-store'),('X-Robots-Tag','noindex, nofollow'),('X-Content-Type-Options','nosniff'),('Referrer-Policy','no-referrer'),('X-Frame-Options','DENY')]:
            self.send_header(k,v)
        self.end_headers()
    def deny(self): self.send_error(405)
    do_POST=do_PATCH=do_PUT=do_DELETE=do_OPTIONS=deny
    def do_GET(self):
        path=self.path.partition('?')[0]
        if len(self.path)>4096 or '..' in path or '//' in path or not re.fullmatch(r'/[a-zA-Z0-9_./@+%-]*',path):
            return self.send_error(400)
        if '%' in path and not path.startswith('/composeResources/io.tripventory.compose.resources/'):
            return self.send_error(400)
        if path.startswith('/api/v1/'):
            if re.search(r'/(dev|admin|internal|debug|e2e|actuator|intelligence|ai|export|connect|import)(/|$)',path,re.I):
                return self.send_error(403)
            try: status,data=fetch(self.path)
            except Exception: return self.send_error(502)
            if status!=200: return self.send_error(status)
            self.headers_for('application/json',len(data))
            if self.command=='GET': self.wfile.write(data)
            return
        from urllib.parse import unquote
        relative=Path(unquote(path[1:]) or 'index.html')
        if relative.is_absolute() or any(part.startswith('.') for part in relative.parts):
            return self.send_error(404)
        f=(web/relative).resolve()
        if web not in f.parents or not f.is_file() or f!=web/relative:
            return self.send_error(404)
        compose=relative.parts[:2]==('composeResources','io.tripventory.compose.resources')
        asset=f.suffix in '.js .mjs .wasm .css .json .woff .woff2 .otf .ttf .svg .png .jpg .jpeg .webp .avif .ico .xml .bin .cvr .webmanifest .data'.split()
        if f.suffix=='.map' or not (compose or asset or relative.as_posix() in ('index.html','tv-active.txt')):
            return self.send_error(404)
        if relative.as_posix()=='tv-active.txt': (STATE/'active').touch()
        mime={'.properties':'text/plain; charset=utf-8','.txt':'text/plain; charset=utf-8',
              '.wasm':'application/wasm','.js':'application/javascript','.mjs':'application/javascript'}.get(f.suffix)
        with f.open('rb') as src:
            self.headers_for(mime or mimetypes.guess_type(str(f))[0] or 'application/octet-stream',f.stat().st_size)
            if self.command=='GET': shutil.copyfileobj(src,self.wfile)
    do_HEAD=do_GET
class SharedHandler(Handler):
    """Allow anonymous app edits only against the separate public Spring instance."""
    limiter=threading.Lock()
    calls=collections.deque()

    def proxy(self):
        path=self.path.partition('?')[0]
        if (len(self.path)>8192 or '..' in path or '//' in path
                or not re.fullmatch(r'/api/v1/[a-zA-Z0-9_./@+-]+',path)
                or re.search(r'/(dev|admin|internal|debug|e2e|actuator|connect)(/|$)',path,re.I)):
            return self.send_error(403)
        if self.command not in ('GET','HEAD') and self.headers.get('Sec-Fetch-Site')=='cross-site':
            return self.send_error(403)
        if self.headers.get('Transfer-Encoding') or len(self.headers.get_all('Content-Length',[]))>1:
            return self.send_error(400)
        size=self.headers.get('Content-Length','0')
        if not re.fullmatch('[0-9]{1,9}',size) or int(size)>16*1024*1024:
            return self.send_error(413)
        if self.command=='POST' and path.startswith(('/api/v1/proposals/travel-text','/api/v1/intelligence/','/api/v1/stories/')):
            with self.limiter:
                now=time.monotonic()
                while self.calls and self.calls[0]<=now-3600: self.calls.popleft()
                if len(self.calls)>=30: return self.send_error(429)
                self.calls.append(now)
        headers={k:self.headers[k] for k in ('Content-Type','Accept','Accept-Language','If-Match','Idempotency-Key')
                 if k in self.headers and not re.search(r'[\r\n]',self.headers[k])}
        data=self.rfile.read(int(size)) if int(size) else None
        c=http.client.HTTPConnection('127.0.0.1',18082,timeout=100)
        try:
            c.request(self.command,scope+self.path,body=data,headers=headers)
            r=c.getresponse()
            body=r.read(32*1024*1024+1)
            if len(body)>32*1024*1024 or 300<=r.status<400 or r.status>=500:
                return self.send_error(502)
            mime=r.getheader('Content-Type','application/octet-stream')
            if 'html' in mime.lower(): return self.send_error(502)
            self.send_response(r.status)
            self.send_header('Content-Type',mime)
            self.send_header('Content-Length',str(len(body)))
            self.send_header('Cache-Control','private, no-store')
            self.send_header('X-Content-Type-Options','nosniff')
            self.send_header('X-Robots-Tag','noindex, nofollow')
            self.end_headers()
            if self.command!='HEAD': self.wfile.write(body)
            (STATE/'active').touch()
        except (OSError,http.client.HTTPException,ValueError):
            self.send_error(502)
        finally: c.close()

    def do_GET(self):
        if self.path.startswith('/api/'): return self.proxy()
        return super().do_GET()
    do_HEAD=do_GET
    do_POST=do_PUT=do_PATCH=do_DELETE=proxy

class Server(ThreadingHTTPServer):
    slots=threading.BoundedSemaphore(16)
    def process_request(self,s,a):
        s.settimeout(25)
        if not self.slots.acquire(False): return self.shutdown_request(s)
        super().process_request(s,a)
    def process_request_thread(self,*a):
        try: super().process_request_thread(*a)
        finally: self.slots.release()

# Browser input rather than background polling keeps the preview alive.
PING = """<script>
(()=>{let last=0;function ping(){
 const now=Date.now(); if(now-last<15000)return;last=now;
 fetch('/tv-active.txt',{cache:'no-store',headers:{'X-TV-Active':String(Math.floor(now/1000))}}).catch(()=>{});
}
for(const ev of ['pointerdown','pointermove','keydown','wheel','touchstart','focus'])
 window.addEventListener(ev,ping,{passive:true});ping()})();
</script>"""

def assets(src, dest, public):
    if dest.exists():
        shutil.rmtree(dest)
    shutil.copytree(src,dest,symlinks=True)
    found=0
    for p in dest.rglob('*'):
        require(not p.is_symlink(),"Symlink w paczce Wasm.")
        if public and p.suffix in ('.js','.mjs','.wasm'):
            data,n=re.subn(rb'-8081(?=.{0,6}app.{0,6}github.{0,6}dev)',b'-8082',p.read_bytes())
            if n:
                p.write_bytes(data)
                found+=n
    require(not public or found,"Nie rozpoznano adresu API Wasm.")
    page=dest/'index.html'
    html=page.read_text()
    require('composeApp.js' in html and '</head>' in html,"Nieznany format strony.")
    page.write_text(html.replace('</head>',PING+'</head>',1))
    (dest/'tv-active.txt').write_text('ok')

def clean():
    return dict(HOME=str(HOME),USER=HOME.name,LANG='C.UTF-8',
                PATH='/usr/lib/postgresql/18/bin:'+os.environ['PATH'])

def pg(i, *args):
    return output(*args,env=dict(clean(),PGHOST='127.0.0.1',PGUSER='tripventory',PGPORT=str(PORTS[i])))

def databases(public_only=False):
    for i,folder in enumerate(('.tv-owner','.tv-public')):
        if public_only and i==0: continue
        db=HOME/folder/'db'
        if not (db/'PG_VERSION').exists():
            require(i==1,"Brak prywatnej bazy. Przerwano bez tworzenia pustej.")
            db.parent.mkdir(exist_ok=True)
            pg(i,'initdb','-D',db,'--no-locale','--encoding=UTF8','-U','tripventory','--auth=trust')
        if subprocess.run(['pg_ctl','-D',db,'status'],env=clean(),stdout=subprocess.DEVNULL).returncode:
            pg(i,'pg_ctl','-D',db,'-l',db.parent/'pg.log','-w','-o',
               f'-h 127.0.0.1 -p {PORTS[i]} -c unix_socket_directories=','start')
        require(Path(pg(i,'psql','-XAt','postgres','-c','show data_directory')).resolve()==db.resolve(),
                'Inny klaster PostgreSQL.')
        if i and not pg(i,'psql','-XAt','postgres','-c',"select 1 from pg_database where datname='publicdemo'"):
            pg(i,'createdb','publicdemo')

def digest(path):
    value=hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda:f.read(1024*1024),b''):
            value.update(chunk)
    return value.hexdigest()

def verify(directory):
    for name in ('0.dump','1.dump','manifest.json'):
        require(digest(directory/name)==read(directory/'checksums.json')[name],
                'Niezgodna suma kontrolna kopii '+name)

def snapshot(state):
    directory=STATE/'backups'/time.strftime('%Y%m%d-%H%M%S',time.gmtime())
    directory.mkdir(parents=True)
    log("Backup",directory.name)
    for i,db in enumerate(state['db']):
        f=directory/f'{i}.dump'
        pg(i,'pg_dump','-Fc','-Z','1','-f',f,db)
        pg(i,'pg_restore','-l',f)
    atomic(directory/'manifest.json',state)
    atomic(directory/'checksums.json',{name:digest(directory/name) for name in ('0.dump','1.dump','manifest.json')})
    return directory

def clone(directory):
    verify(directory)
    databases_new=[]
    for i in range(2):
        name='tv_'+secrets.token_hex(8)
        pg(i,'createdb','-T','template0',name)
        pg(i,'pg_restore','-e','--no-owner','-d',name,directory/f'{i}.dump')
        databases_new.append(name)
    return databases_new

def build_report():
    path=STATE/'build.log'
    if not path.is_file():
        log("Nie ma jeszcze build.log")
        return
    lines=path.read_text(errors='replace').splitlines()
    errors=[]
    tasks=[]
    for raw in lines:
        line=raw.strip()
        if re.search(r'(?i)password|credential|secret|authorization|api.?key|bearer|token|\b[A-Za-z0-9_=-]{64,}\b',line):
            continue
        line=re.sub(r'https?://\S+', '[URL]',line)
        line=re.sub(r'[^\x20-\x7e]', ' ', line)
        if line.startswith('> Task '):
            tasks.append(line[:180])
        elif re.search(r'(?i)^e: |^error|^failure:|^> |execution failed|outofmemory|heap space|daemon disappeared|could not |^caused by:|module not found|fatal error|^what went wrong|lock file|^build failed|killed|^exception in thread|no space left',line):
            errors.append(line[:350])
    for line in tasks[-3:]+errors[:10]+(errors[-4:] if len(errors)>14 else errors[10:]):
        print(line,flush=True)
    for name in ('memory.events','memory.max','memory.current'):
        f=Path('/sys/fs/cgroup')/name
        if f.is_file(): log(name, ' '.join(f.read_text().split()))
    log("Wolne miejsce MiB",shutil.disk_usage(STATE).free//2**20)

BUNDLES=('web-e2e-revision','web-e2e-wasm-dist','web-e2e-backend-jar')

def api_json(endpoint):
    return json.loads(gh('api',f'repos/{REPO}/'+endpoint,timeout=60))

class NoBundle(RuntimeError):
    """No complete, unexpired bundle was found on main."""


def select_ci():
    head=api_json('git/ref/heads/main')['object']['sha']
    log('Szukam kompletu JAR + Wasm z CI. main',head[:12])
    for page in range(1,11):
        runs=api_json('actions/workflows/ci.yml/runs?event=push&branch=main&per_page=100&page='+str(page))['workflow_runs']
        for item in sorted(runs,key=lambda x:x['run_number'],reverse=True):
            sha=item['head_sha']
            if (item['event']!='push' or item['head_branch']!='main'
                    or (item.get('head_repository') or {}).get('full_name')!=REPO
                    or not re.fullmatch('[a-f0-9]{40}',sha)):
                continue
            rid=int(item['id'])
            listing=api_json(f'actions/runs/{rid}/artifacts?per_page=100')['artifacts']
            group={}
            for a in listing:
                if a['name'] not in BUNDLES or a['expired']: continue
                meta=a.get('workflow_run') or {}
                if meta and (meta.get('id')!=rid or meta.get('head_sha')!=sha or meta.get('head_branch')!='main'
                        or meta.get('repository_id')!=item['repository']['id']
                        or meta.get('head_repository_id')!=item['repository']['id']): continue
                if not re.fullmatch('sha256:[0-9a-f]{64}',a.get('digest') or ''): continue
                group[a['name']]=dict(id=int(a['id']),hash=a['digest'][7:],size=int(a['size_in_bytes']))
            if set(group)!=set(BUNDLES):
                continue
            jobs=api_json(f'actions/runs/{rid}/jobs?per_page=100')['jobs']
            if not any(j['name']=='Build web E2E bundle' and j['conclusion']=='success' for j in jobs):
                continue
            log('Wybrano CI',rid,sha[:12],'cały workflow:',item.get('conclusion') or item['status'])
            if head!=sha: log('Bieżący main nie ma jeszcze kompletu. Wdrażam poprzednią dostępną wersję.')
            return dict(sha=sha,run=rid,files=group)
        if len(runs)<100 or (runs and all(x['created_at'][:10] < (datetime.date.today()-datetime.timedelta(days=2)).isoformat() for x in runs)):
            break
    raise NoBundle('Brak dostępnego zestawu CI z main. Użyj resume, aby wznowić zapisaną wersję.')

def transfer_ci(name,folder,ci):
    cache=folder/'ci'
    cache.mkdir(exist_ok=True)
    for label in BUNDLES:
        a=ci['files'][label]
        h=a['hash']
        f=cache/(h+'.zip')
        if not f.is_file() or digest(f)!=h:
            log('Pobieram',label,round(a['size']/1048576,1),'MiB')
            tmp=f.with_suffix('.part')
            with tmp.open('wb') as stream:
                run('gh','api',f"repos/{REPO}/actions/artifacts/{a['id']}/zip",stdout=stream,timeout=240)
            require(tmp.stat().st_size==a['size'] and digest(tmp)==h,'Niezgodna suma SHA-256 '+label)
            tmp.replace(f)
        remote='cd ~/.tv-launcher && mkdir -p archives && cd archives && '
        check='echo "'+h+'  '+h+'.zip" | sha256sum -c - >/dev/null 2>&1'
        result=retry_tunnel(lambda: output(*ssh(name,remote+'{ '+check+' && echo OK || echo MISS; }'),
                                          stderr=subprocess.PIPE,timeout=90))
        if result!='OK':
            log('Wysyłam do Codespace',label)
            cmd=remote+'(set -eu; umask 077; tmp=$(mktemp ./upload.XXXXXXXX); trap \'rm -f "$tmp"\' EXIT; cat >"$tmp"; echo "'+h+'  $tmp" | sha256sum -c - >/dev/null; mv "$tmp" '+h+'.zip)'
            def send():
                with f.open('rb') as stream:
                    run(*ssh(name,cmd),stdin=stream,stderr=subprocess.PIPE,timeout=300)
            retry_tunnel(send)
        else:
            log('Już w Codespace',label)

def extract_ci(archive,dest):
    import zipfile
    with zipfile.ZipFile(archive) as z:
        require(sum(x.file_size for x in z.infolist())<1024**3,'Zbyt duża paczka CI.')
        for x in z.infolist():
            parts=Path(x.filename)
            require(not parts.is_absolute() and '..' not in parts.parts and '\\' not in x.filename
                    and (x.external_attr>>16)&0o170000!=0o120000,'Niebezpieczna ścieżka ZIP.')
        z.extractall(dest)

def install_ci(ci):
    import tempfile,zipfile
    sha=ci['sha']
    require(re.fullmatch('[a-f0-9]{40}',sha),'Błędny SHA.')
    parent=STATE/'bundles'
    parent.mkdir(exist_ok=True)
    dest=parent/(sha+'-'+str(int(ci['run']))+'-'+str(int(ci['files'][BUNDLES[2]]['id'])))
    if dest.exists():
        require(read(dest/'bundle.json')==ci,'Niezgodny manifest CI.')
        cached(dict(root=str(dest),sha=sha))
        return dest
    log('Weryfikacja CI',sha[:12])
    with tempfile.TemporaryDirectory(dir=parent) as tmp:
        work=Path(tmp)
        for label,sub in zip(BUNDLES,['revision','web','backend']):
            h=ci['files'][label]['hash']
            require(re.fullmatch('[0-9a-f]{64}',h),'Błędny identyfikator paczki.')
            archive=STATE/'archives'/(h+'.zip')
            require(digest(archive)==h,'Uszkodzona paczka '+label)
            extract_ci(archive,work/sub)
        require((work/'revision/web-e2e-revision.txt').read_text().strip()==sha,'Inna rewizja paczki.')
        require((work/'web/preview-web-mode.txt').read_text().strip()=='production-v1','Nieznana wersja Wasm.')
        require(any((work/'web').rglob('*.wasm')) and (work/'web/composeApp.js').is_file(),'Niekompletny Wasm.')
        jars=[j for j in (work/'backend').rglob('backend-*.jar') if not j.name.endswith('-plain.jar')]
        require(len(jars)==1,'Oczekiwano jednego JAR.')
        with zipfile.ZipFile(jars[0]) as jar:
            require('BOOT-INF/classes/io/tripventory/backend/TripventoryApplicationKt.class' in jar.namelist(),
                    'Brak klasy startowej Spring Boot.')
        jars[0].rename(work/'app.jar')
        # Check both asset layouts before stopping either running process.
        assets(work/'web',work/'probe',True)
        shutil.rmtree(work/'probe')
        atomic(work/'bundle.json',ci)
        work.rename(dest)
    return dest

def distribution(root):
    return root/'web' if root.parent==STATE/'bundles' else root/WEB

def backend_command(root):
    if root.parent==STATE/'bundles':
        require((root/'app.jar').is_file(),'Brak backendu CI.')
        return ['-jar',str(root/'app.jar')]
    require((root/ARG).is_file(),'Brak wcześniejszej wersji backendu.')
    return ['@'+str(root/ARG),'io.tripventory.backend.TripventoryApplicationKt']

def cached(old):
    root=Path(old['root'])
    if root.parent==STATE/'bundles':
        require(read(root/'bundle.json')['sha']==old['sha'],'Niezgodne wydanie.')
    else:
        require(root==ROOT or root==STATE/'releases'/old['sha'],'Nieznany katalog wersji.')
        require(output('git','-C',root,'rev-parse','HEAD')==old['sha'],'Zmieniony HEAD wersji lokalnej.')
    backend_command(root)
    for f in (distribution(root)/'index.html',distribution(root)/'composeApp.js'):
        require(f.is_file() and f.stat().st_size>0,'Brak plików gotowego buildu. Wykonaj start.')
    log("Wznawiam gotową wersję",old['sha'][:12])
    return dict(old)


def launch(args,name,env,cwd):
    with (STATE/(name+'.log')).open('wb') as stream:
        return subprocess.Popen(args,cwd=cwd,env=env,stdin=subprocess.DEVNULL,stdout=stream,
                                stderr=subprocess.STDOUT,start_new_session=True)

def process_ids(public_only=False):
    for p in Path('/proc').glob('[0-9]*/cmdline'):
        try:
            if p.stat().st_uid!=os.getuid(): continue
            args=p.read_bytes().decode(errors='replace').split('\0')
        except OSError:
            continue
        if public_only and '--server.port=18082' not in args and '_gate' not in args and 'gate.py' not in args: continue
        if ('-jar' in args and '--spring.profiles.active=local' in args and
                any(a.startswith(str(STATE/'bundles')+'/') and a.endswith('/app.jar') for a in args)):
            yield int(p.parent.name)
        elif ('io.tripventory.backend.TripventoryApplicationKt' in args and '--spring.profiles.active=local' in args
                and any(a.startswith(('@/workspaces/tripventory/', '@'+str(STATE/'releases')+'/')) and a.endswith(ARG) for a in args)):
            yield int(p.parent.name)
        elif len(args)>2 and ('gate.py'==args[1] and (p.parent/'cwd').resolve()==HOME/'.tv-public'
                              or args[1]==str(SELF) and args[2]=='_gate'):
            yield int(p.parent.name)

def halt(public_only=False):
    for pid in list(process_ids(public_only)):
        try: os.kill(pid,signal.SIGTERM)
        except ProcessLookupError: pass
    for _ in range(60):
        if not list(process_ids(public_only)): return
        time.sleep(1)
    raise RuntimeError("Poprzednia wersja wciąż działa.")

def get(url):
    with request.build_opener(request.ProxyHandler({})).open(url,timeout=10) as res:
        return res.read()

def ready(proc,url):
    for _ in range(180):
        require(proc.poll() is None,'Proces zakończył się podczas startu. Sprawdź ~/.tv-launcher/*.log')
        try: return get(url)
        except OSError: time.sleep(1)
    raise RuntimeError('Brak gotowości aplikacji.')

def copy_public(owner_db):
    import tempfile
    db='shared_'+secrets.token_hex(8)
    with tempfile.TemporaryDirectory(dir=STATE) as folder:
        f=Path(folder)/'copy.dump'
        pg(0,'pg_dump','-Fc','-Z','1','-f',f,owner_db)
        pg(1,'createdb','-T','template0',db)
        pg(1,'pg_restore','-e','--no-owner','-d',db,f)
    return db

LOCALE='composeResources/io.tripventory.compose.resources/files/i18n/en.properties'

def verify_resources(read_asset):
    require(read_asset('tv-active.txt').strip()==b'ok','Brak sygnału aktywności 8082.')
    locale=read_asset(LOCALE)
    require(b'=' in locale and b'<html' not in locale.lower(),'Brak pliku tłumaczeń Compose na 8082.')

def repair_gate():
    candidates=[]
    for pid in process_ids(public_only=True):
        try:
            args=Path(f'/proc/{pid}/cmdline').read_bytes().decode().rstrip('\0').split('\0')
        except FileNotFoundError: continue
        if len(args) in (4,5) and args[1:3]==[str(SELF),'_gate']:
            candidates.append((pid,args))
    require(len(candidates)==1,'Brak działającej bramy. Uruchom public --full, jeśli chcesz udostępnić kopię.')
    pid,args=candidates[0]
    mode=args[4] if len(args)==5 else 'demo'
    require(mode in ('shared','demo') and re.fullmatch('/[a-f0-9]{36}',args[3]),'Nieznany proces bramy.')
    require((web/LOCALE).is_file() and (web/LOCALE).stat().st_size>0,'Brak en.properties w paczce CI.')
    if not (web/'tv-active.txt').exists(): (web/'tv-active.txt').write_text('ok')
    base='http://127.0.0.1:8082/'
    # Confirm that the targeted upstream is serving the app before stopping the old listener.
    get('http://127.0.0.1:18082'+args[3]+'/actuator/health/readiness')
    os.kill(pid,signal.SIGTERM)
    for _ in range(60):
        if pid not in list(process_ids(public_only=True)): break
        time.sleep(0.2)
    require(pid not in list(process_ids(public_only=True)),'Stara brama nadal działa.')
    gate=launch([sys.executable,str(SELF),'_gate',args[3],mode],'gate',clean(),STATE)
    require(b'composeApp.js' in ready(gate,base),'Nieprawidłowa strona startowa.')
    verify_resources(lambda path:get(base+path))
    require(gate.poll() is None,'Proces bramy zakończył działanie.')
    log('Przywrócono zasoby Compose i sygnał aktywności. Tryb',mode)

def start_pair(state,credentials,rows,public_only=False):
    shared=state.get('shared',False)
    first=state.pop('initial_share',False)
    require(not shared or not public_only,'Brak konfiguracji wersji współdzielonej.')
    root=Path(state['root'])
    private=STATE/'private'
    if not public_only: assets(distribution(root),private,False)
    assets(distribution(root),web,True)
    scope='/'+secrets.token_hex(18)
    if not public_only: aero,gemini,quota=credentials
    for i,db in enumerate(state['db']):
        if public_only and not i: continue
        if i and first:
            log('Tworzę odrębną kopię bazy po imporcie byAir.')
            state['db'][1]=db=copy_public(state['db'][0])
        if i and shared: require(db!=state['db'][0],'Wymagana osobna baza.')
        url=f'jdbc:postgresql://127.0.0.1:{PORTS[i]}/{db}'
        env=dict(clean(),DB_URL=url,DB_USERNAME='tripventory',DB_PASSWORD='local-only')
        base='http://127.0.0.1:18082'+scope if i else 'http://127.0.0.1:8081'
        args=['java','-Xmx768m' if i else '-Xmx1600m','-XX:ActiveProcessorCount=2','-XX:TieredStopAtLevel=1',
              *backend_command(root),'--spring.profiles.active=local',
              '--server.address=127.0.0.1','--server.port='+('18082' if i else '8081'),
              '--spring.datasource.url='+url,'--spring.datasource.username=tripventory','--spring.datasource.password=local-only',
              '--tripventory.local.dev.live-reload-enabled=false','--logging.level.io.tripventory=WARN',
              '--tripventory.local.dev.revision='+state['sha'][:12],
              '--tripventory.local.demo-data.enabled='+str(bool(i) and not shared).lower()]
        if i:
            args+=['--server.servlet.context-path='+scope]
            if not shared: args+=['--tripventory.local.demo-data.preview=true',
                   '--tripventory.intelligence.gemini.enabled=false','--tripventory.flight.aerodatabox.enabled=false',
                   '--tripventory.flight.wingbits.enabled=false']
        else:
            args+=['--spring.web.resources.static-locations=file:'+str(private)+'/',
                   '--tripventory.local.preview-app-root=true',
                   '--server.forward-headers-strategy=framework','--spring.web.resources.cache.cachecontrol.no-store=true',
                   '--server.tomcat.accesslog.enabled=true','--server.tomcat.accesslog.directory='+str(STATE),
                   '--server.tomcat.accesslog.prefix=activity','--server.tomcat.accesslog.suffix=.txt',
                   '--server.tomcat.accesslog.rotate=false','--server.tomcat.accesslog.buffered=false',
                   '--server.tomcat.accesslog.pattern=%{X-TV-Active}i']
        if not i or shared:
            env.update(TRIPVENTORY_AERODATABOX_ENABLED='true',TRIPVENTORY_GEMINI_ENABLED='true',
                       TRIPVENTORY_AERODATABOX_API_KEY=aero,TRIPVENTORY_GEMINI_API_KEY=gemini,
                       TRIPVENTORY_AERODATABOX_RAPID_API='true',TRIPVENTORY_AERODATABOX_BASE_URL='https://aerodatabox.p.rapidapi.com',
                       TRIPVENTORY_AERODATABOX_JOURNEY_AUTOMATIC_REFRESH='false',
                       TRIPVENTORY_AERODATABOX_QUOTA_REQUESTS=quota,TRIPVENTORY_AERODATABOX_QUOTA_WINDOW='PT1H',
                       TRIPVENTORY_AERODATABOX_MIN_REQUEST_INTERVAL='PT1S',TRIPVENTORY_AERODATABOX_MAX_IN_FLIGHT='1',
                       TRIPVENTORY_AERODATABOX_BOARD_RESERVE_REQUESTS='0')
        label=('shared' if shared else 'demo') if i else 'owner'
        log('Start',label,state['sha'][:12])
        proc=launch(args,label,env,STATE)
        ready(proc,base+'/actuator/health/readiness')
        if not i:
            get(request.Request(base+'/tv-active.txt',headers={'X-TV-Active':str(int(time.time()))}))
            require(b'composeApp.js' in get(base+'/'),'Brak aplikacji Wasm.')
            if rows: reconcile(rows)
            status=json.loads(get(base+'/api/v1/proposals/travel-text/status'))
            log('Gotowość konfiguracji Gemini',status.get('available'),'loty',status.get('flightLookupAvailable'))
        elif shared:
            status=json.loads(get(base+'/api/v1/proposals/travel-text/status'))
            require(status.get('available') and status.get('flightLookupAvailable'),'Sprawdź konfigurację Gemini i AeroDataBox.')
            if first:
                records=json.loads(get(base+'/api/v1/flights'))+json.loads(get(base+'/api/v1/flights/date-only'))
                require({identity(r) for r in rows}<={flight_key(x) for x in records},'Niepełna kopia byAir.')
                log('Publiczna kopia byAir zweryfikowana',len(rows))
        else:
            for endpoint,n in [('flights',10),('visits',6)]:
                require(len(json.loads(get(base+'/api/v1/'+endpoint)))==n,'Nieprawidłowe dane demo.')
    gate=launch([sys.executable,str(SELF),'_gate',scope,'shared' if shared else 'demo'],'gate',clean(),STATE)
    addr='http://127.0.0.1:8082'
    flights=json.loads(ready(gate,addr+'/api/v1/flights'))
    require(isinstance(flights,list) and (shared or len(flights)==10),'Błąd bramy.')
    require(b'composeApp.js' in get(addr+'/'),'Brak publicznego Wasm.')
    verify_resources(lambda path:get(addr+'/'+path))
    if not shared:
        try: get(request.Request(addr+'/api/v1/flights',method='POST'))
        except error.HTTPError as e: require(e.code==405,'Brak blokady zapisu.')
        else: raise RuntimeError('Publiczny zapis dostępny.')
    else:
        require(json.loads(get(addr+'/api/v1/proposals/travel-text/status')).get('available'),'Brak konfiguracji AI.')
    require(gate.poll() is None,'Port 8082 zajęty.')
    (STATE/'active').touch()

def enrich(db, dataset):
    from zoneinfo import ZoneInfo
    lookup=dataset['zones']
    for row in dataset['rows']:
        for k in (1,2):
            zone=lookup[row[k]]
            require(re.fullmatch(r'[A-Za-z0-9_+/-]+',zone),"Błędna strefa.")
            instant=datetime.datetime.fromisoformat(row[k+2].replace("Z","+00:00"))
            require(instant.astimezone(ZoneInfo(zone)).utcoffset()==instant.utcoffset(),
                    'Niezgodny czas byAir i strefa lotniska.')
    values=','.join("('%s','%s')"%(k,lookup[k]) for k in sorted({x[i] for x in dataset['rows'] for i in (1,2)}))
    sql=f"""WITH zones(code,tz) AS (VALUES {values}), fixed AS (
      UPDATE airport_detail a SET timezone_id=z.tz FROM zones z
      WHERE trim(a.current_iata_code)=z.code AND nullif(trim(a.timezone_id),'') IS NULL
      RETURNING 1) SELECT count(*) FROM fixed"""
    log("Uzupełnione brakujące strefy lotnisk",pg(0,'psql','-XAt','-v','ON_ERROR_STOP=1',db,'-c',sql))

def switch(old,new,credentials,dataset,backup):
    try:
        if dataset: enrich(new['db'][0],dataset)
        start_pair(new,credentials,dataset['rows'] if dataset else [])
        atomic(STATE/'current.json',new)
    except BaseException:
        log("Błąd wdrożenia. Wracam do poprzednich baz i kodu.")
        for label in ('owner','demo','gate'):
            path=STATE/(label+'.log')
            if path.exists(): shutil.copyfile(path,STATE/(label+'.failed.log'))
        halt()
        start_pair(old,credentials,[])
        raise
    if old['sha']!=new['sha'] or old['db']!=new['db']:
        atomic(STATE/'previous.json',backup.name)

def diagnostics():
    # Optional live tests send no personal flight records to a provider.
    for name,path,payload_data in [
        ('Gemini','proposals/travel-text',{'optedIn':True,'text':'I visited Paris, France on 12 May 2023.'}),
        ('AeroDataBox','flights/search-by-number',{'flightNumber':'LH400','departureDate':datetime.date.today().isoformat()})]:
        try:
            req=request.Request('http://127.0.0.1:8081/api/v1/'+path,data=json.dumps(payload_data).encode(),
                                headers={'Content-Type':'application/json'})
            with request.build_opener(request.ProxyHandler({})).open(req,timeout=100) as response:
                data=json.load(response)
            if name=='Gemini':
                log(name,'propozycje',len(data.get('proposals',[])),'pominięte',data.get('skipped'))
            else:
                log(name,'potwierdzone wyniki',sum(x.get('providerCode')=='AERODATABOX' for x in data))
        except error.HTTPError as exc:
            log(name,'HTTP',exc.code)
        except (ValueError,OSError):
            log(name,'brak odpowiedzi')
    for f in (STATE/'owner.log',ROOT/'.local/owner/logs/backend.log'):
        if f.is_file() and 'AeroDataBox authorization or entitlement rejected' in f.read_text(errors='replace'):
            log('W logu znaleziono odmowę dostępu RapidAPI (401/403). Sprawdź subskrypcję i klucz.')
            break

def deploy(action,packet):
    if action=='repair':
        repair_gate()
        return
    if action=='public' and not packet.get('full'):
        ci=packet['ci']
        root=install_ci(ci)
        databases(public_only=True)
        db='demo_'+ci['sha'][:24]
        if not pg(1,'psql','-XAt','postgres','-c',"select 1 from pg_database where datname='"+db+"'"):
            pg(1,'createdb',db)
        state=dict(root=str(root),sha=ci['sha'],run=ci['run'],db=[None,db])
        halt(public_only=True)
        start_pair(state,None,[],public_only=True)
        atomic(STATE/'demo.json',state)
        return
    statefile=STATE/'current.json'
    if action not in ('backup','diagnose','logs'): (STATE/'active').touch()
    if statefile.exists():
        old=read(statefile)
    else:
        old=dict(root=str(ROOT),sha=output('git','-C',ROOT,'rev-parse','HEAD'),db=['tripventory','publicdemo'])
    dataset=packet.get('data')
    if dataset: validate(dataset['rows'])
    credentials=packet.get('keys')
    target=None
    if action=='diagnose':
        diagnostics()
        return
    if action=='rollback':
        ident=packet.get('id') or read(STATE/'previous.json')
        require(re.fullmatch(r'\d{8}-\d{6}',ident),'Błędny identyfikator.')
        target=STATE/'backups'/ident
        verify(target)
        new=read(target/'manifest.json')
        backend_command(Path(new['root']))
    elif action=='resume':
        if packet.get('ci_fallback'):
            require(statefile.exists() and Path(old['root']).parent == STATE/'bundles',
                    'Brak zainstalowanego wydania CI. Poczekaj na komplet artefaktów main.')
        new=cached(old)
    elif action in ('start','update','public'):
        ci=packet['ci']
        root=install_ci(ci)
        new=dict(root=str(root),sha=ci['sha'],run=ci['run'],db=list(old['db']))
        if old.get('shared') or packet.get('full'):
            new['shared']=True
            if not old.get('shared'): new['initial_share']=True
    databases()
    if action=='backup':
        snap=snapshot(old)
    else:
        require(shutil.disk_usage(STATE).free>2*1024**3,'Brak miejsca na bezpieczne wdrożenie.')
        halt()
        try:
            snap=snapshot(old)
            if target or new.get('initial_share') or old['sha']!=new['sha'] or old['root']!=new['root'] or not statefile.exists():
                log("Odtwarzam bazy z kopii")
                new['db']=clone(target or snap)
        except BaseException:
            start_pair(old,credentials,[])
            raise
        switch(old,new,credentials,dataset,snap)
    if action!='backup' and new.get('shared'): log("PUBLIC_SHARED_OK")
    log("BACKUP_ID",snap.name)

def idle_seconds():
    now=int(time.time())
    last=int((STATE/'active').stat().st_mtime)
    for f in STATE.glob('activity*.txt'):
        with f.open('rb') as stream:
            stream.seek(max(0,f.stat().st_size-1024*1024))
            for line in stream:
                val=line.strip()
                if len(val)==10 and val.isdigit() and last<int(val)<=now+20:
                    last=int(val)
    return max(0,now-last)

def remote_main(action):
    STATE.mkdir(mode=0o700,exist_ok=True)
    if action=='logs':
        if (STATE/'current.json').exists():
            active=read(STATE/'current.json')
            log('Aktywna wersja',active['sha'],'CI',active.get('run','legacy'))
        else:
            build_report()
        return
    if action=='idle':
        print(idle_seconds())
        return
    with (STATE/'lock').open('w') as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        done=threading.Event()
        def heartbeat():
            while not done.wait(40):
                log('Praca trwa',action)
        threading.Thread(target=heartbeat,daemon=True).start()
        try:
            deploy(action,json.load(sys.stdin))
        finally:
            done.set()

# Local macOS client. The only persisted credentials are in the login Keychain.
def retry_tunnel(operation):
    """Retry transport setup only, never replay a remote deployment."""
    for pause in (5,10,20,40,None):
        try:
            return operation()
        except (subprocess.CalledProcessError,subprocess.TimeoutExpired) as exc:
            message=(exc.stderr or b'').decode(errors='replace').lower()
            transient=isinstance(exc,subprocess.TimeoutExpired) or any(
                word in message for word in ('i/o timeout','connection reset','connection timed out',
                'tls handshake timeout','temporary failure','connection refused','context deadline exceeded',
                'network is unreachable','unexpected eof','502 bad gateway','503 service unavailable'))
            if not transient:
                raise
            if pause is None:
                raise RuntimeError('Tunel GitHub nadal nie odpowiada po 5 próbach. Sprawdź połączenie przez hotspot i ponów polecenie.') from None
            log('Tunel GitHub chwilowo niedostępny. Ponawiam za',pause,'s.')
            time.sleep(pause)

def gh(*args,**kw):
    if args[:2]==('codespace','ports'):
        return retry_tunnel(lambda: output('gh',*args,stderr=subprocess.PIPE,timeout=70,**kw))
    return output('gh',*args,**kw)

def upload(name):
    data=SELF.read_bytes()
    checksum=hashlib.sha256(data).hexdigest()
    setup=('set -eu; umask 077; test "$(id -un)" = dev; mkdir -p ~/.tv-launcher; '
           'cd ~/.tv-launcher; tmp=$(mktemp); cat >"$tmp"; '
           'echo "'+checksum+'  $tmp" | sha256sum -c - >/dev/null; mv "$tmp" launcher.py')
    log('Łączę z Codespace i sprawdzam kopię launchera.')
    retry_tunnel(lambda: run(*ssh(name,setup),input=data,stderr=subprocess.PIPE,timeout=90))

def execute_remote(name,action,packet):
    # An explicit marker distinguishes a rejected tunnel from an interrupted deployment.
    import tempfile
    cmd=ssh(name,'echo TV_CONNECTED; '+REMOTE+action)
    with tempfile.TemporaryFile() as err:
        with subprocess.Popen(cmd,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=err) as proc:
            first=proc.stdout.readline()
            if not first:
                code=proc.wait()
                err.seek(0)
                detail=err.read()
                if b'error connecting to codespace' in detail.lower() and b'tunnel' in detail.lower():
                    raise subprocess.CalledProcessError(code,cmd,stderr=detail)
                raise RuntimeError('Brak potwierdzenia połączenia SSH. Nie wysłano danych.')
            require(first.strip()==b'TV_CONNECTED','Nierozpoznane powitanie SSH. Nie wysłano danych.')
            log('SSH połączone. Uruchamiam',action)
            proc.stdin.write(json.dumps(packet).encode())
            proc.stdin.close()
            ident=None
            for line in proc.stdout:
                print(line.decode(errors='replace').strip(),flush=True)
                if line.strip().endswith(b'PUBLIC_SHARED_OK'): packet['verified_shared']=True
                m=re.search(rb'BACKUP_ID (\d{8}-\d{6})',line)
                if m: ident=m[1].decode()
            code=proc.wait()
            if code:
                err.seek(0)
                last=err.read().decode(errors='replace').splitlines()
                for msg in last[-10:]:
                    if msg.startswith('Tripventory — ') and not re.search(r'(?i)secret|token|password|https?://|key',msg):
                        log(msg[:300])
                raise RuntimeError('Zdalny proces przerwany. Nie powtarzam wdrożenia. Sprawdź ~/.tv-launcher w Codespace.')
            require(ident or action in ('diagnose','logs','public','repair'),'Brak identyfikatora kopii. Sprawdź stan przed ponowieniem.')
            return ident

def ssh(name,cmd):
    return ['gh','codespace','ssh','-c',name,'--','-T','-o','ForwardAgent=no','-o','ConnectTimeout=20',cmd]

def choose(name):
    if not name:
        choices=json.loads(gh('api','user/codespaces?per_page=100'))['codespaces']
        matches=[x['name'] for x in choices if x['repository']['full_name']==REPO and x['display_name']=='Tripventory Owner byAir']
        require(len(matches)==1,'Wybierz maszynę przez --codespace NAZWA.')
        name=matches[0]
    require(re.fullmatch('[a-z0-9-]+',name),'Nieprawidłowa nazwa.')
    info=json.loads(gh('api','user/codespaces/'+name))
    require(info['repository']['full_name']==REPO and info['owner']['login']==gh('api','user','--jq','.login'),
            'Niezgodne repozytorium lub właściciel.')
    return name,info

def wake(name,info):
    endpoint='user/codespaces/'+name
    if info['state']=='Shutdown':
        gh('api',endpoint+'/start','-X','POST','--silent')
    for _ in range(90):
        if info['state']=='Available': return
        time.sleep(4)
        info=json.loads(gh('api',endpoint))
    raise RuntimeError('Codespace nie jest gotowy.')

def visibility(name,mode):
    gh('codespace','ports','visibility','8082:'+mode,'-c',name)

def port_visibility(name):
    entries=json.loads(gh('codespace','ports','-c',name,'--json','sourcePort,visibility'))
    return {int(x['sourcePort']):x['visibility'].lower() for x in entries}

def check_ports(name, *, close_demo=False):
    """Check sensitive ports and return the original visibility of 8082."""
    p=port_visibility(name)
    previous=p.get(8082)
    # Organization access also exposes a copy outside the owner account. Revoke
    # access before validating other ports so a separate problem cannot block unshare.
    if close_demo and previous not in (None, 'private'):
        if previous != 'public':
            # A narrower remote audience supersedes a stale opt-in on this Mac.
            # Persist it before changing the port so even a failed deploy cannot
            # turn organization-only access into anonymous access on a later start.
            atomic(LOCAL/name/'unshared.json', True)
        visibility(name,'private')
        p=port_visibility(name)
        require(p.get(8082) in (None, 'private'),'Nie potwierdzono prywatności 8082.')
    require(p.get(8081,'private')=='private' and all(p.get(n,'private')=='private' for n in (18082,54329,54330)),
            'Sprawdź prywatność 8081, 18082, 54329 i 54330.')
    return previous

def register_demo(name):
    import socket
    if check_ports(name) is not None: return
    log('Rejestruję przekierowanie portu 8082.')
    with socket.socket() as sock:
        sock.bind(('127.0.0.1',0))
        port=sock.getsockname()[1]
    helper=subprocess.Popen(['gh','codespace','ports','forward','8082:'+str(port),'-c',name],
                            stdin=subprocess.DEVNULL,stdout=subprocess.DEVNULL)
    try:
        for _ in range(12):
            time.sleep(2)
            if check_ports(name) is not None: break
            if helper.poll() is not None: break
    finally:
        if helper.poll() is None:
            helper.terminate()
            try: helper.wait(timeout=8)
            except subprocess.TimeoutExpired:
                helper.kill()
                helper.wait()
    require(check_ports(name) is not None,
            'Brak przekierowania 8082. W Codespace w Ports wybierz Forward a Port → 8082, potem ponów public.')

def anonymous(url,path):
    req=request.Request(url+path,headers={'Accept':'application/json' if path else 'text/html',
                                         'X-Tunnel-Skip-AntiPhishing-Page':'1'})
    with request.urlopen(req,timeout=10) as r:
        require(r.url==req.full_url,'Przekierowanie poza aplikację.')
        return r.read(2000000)

def publish(name,shared=False):
    url='https://'+name+'-8082.app.github.dev/'
    register_demo(name)
    try:
        visibility(name,'public')
        last='brak odpowiedzi'
        for _ in range(10):
            try:
                require(b'composeApp.js' in anonymous(url,''),'Brak strony Tripventory.')
                verify_resources(lambda path:anonymous(url,path))
                if shared:
                    status=json.loads(anonymous(url,'api/v1/proposals/travel-text/status'))
                    require(status.get('available') and status.get('flightLookupAvailable'),'Brak konfiguracji dostawców.')
                else:
                    flights=json.loads(anonymous(url,'api/v1/flights'))
                    require(isinstance(flights,list) and len(flights)==10,'Nieprawidłowy zestaw lotów.')
                require(check_ports(name)=='public','Port nadal prywatny.')
                log("Publiczna edycja bez hasła" if shared else "Publiczne demo bez logowania",url)
                return
            except (OSError,ValueError,RuntimeError) as exc:
                last='HTTP '+str(exc.code) if isinstance(exc,error.HTTPError) else str(exc)[:100]
                time.sleep(2)
        raise RuntimeError('Test bez logowania nie powiódł się. '+last)
    except BaseException:
        visibility(name,'private')
        raise

def credentials(name,reset):
    service='Tripventory-'+name
    def saved():
        return subprocess.run(['security','find-generic-password','-s',service,'-a','owner','-w'],
                              capture_output=True,text=True)
    existing=saved()
    if not reset and existing.returncode==0:
        values=existing.stdout.strip().split(':')
        require(len(values)==3,'Użyj --reset-keys.')
        return values
    def key(label,n):
        while True:
            token=getpass.getpass(label+' (ukryty): ').strip().strip('"\'')
            if n==12 and token.startswith(('AQ.','AIza')):
                log('To wygląda na klucz Google.')
                continue
            if '...' not in token and re.fullmatch(r'[A-Za-z0-9._~+/=-]{%d,2048}'%n,token): return token
            log('Skopiuj pełną wartość samego klucza.')
    a=key('AeroDataBox RapidAPI',12)
    b=key('Gemini',20)
    require(a!=b,'Wklejono ten sam klucz.')
    q=input('AeroDataBox limit/h [30]: ').strip() or '30'
    require(re.fullmatch('[1-9][0-9]?',q),'Limit od 1 do 99.')
    combined=':'.join((a,b,q))
    # No key appears in argv, terminal output or a remote file.
    cmd=f'add-generic-password -U -a owner -s {service} -w "{combined}"\n'
    run('security','-i',input=cmd.encode(),capture_output=True)
    require(saved().stdout.strip()==combined,'Zapis w Pęku kluczy nie powiódł się.')
    return [a,b,q]

REMOTE='python3 -u "$HOME/.tv-launcher/launcher.py" _remote '
def stop_if_idle(name, token, flag):
    # A backup, deployment or download holds this same lock until it finishes.
    with (flag.parent/'client.lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return False
        if read(flag) != token:
            return True
        gh('codespace','stop','-c',name,timeout=90)
        return True


def watch(name,token):
    flag=LOCAL/name/'watch.json'
    while flag.exists() and read(flag)==token:
        time.sleep(30)
        try:
            info=json.loads(gh('api','user/codespaces/'+name,timeout=25))
            if info['state']!='Available': return
            idle=int(output(*ssh(name,REMOTE+'idle'),timeout=35).splitlines()[-1])
            if idle>=IDLE and stop_if_idle(name,token,flag):
                return
        except (OSError,ValueError,subprocess.SubprocessError,IndexError):
            log('Ponawiam odczyt aktywności.')

def arm(name,folder):
    token=secrets.token_hex(16)
    atomic(folder/'watch.json',token)
    with (folder/'watch.log').open('ab') as stream:
        subprocess.Popen([sys.executable,'-I',str(SELF),'_watch',name,token],start_new_session=True,
                         stdin=subprocess.DEVNULL,stdout=stream,stderr=subprocess.STDOUT)
    log("Monitor na Macu — stop po 30 minutach bez aktywności w aplikacji.")

def local_backup(name,folder,ident):
    dest=folder/'backups'/ident
    dest.parent.mkdir(parents=True,exist_ok=True)
    log('Pobieram kopię na Maca',dest)
    run('gh','codespace','cp','-c',name,'-r','remote:.tv-launcher/backups/'+ident,dest)
    verify(dest)
    log("Kopia na Macu sprawdzona",ident)

def select_release(action, packet):
    if action in ('start','update','public'):
        try:
            packet['ci']=select_ci()
        except NoBundle:
            if action!='start':
                raise
            log('Brak kompletu w Actions. Próbuję ostatniego wdrożonego wydania CI.')
            packet['ci_fallback']=True
            return 'resume'
    return action


# One source for shell, interactive prompt, and the local demo wrapper.
GUIDE = """Tripventory — szybki start na Macu

  tripventory status           sprawdź stan maszyny i identyfikatory kopii
  tripventory start            uruchom najnowszą dostępną wersję z CI
  tripventory update           zaktualizuj aplikację i wykonaj kopię
  tripventory stop             zatrzymaj Codespace po zakończeniu pracy

Pierwsze uruchomienie
  1. Potrzebujesz Pythona 3.9+, gh, dostępu do Actions i istniejącego Codespace
     z przygotowaną bazą i katalogami. Launcher nie tworzy maszyny.
     Wymagane na serwerze: użytkownik dev, JDK 21, PostgreSQL 18, PostGIS
     oraz baza właściciela w ~/.tv-owner/db.
     W Terminalu sprawdź dostęp i odśwież zaufany klon.
       gh auth status
       gh codespace list
       git -C "$HOME/GitHub/tripventory" fetch origin main
  2. Jeśli masz już zapisany import i klucze, wystarczy tripventory start.
     Przy pierwszym imporcie użyj kompletnego eksportu JSON launchera byAir.
       tripventory start --byair "$HOME/Downloads/Tripventory-byAir.json"
     Wpisz klucze AeroDataBox (RapidAPI) i Gemini tylko w ukrytych pytaniach.
     Pęk kluczy macOS zapamięta je dla tej maszyny. Domyślny limit to 30/h
     na backend. Import nie łączy się bezpośrednio z kontem byAir.
  3. Poczekaj na adres 8081 i potwierdzenie kopii. W interaktywnym Terminalu
     start i resume otwierają prywatną aplikację. Zaloguj się do GitHuba.
     Monitor zatrzymuje maszynę po 30 min bez aktywności w obu aplikacjach.
     Mac musi być wybudzony i online. Przed uśpieniem użyj tripventory stop.

Wersje i odzyskiwanie
  resume             uruchom zapisaną wersję bez sprawdzania Actions
  backup             pobierz obie bazy na Maca i sprawdź sumy kontrolne
  rollback [ID]      przywróć kod i bazy z kopii na tym samym Codespace
  logs               sprawdź zapisaną wersję lub diagnostykę starego buildu
  diagnose           testuj Gemini i AeroDataBox na żywo, możliwy koszt i szkic
  repair             napraw działającą bramę 8082 bez zmiany jej widoczności

Udostępnianie
  public             przykładowe dane na 8082, tylko odczyt, bez kluczy
  public --full      każdy może czytać, zmieniać i usuwać kopię danych,
                     także przyszłe loty, oraz zużywać limity obu API
  unshare            wyłącz publikację i zapamiętaj to na tym Macu
  Po public --full kolejne starty mogą ponownie udostępnić kopię.
  Przed kolejnym prywatnym startem wykonaj tripventory unshare.

Praca nad kodem
  tripventory next med         wybierz zadanie z poziomu low, med lub high
  tripventory /resume med KATALOG   wznów pracę nad istniejącym zadaniem
  tripventory /check           sprawdź konfigurację runnera
  tripventory /ci PR SHA       odczytaj wynik CI dla pełnego SHA
  tripventory /wait PR SHA     czekaj na CI do godziny bez uruchamiania modelu
  scripts/run-local-demo.sh    lokalne demo syntetyczne z bieżącego checkoutu
  scripts/run-local-demo.sh --codespace   odpowiednik tripventory start

W promptcie Tripventory> wpisuj samo polecenie, np. next med, start lub help.
W Terminalu użyj tripventory help POLECENIE lub tripventory POLECENIE --help.
Przykłady: tripventory help start, tripventory help public, tripventory help next.
"""

TOPICS = {
    'start': """tripventory start [--byair PLIK] [--reset-keys] [--no-open]
  Wznawia przygotowany Codespace. Wybiera najnowszy kompletny JAR i Wasm
  z udanego zadania Build web E2E bundle po pushu na main. Sprawdza SHA-256.
  Gdy main jeszcze się buduje, może wybrać starszy commit. Sprawdź wypisany SHA.
  Gdy brak kompletu, start próbuje ostatniego wdrożenia CI na maszynie.
  Nie kompiluje lokalnie. Otwiera 8081 w Terminalu, chyba że podasz --no-open.
  Bez --byair używa ostatniego importu, potem ~/Downloads/Tripventory-byAir.json.
  Format JSON: rows (numer, IATA wylotu i przylotu, dwa czasy ISO z przesunięciem,
  status landed, landed_actual, scheduled lub cancelled) i zones (IATA → strefa IANA).
  Istniejące loty rozpoznaje po numerze, trasie i dacie. Nie aktualizuje ich.
  Nowy plik musi zawierać wszystkie poprzednie loty. Użyj pełnej ścieżki.
  --reset-keys zastępuje wpis w Pęku kluczy. Nie wpisuj kluczy w poleceniu.
  Przykład: tripventory start --byair "$HOME/Downloads/Tripventory-byAir.json"
  Więcej o pierwszym uruchomieniu: tripventory help""",
    'update': """tripventory update [--byair PLIK] [--reset-keys]
  Pobiera najnowszy kompletny zestaw CI z main. Brak zestawu przerywa update.
  Na czas zmiany wersji oba serwisy są zatrzymane. Powstaje kopia obu baz.
  Przy nieudanym starcie launcher próbuje przywrócić poprzednie wydanie.
  Porównaj SHA w tripventory status. Po wdrożeniu odśwież stronę Cmd+Shift+R.
  To polecenie aktualizuje aplikację. Sam runner odśwież przez
  git -C "$HOME/GitHub/tripventory" fetch origin main.""",
    'resume': """tripventory resume [--no-open] [--byair PLIK] [--reset-keys]
  Wznawia ostatnią zainstalowaną wersję bez pobierania artefaktów CI.
  Nadal korzysta z kluczy, kopii baz i importu byAir. Jeśli brakuje plików
  wydania, użyj tripventory start. Do wznowienia zadania służy /resume.""",
    'status': """tripventory status
  Sprawdza stan i limit bezczynności GitHuba bez uruchamiania maszyny.
  Przy aktywnym Codespace pokazuje zapisany stan wydania i dostępne ID kopii.
  To nie jest test odpowiedzi Gemini ani AeroDataBox.""",
    'stop': """tripventory stop
  Zatrzymuje monitor i cały Codespace, także 8082. Dane zostają do końca
  retencji maszyny. Zatrzymanie nie cofa zgody na przyszłą publikację.
  Jeśli chcesz wycofać zgodę, najpierw użyj tripventory unshare.""",
    'backup': """tripventory backup
  Tworzy kopię obu baz i manifestu w ~/.tv-launcher/backups na Codespace.
  Sprawdza sumy po pobraniu do ~/.tripventory/NAZWA/backups/ID na Macu.
  Pliki nie są szyfrowane przez skrypt. Chroń je i nie dodawaj do Git.
  Zapisz ID. Przykład następnego kroku: tripventory help rollback.""",
    'rollback': """tripventory rollback [YYYYMMDD-HHMMSS] [--reset-keys]
  1. Użyj tripventory status na działającej maszynie i wybierz ID kopii (UTC).
  2. Wpisz tripventory rollback ID, zastępując ID wybraną wartością.
     Bez ID wracasz do punktu sprzed ostatniej zmiany wersji lub baz.
  3. Sprawdź SHA, loty i widoczność 8082. Przywracane są obie bazy i kod.
  Nowsze zmiany pozostają w kopii sprzed operacji. Potrzebujesz katalogu
  wydania i kopii na tym samym Codespace. Sam plik z Maca nie wystarczy.""",
    'public': """tripventory public
  Udostępnia tylko syntetyczne demo do odczytu na porcie 8082 bez logowania.
  Sprawdź komunikat testu anonimowego przed przekazaniem linku.

tripventory public --full [--byair PLIK] [--reset-keys]
  UWAGA! Każdy może skopiować, zmienić i usunąć dane publicznej kopii,
  w tym przyszłe loty. Każdy może zużywać limity Gemini i AeroDataBox.
  Klucze pozostają na serwerze. Ustaw limity kosztów u dostawców.
  Pierwsza publikacja kopiuje bazę prywatną. Potem obie bazy są niezależne.
  Kolejne starty współdzielonej wersji na tym Macu przywracają publikację.
  Aby ją wyłączyć, użyj tripventory unshare. Port 8081 pozostaje prywatny.""",
    'unshare': """tripventory unshare
  Ustawia port 8082 jako prywatny na działającej maszynie. Zapamiętuje
  wyłączenie na tym Macu. Nie usuwa kopii ani danych pobranych przez gości.
  Aby ponownie udostępnić dane, wybierz jawnie public lub public --full.""",
    'logs': """tripventory logs
  Pokazuje zapisany SHA i numer CI lub diagnostykę starszej kompilacji.
  Może wybudzić maszynę. Jeśli tylko sprawdzasz jej stan, użyj status.
  Po przerwaniu SSH sprawdź najpierw tripventory status. Nie ponawiaj
  wdrożenia w ciemno. Logi serwera są w ~/.tv-launcher na Codespace,
  log monitora w ~/.tripventory/NAZWA/watch.log na Macu. Nie publikuj logów.""",
    'diagnose': """tripventory diagnose
  Wymaga działającego backendu 8081. Wysyła fikcyjny tekst o Paryżu do
  Gemini i szuka LH400 w AeroDataBox. Może zużyć płatny limit i utworzyć
  szkic. W razie odmowy sprawdź subskrypcję i tripventory start --reset-keys.""",
    'repair': """tripventory repair
  Restartuje działającą bramę 8082 i sprawdza zasoby Compose oraz sygnał
  aktywności. Nie zmienia widoczności. Jeśli maszyna jest zatrzymana,
  najpierw uruchom wybrany tryb przez start lub public.""",
}

DEV_HELP = """tripventory next low | tripventory next med | tripventory next high
  Pobiera main, wybiera jedno zadanie i rezerwuje je przed startem modelu.
  W promptcie wpisz np. next med. Jeśli zadanie ma już worktree, użyj
  tripventory /resume med KATALOG z oryginalnym poziomem i ścieżką worktree.
  Samo tripventory resume wznawia aplikację w Codespace.
  tripventory /check sprawdza środowisko. /quit zamyka prompt.
  tripventory /ci PR SHA odczytuje stan raz, /wait PR SHA czeka do godziny.
  Podaj numer PR i pełny 40-znakowy SHA gałęzi. Nie uruchamiają modelu."""


def show_help(topic=None):
    if topic is None:
        print(GUIDE)
    elif topic in ('next', '/next', '/check', '/ci', '/wait', '/resume', '/quit'):
        print(DEV_HELP)
    elif topic in TOPICS:
        print(TOPICS[topic])
        print("""
  Wybór maszyny: dopisz --codespace NAZWA lub ustaw TRIPVENTORY_CODESPACE.
  Domyślnie wymagany jest jeden własny Codespace „Tripventory Owner byAir”.
  Nazwę znajdziesz przez gh codespace list.""")
        if topic in ('start', 'resume', 'update', 'rollback'):
            print("  Po public --full kopia może znów być publiczna. Wyłącz ją przez tripventory unshare.")
    else:
        print("Nieznany temat. Wpisz tripventory help.", file=sys.stderr)
        raise SystemExit(2)


def client():
    args=sys.argv[1:]
    if args and args[0]=='help':
        if len(args)>2:
            raise SystemExit(2)
        return show_help(args[1] if len(args)==2 else None)
    if any(flag in args for flag in ('-h','--help')):
        return show_help(args[0] if args[0] in TOPICS else None)
    p=argparse.ArgumentParser(prog='tripventory',allow_abbrev=False,add_help=False,
        usage='tripventory POLECENIE [opcje]  •  tripventory help POLECENIE')
    p.add_argument('action',choices=list(TOPICS))
    p.add_argument('id',nargs='?')
    p.add_argument('--codespace',default=os.getenv('TRIPVENTORY_CODESPACE'))
    p.add_argument('--byair',type=Path)
    p.add_argument('--no-open',action='store_true',help='Nie otwieraj przeglądarki po starcie.')
    p.add_argument('--reset-keys',action='store_true')
    p.add_argument('--full',action='store_true',help='Publiczna edycja i usuwanie, cała kopia danych, limity obu API')
    opt=p.parse_args()
    action=opt.action
    if opt.full and action!='public':
        p.error('--full wymaga polecenia public.')
    if opt.byair and not (opt.full or action in ('start','update','resume')):
        p.error('--byair działa z poleceniami start, update, resume i public --full.')
    if opt.reset_keys and not (opt.full or action in ('start','update','resume','rollback')):
        p.error('--reset-keys wymaga start, update, resume, rollback lub public --full.')
    if opt.no_open and action not in ('start','resume'):
        p.error('--no-open działa tylko z poleceniami start i resume.')
    if opt.id and (action!='rollback' or not re.fullmatch(r'[0-9]{8}-[0-9]{6}',opt.id)):
        p.error('Identyfikator kopii wymaga rollback YYYYMMDD-HHMMSS.')
    name,info=choose(opt.codespace)
    folder=LOCAL/name
    folder.mkdir(parents=True,exist_ok=True,mode=0o700)
    if action=='status':
        print(name,info['state'],'GitHub idle:',info.get('idle_timeout_minutes'),'min')
        if info['state']=='Available':
            print(output(*ssh(name,'cd ~/.tv-launcher && { cat current.json 2>/dev/null || echo pierwsze-wdrozenie-niezakonczone; echo; ls backups 2>/dev/null || true; }')))
        return
    with (folder/'client.lock').open('w') as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        if action=='diagnose':
            require(info['state']=='Available','Diagnose wymaga działającej aplikacji. Użyj start.')
        if action=='repair':
            require(info['state']=='Available','Codespace nie działa. Użyj start, a potem sprawdź stan bramy.')
            require(check_ports(name) in (None, 'private', 'public'),
                    'Port 8082 ma niestandardową widoczność. Użyj unshare przed naprawą.')
            upload(name)
            retry_tunnel(lambda: execute_remote(name,action,{}))
            arm(name,folder)
            if check_ports(name)=='public':
                url='https://'+name+'-8082.app.github.dev/'
                verify_resources(lambda path:anonymous(url,path))
                log('Test publiczny OK: en.properties i tv-active.txt',url)
            else:
                log('Port pozostaje prywatny. Nie zmieniono jego widoczności.')
            return
        if action=='unshare':
            atomic(folder/'unshared.json',True)
            if info['state']=='Available':
                check_ports(name, close_demo=True)
                log('Dostęp publiczny wyłączony. Ponowne udostępnienie przez public albo public --full.')
            elif info['state']=='Shutdown':
                log('Maszyna zatrzymana. Zapamiętano wyłączenie publikacji na tym Macu.')
            else:
                raise RuntimeError('Zapamiętano wyłączenie, ale nie potwierdzono widoczności 8082. Ponów unshare po uruchomieniu maszyny.')
            return
        if action=='stop':
            atomic(folder/'watch.json',None)
            if info['state']!='Shutdown': gh('codespace','stop','-c',name)
            log('Codespace zatrzymany.')
            return
        packet={'id':opt.id,'full':opt.full}
        if opt.full:
            log('UWAGA: każdy może czytać i usuwać dane publicznej kopii, także przyszłe loty, oraz zużywać limity usług.')
        datafile=folder/'byair.json'
        if opt.full or action in ('start','update','resume'):
            path=opt.byair or (datafile if datafile.exists() else HOME/'Downloads'/'Tripventory-byAir.json')
            require(path.is_file(),'Brak eksportu byAir. Podaj --byair /ścieżka/Tripventory-byAir.json.')
            dataset=read(path)
            validate(dataset['rows'])
            require(dataset['zones'],'Brak stref byAir.')
            packet['data']=dataset
            previous=read(datafile)['rows'] if datafile.exists() else []
            require({identity(r) for r in previous}<={identity(r) for r in dataset['rows']},
                    'Nowy plik pomija część poprzedniego importu. Sprawdź daty i trasy.')
            log('Plik byAir',len(dataset['rows']),'lotów')
        action=select_release(action,packet)
        if opt.full or action not in ('backup','diagnose','logs','public'):
            packet['keys']=credentials(name,opt.reset_keys)
        wake(name,info)
        upload(name)
        if 'ci' in packet:
            transfer_ci(name,folder,packet['ci'])
        if action=='logs':
            retry_tunnel(lambda: execute_remote(name,action,{}))
            return
        if action=='diagnose':
            check_ports(name)
            retry_tunnel(lambda: execute_remote(name,action,{}))
            return
        # Backups may also start PostgreSQL. Verify the database ports without
        # changing visibility of an existing demo during a backup.
        was_public=check_ports(name, close_demo=action!='backup') not in (None, 'private')
        if action!='backup':
            atomic(folder/'watch.json',None)
        ident=None
        try:
            ident=retry_tunnel(lambda: execute_remote(name,action,packet))
            if action=='public' and not opt.full:
                atomic(folder/'unshared.json',True)
                publish(name)
                return
            if action!='backup':
                if packet.get('data'): atomic(datafile,packet['data'])
                log('Prywatna aplikacja','https://'+name+'-8081.app.github.dev/')
                require(not opt.full or packet.get('verified_shared'),'Nie potwierdzono udostępnienia kopii.')
                if opt.full:
                    publish(name,True)
                    atomic(folder/'unshared.json',False)
                elif (folder/'unshared.json').is_file() and read(folder/'unshared.json') is False and packet.get('verified_shared'):
                    publish(name,True)
                else:
                    log('8082 pozostaje prywatny. Użyj public dla demo lub public --full dla edytowalnej kopii.')
        except BaseException:
            if was_public and action!='backup':
                log('Sprawdź widoczność 8082. Po błędzie nie ponawiam publikacji.')
            raise
        finally:
            if action!='backup': arm(name,folder)
            if ident: local_backup(name,folder,ident)
        if opt.action in ('start','resume') and not opt.no_open and sys.platform=='darwin' and sys.stdout.isatty():
            subprocess.run(['/usr/bin/open','https://'+name+'-8081.app.github.dev/'],check=False)

if __name__=='__main__':
    os.umask(0o077)
    try:
        mode=sys.argv[1] if len(sys.argv)>1 else ''
        if mode=='_gate':
            scope=sys.argv[2]
            Server(('127.0.0.1',8082),SharedHandler if sys.argv[3:]==['shared'] else Handler).serve_forever()
        elif mode=='_remote': remote_main(sys.argv[2])
        elif mode=='_watch': watch(*sys.argv[2:])
        else: client()
    except (OSError,RuntimeError,ValueError,subprocess.SubprocessError,KeyError) as exc:
        sys.exit('Tripventory — '+str(exc))
