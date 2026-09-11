"""After stopping k6, delete only this run's terminal-search threads via the normal API.

Then use the server-side audit-search/purge-search CLI to verify files and remove DB rows.
"""
import argparse
import http.client
import http.cookies
import json
import re
import socket
import ssl
import time
from pathlib import Path
from urllib.parse import unquote

TERMINAL = {'SUCCEEDED', 'FAILED', 'CANCELLED', 'NEEDS_INPUT'}


class LanConnection(http.client.HTTPSConnection):
    def connect(self):
        connection = socket.create_connection(('172.30.1.200', 443), self.timeout)
        self.sock = self._context.wrap_socket(connection, server_hostname='catchnexttrading.com')


class Api:
    def __init__(self, account):
        self.cookie = account['cookie']
        self.csrf = None

    def request(self, method, path):
        if not path.startswith('/api/v1/') or any(c in path + self.cookie for c in '\r\n'):
            raise ValueError('Unsafe request path or cookie')
        time.sleep(0.25)  # Sequential cleanup stays below the normal per-IP limit.
        headers = {'Cookie': 'WEASEL_SESSION=' + self.cookie}
        if self.csrf is not None:
            headers['Cookie'] += '; XSRF-TOKEN=' + self.csrf
            if method == 'DELETE':
                decoded = unquote(self.csrf)
                if '\r' in decoded or '\n' in decoded:
                    raise ValueError('Invalid CSRF token')
                headers['X-XSRF-TOKEN'] = decoded
        elif method == 'DELETE':
            raise ValueError('CSRF bootstrap required')
        client = LanConnection('catchnexttrading.com', timeout=20, context=ssl.create_default_context())
        try:
            client.request(method, path, headers=headers)
            response = client.getresponse()  # http.client does not follow redirects or use environment proxies.
            body = response.read()
            expected = 204 if method == 'DELETE' else 200
            if response.status != expected:
                raise RuntimeError(f'Cleanup request failed with HTTP {response.status}; response omitted')
            for key, value in response.getheaders():
                if key.lower() == 'set-cookie':
                    cookies = http.cookies.SimpleCookie(value)
                    if 'XSRF-TOKEN' in cookies:
                        self.csrf = cookies['XSRF-TOKEN'].value
            return json.loads(body) if body else None
        finally:
            client.close()


def validate(manifest, run_id):
    if not re.fullmatch(r'[a-z0-9][a-z0-9-]{7,39}', run_id) or manifest.get('runId') != run_id:
        raise ValueError('Exact run confirmation is required')
    accounts = manifest.get('accounts', [])
    if not 1 <= len(accounts) <= 64:
        raise ValueError('Invalid fixture count')
    ids = set()
    for index, account in enumerate(accounts, 1):
        if (account['subject'] != f'loadtest:{run_id}:{index}' or not isinstance(account['userId'], int)
                or account['userId'] < 1 or account['userId'] in ids):
            raise ValueError('Fixture identity mismatch')
        ids.add(account['userId'])


def require_idle(client, thread_id):
    cursor = None
    seen = set()
    for _ in range(1000):
        path = f'/api/v1/chat/threads/{thread_id}/messages?limit=100'
        if cursor is not None:
            path += f'&beforeMessageId={cursor}'
        page = client.request('GET', path)
        if page.get('threadId') != thread_id:
            raise ValueError('Message page ownership mismatch')
        for message in page['messages']:
            content = message.get('contentJson') or {}
            request_id = content.get('requestId') if message.get('role') == 'ASSISTANT' else None
            if request_id is None:
                continue
            if not isinstance(request_id, int) or request_id < 1:
                raise ValueError('Invalid search identifier')
            status = client.request('GET', f'/api/v1/chart-search/requests/{request_id}')
            if (status.get('threadId') != thread_id or status.get('requestId') != request_id
                    or status.get('status') not in TERMINAL):
                raise RuntimeError('Search is active, unknown, or belongs to a different thread; do not cancel implicitly')
        cursor = page.get('nextBeforeMessageId')
        if cursor is None:
            return
        if not isinstance(cursor, int) or cursor <= 0 or cursor in seen:
            raise ValueError('Invalid message pagination cursor')
        seen.add(cursor)
    raise RuntimeError('Unexpected message history size; manual inspection required')


def cleanup(manifest, factory=Api):
    run_id = manifest['runId']
    deleted = []
    for account in manifest['accounts']:
        client = factory(account)
        me = client.request('GET', '/api/v1/auth/me')
        if me.get('userId') != account['userId'] or me.get('sub') != account['subject'] or me.get('role') != 'admin':
            raise ValueError('Authentication does not match this fixture account')
        client.request('GET', '/api/v1/public/ping')
        seen = set()
        for _ in range(1000):
            threads = client.request('GET', '/api/v1/chat/threads?limit=100')['threads']
            if not threads:
                break
            for thread in threads:
                thread_id = thread['id']
                if (not isinstance(thread_id, int) or thread_id <= 0 or thread_id in seen
                        or not thread['title'].startswith(f'loadtest-{run_id}-')):
                    raise ValueError('Unexpected thread outside this run; refusing deletion')
                require_idle(client, thread_id)
                client.request('DELETE', f'/api/v1/chat/threads/{thread_id}')
                seen.add(thread_id)
                deleted.append(thread_id)
        else:
            raise RuntimeError('Unexpected thread count; manual inspection required')
    return {'runId': run_id, 'deletedThreadIds': deleted, 'databasePurged': False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--manifest', type=Path, required=True)
    parser.add_argument('--confirm-run', required=True)
    args = parser.parse_args()
    manifest = json.loads(args.manifest.read_text())
    validate(manifest, args.confirm_run)
    print(json.dumps(cleanup(manifest)))


if __name__ == '__main__':
    main()
