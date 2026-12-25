#!/usr/bin/env python3
"""Bounded public HTTPS source reader; share exact response/failure cache, never infer facts."""
import argparse
import datetime
import email.utils
import fcntl
import hashlib
from html.parser import HTMLParser
import ipaddress
import json
import os
from pathlib import Path
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

MAX_BYTES = 8 * 1024 * 1024
SUCCESS_TTL = 600
FAILURE_TTL = 120
CACHE = Path.home() / ".cache/tripventory/public-sources"


def public_url(url):
    p = urllib.parse.urlsplit(url)
    if (p.scheme != "https" or not p.hostname or p.username or p.password or p.fragment
            or p.port not in (None, 443) or "." not in p.hostname
            or any(k.lower() in {"token", "key", "api_key", "signature", "password", "access_token"}
                   for k, _ in urllib.parse.parse_qsl(p.query))):
        raise ValueError("Only public HTTPS sources without credentials are supported")
    for addr in socket.getaddrinfo(p.hostname, 443, type=socket.SOCK_STREAM):
        if not ipaddress.ip_address(addr[4][0]).is_global:
            raise ValueError("Non-public source address")
    return url


class PublicRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        public_url(newurl)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def retry_after(value, now):
    if not value:
        return FAILURE_TTL
    try:
        seconds = int(value)
    except ValueError:
        try:
            when = email.utils.parsedate_to_datetime(value)
            if when.tzinfo is None:
                when = when.replace(tzinfo=datetime.timezone.utc)
            seconds = when.timestamp() - now
        except (ValueError, TypeError, OverflowError):
            seconds = 0
    return max(FAILURE_TTL, seconds)


def fetch(url):
    try:
        public_url(url)
        opener = urllib.request.build_opener(PublicRedirect())
        with opener.open(urllib.request.Request(url, headers={"User-Agent": "Tripventory public research"}),
                         timeout=20) as response:
            data = response.read(MAX_BYTES + 1)
            if len(data) > MAX_BYTES:
                return None, {"status": "oversized", "ttl": FAILURE_TTL}
            return data, {"status": "ok", "type": response.headers.get_content_type(), "ttl": SUCCESS_TTL}
    except urllib.error.HTTPError as error:
        return None, {"status": f"http_{error.code}", "ttl": retry_after(error.headers.get("Retry-After"), time.time())
                      if error.code in (429, 503) else FAILURE_TTL}
    except (OSError, urllib.error.URLError):
        return None, {"status": "unavailable", "ttl": FAILURE_TTL}


def atomic(path, value):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as handle:
        temp = Path(handle.name)
        try:
            handle.write(value)
            handle.close()
            temp.replace(path)
        finally:
            temp.unlink(missing_ok=True)


def cached(url, directory=CACHE):
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    if directory.is_symlink() or directory.stat().st_uid != os.getuid() or directory.stat().st_mode & 0o077:
        raise ValueError("Unsafe cache directory")
    key = hashlib.sha256(url.encode()).hexdigest()
    meta, payload, lock = [directory / (key + suffix) for suffix in (".json", ".body", ".lock")]
    with os.fdopen(os.open(lock, os.O_CREAT | os.O_WRONLY | os.O_NOFOLLOW, 0o600), "w") as handle:
        fcntl.flock(handle, fcntl.LOCK_EX)
        if meta.is_symlink() or payload.is_symlink():
            raise ValueError("Unsafe cache entry")
        try:
            info = json.loads(meta.read_text())
            if 0 <= time.time() - info["time"] < info["ttl"]:
                data = payload.read_bytes() if info["status"] == "ok" else None
                if data is None or (len(data) <= MAX_BYTES and hashlib.sha256(data).hexdigest() == info["sha256"]):
                    return data, info, True
        except (OSError, ValueError, TypeError, KeyError):
            pass
        data, info = fetch(url)
        info["time"] = time.time()
        if data is not None:
            info["sha256"] = hashlib.sha256(data).hexdigest()
            atomic(payload, data)
        else:
            payload.unlink(missing_ok=True)
        atomic(meta, json.dumps(info).encode())
        return data, info, False


# PDFKit is already part of macOS; no package install/paid provider or OCR guess.
PDFKIT = """ObjC.import('PDFKit');
function run(argv) {
  const doc = $.PDFDocument.alloc.initWithURL($.NSURL.fileURLWithPath(argv[0]));
  if (!doc || doc.isNil()) throw Error('Unreadable PDF');
  let pages = [];
  for (let i=0; i<Math.min(Number(doc.pageCount), 100); i++) {
    const page = doc.pageAtIndex(i);
    if (page && !page.isNil()) pages.push(ObjC.unwrap(page.string) || '');
  }
  return pages.join('\\n');
}"""


def pdf_text(data):
    with tempfile.TemporaryDirectory(prefix="tripventory-pdf-") as directory:
        path = Path(directory) / "document.pdf"
        path.write_bytes(data)
        if shutil.which("pdftotext"):
            argv = ["pdftotext", "-f", "1", "-l", "100", "-layout", str(path), "-"]
        elif sys.platform == "darwin" and Path("/usr/bin/osascript").is_file():
            script = Path(directory) / "extract.js"
            script.write_text(PDFKIT)
            argv = ["/usr/bin/osascript", "-l", "JavaScript", str(script), str(path)]
        else:
            raise ValueError("PDF extractor unavailable (pdftotext or macOS PDFKit)")
        result = subprocess.run(argv, capture_output=True, timeout=30, check=True)
        if not result.stdout.strip():
            raise ValueError("PDF text unavailable (possibly scanned); no evidence")
        return result.stdout.decode("utf-8", errors="replace")


class TextHTML(HTMLParser):
    def __init__(self):
        super().__init__()
        self.parts = []
        self.hidden = 0

    def handle_starttag(self, tag, attrs):
        if tag in {"script", "style"}:
            self.hidden += 1

    def handle_endtag(self, tag):
        if tag in {"script", "style"} and self.hidden:
            self.hidden -= 1

    def handle_data(self, data):
        if not self.hidden:
            self.parts.append(data.strip())


def extract(data, content_type):
    if content_type == "application/pdf" or data.startswith(b"%PDF-"):
        return pdf_text(data)
    if content_type == "text/html":
        parser = TextHTML()
        parser.feed(data.decode("utf-8", errors="replace"))
        return "\n".join(parser.parts)
    if content_type.startswith("text/") or content_type in {"application/json", "application/xml"}:
        return data.decode("utf-8", errors="replace")
    raise ValueError("Unsupported source media type; no evidence")


def excerpts(text, terms, limit=3000):
    # Return bounded context only, never raw full source/headers.
    if not terms:
        return text[:limit].strip()
    hits = []
    for term in terms:
        index = text.casefold().find(term.casefold())
        if index >= 0:
            hits.append(text[max(0, index - 180):index + len(term) + 360].strip())
    return "\n---\n".join(dict.fromkeys(hits))[:limit]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("url")
    parser.add_argument("--find", action="append", required=True, help="exact source term; repeat as needed")
    args = parser.parse_args()
    def deadline(_signum, _frame):
        raise TimeoutError("Source deadline exceeded")
    signal.signal(signal.SIGALRM, deadline)
    signal.alarm(60)
    try:
        # Validate syntax before reading cache, no DNS/network for cached failures.
        p = urllib.parse.urlsplit(args.url)
        if p.scheme != "https" or not p.hostname or p.username or p.password:
            raise ValueError("Only public HTTPS sources are supported")
        data, info, hit = cached(args.url)
        print(f"SOURCE_STATUS={info['status']} CACHE={'hit' if hit else 'miss'}")
        if data is None:
            return 2
        snippet = excerpts(extract(data, info["type"]), args.find)
        if not snippet:
            print("NO_MATCH: source facts remain unverified")
            return 2
        print(snippet)
        return 0
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        print(f"SOURCE_STATUS=unverified ({type(error).__name__})", file=sys.stderr)
        return 2
    finally:
        signal.alarm(0)


if __name__ == "__main__":
    sys.exit(main())
