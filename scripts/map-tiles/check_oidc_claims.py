#!/usr/bin/env python3
"""Main-only diagnosis of public claim predicates; never print a raw OIDC claim or token.

This is not a trust decision. Google STS remains the sole authentication gate.
"""
import base64
import json
import os
import sys
import urllib.parse
import urllib.request

PROVIDER = 'projects/424715901681/locations/global/workloadIdentityPools/tv-github/providers/map-tiles'
# auth@v3 requests this HTTPS audience when no audience override is set.
AUDIENCE = 'https://iam.googleapis.com/' + PROVIDER
REQUIRED = {
    'iss': 'https://token.actions.githubusercontent.com',
    'aud': AUDIENCE,
    'repository_id': '1483510976',
    'repository_owner_id': '5467276',
    'repository': 'mkordas/tripventory',
    'ref': 'refs/heads/main',
    'workflow_ref': 'mkordas/tripventory/.github/workflows/map-tiles.yml@refs/heads/main',
    'environment': 'map-tiles',
    'event_name': 'workflow_dispatch',
}
LEGACY_SUB = 'repo:mkordas/tripventory:environment:map-tiles'
IMMUTABLE_SUB = 'repo:mkordas@5467276/tripventory@1483510976:environment:map-tiles'


def summarize(claims):
    if not isinstance(claims, dict):
        raise ValueError('invalid claims')
    result = {key: ('match' if claims.get(key) == value else 'missing' if key not in claims else 'mismatch')
              for key, value in REQUIRED.items()}
    subject = claims.get('sub')
    result['sub_format'] = ('legacy-exact' if subject == LEGACY_SUB else
                            'immutable-exact' if subject == IMMUTABLE_SUB else
                            'missing' if 'sub' not in claims else 'other')
    return result


def decode(token):
    parts = token.split('.')
    if len(parts) != 3 or not all(parts):
        raise ValueError('invalid JWT')
    segment = parts[1]
    return json.loads(base64.b64decode(segment + '=' * (-len(segment) % 4), altchars=b'-_', validate=True))


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def fetch():
    if (os.environ.get('GITHUB_ACTIONS') != 'true'
            or os.environ.get('GITHUB_REPOSITORY') != REQUIRED['repository']
            or os.environ.get('GITHUB_REF') != REQUIRED['ref']
            or os.environ.get('GITHUB_WORKFLOW_REF') != REQUIRED['workflow_ref']
            or os.environ.get('GITHUB_EVENT_NAME') != REQUIRED['event_name']):
        raise ValueError('not an authorized main dispatch')
    if os.environ.get('MAP_TILES_WIF_PROVIDER') != PROVIDER:
        raise ValueError('not the approved provider')
    url = urllib.parse.urlsplit(os.environ['ACTIONS_ID_TOKEN_REQUEST_URL'])
    if url.scheme != 'https' or not url.hostname or not url.hostname.endswith('.actions.githubusercontent.com') or url.username or url.password or url.port not in (None, 443) or url.fragment:
        raise ValueError('unexpected token issuer URL')
    query = [(k, v) for k, v in urllib.parse.parse_qsl(url.query, keep_blank_values=True) if k != 'audience']
    uri = urllib.parse.urlunsplit(url._replace(query=urllib.parse.urlencode(query + [('audience', AUDIENCE)])))
    req = urllib.request.Request(uri, headers={'Authorization': 'Bearer ' + os.environ['ACTIONS_ID_TOKEN_REQUEST_TOKEN'], 'Accept': 'application/json'})
    with urllib.request.build_opener(NoRedirect).open(req, timeout=15) as response:
        body = response.read(65_537)
    if len(body) > 65_536:
        raise ValueError('unexpected token response')
    return decode(json.loads(body)['value'])


def main():
    try:
        result = summarize(fetch())
    except Exception:
        # Do not include an exception, URL, request, response or token in the public log.
        print('OIDC claim diagnosis unavailable (no credentials or claims logged)', file=sys.stderr)
        return 1
    print(json.dumps(result, sort_keys=True))
    return 0


if __name__ == '__main__':
    sys.exit(main())
