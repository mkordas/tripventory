"""GitHub.com REST transport for the canonical queue when gh is absent."""
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

REPO = "mkordas/tripventory"


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def request(path, data=None, method="GET"):
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    if not token:
        raise ValueError
    req = urllib.request.Request(
        f"https://api.github.com/repos/{REPO}/{path}",
        data=json.dumps(data).encode() if data is not None else None, method=method,
        headers={"Authorization": f"Bearer {token}", "Accept": "application/vnd.github+json",
                 "Content-Type": "application/json"})
    with urllib.request.build_opener(NoRedirect).open(req, timeout=20) as res:
        return json.load(res), 'rel="next"' in res.headers.get("Link", "")


def pulls(**filters):
    for page in range(1, 101):
        rows, more = request("pulls?" + urllib.parse.urlencode(dict(filters, per_page=100, page=page)))
        if not isinstance(rows, list):
            raise ValueError
        yield from rows
        if not more:
            return
    raise ValueError("Incomplete pagination")


def run(args):
    if args in (["open"], ["verify"]):
        for row in pulls(state="open"):
            head, base = row["head"], row["base"]
            title = " ".join(row["title"].splitlines()).replace("\t", " ")
            if args == ["open"]:
                print(f"#{row['number']} {title} {head['ref']}")
            else:
                same = bool(head["repo"] and head["repo"]["id"] == base["repo"]["id"])
                print(row["number"], head["ref"], head["sha"], base["ref"],
                      json.dumps(row["draft"]), json.dumps(same), title, sep="\t")
    elif len(args) == 2 and args[0] == "closed":
        for row in pulls(state="closed", head="mkordas:" + args[1]):
            head, base = row["head"], row["base"]
            print(base["ref"], head["ref"], head["sha"], (head["repo"] or {}).get("full_name", ""),
                  base["repo"]["full_name"], "merged" if row["merged_at"] else "closed", sep="\t")
    elif len(args) == 3 and args[0] == "draft" and re.fullmatch(r"tv-\d+-\S+", args[1]):
        row, _ = request("pulls", dict(head=args[1], base="main", title=args[2],
                                       body=sys.stdin.read(), draft=True), "POST")
        print(row["html_url"])
    elif len(args) == 2 and args[0] == "withdraw" and re.fullmatch(r"[1-9]\d*", args[1]):
        request("pulls/" + args[1], {"state": "closed"}, "PATCH")
    else:
        raise ValueError


if __name__ == "__main__":
    try:
        run(sys.argv[1:])
    except (OSError, KeyError, ValueError, TypeError, AttributeError):
        sys.exit("GitHub REST operation unverified. Check repository permissions and connectivity.")
