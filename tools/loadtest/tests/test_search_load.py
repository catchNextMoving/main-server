"""Real SSE-enabled k6 against loopback only: no operating-server traffic or real cookies."""
from collections import Counter
from email import policy
from email.parser import BytesParser
import hashlib
import http.cookies
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import queue
import subprocess
import tempfile
import threading
import time
import unittest

ROOT = Path(__file__).resolve().parents[3]


class FakeApi(BaseHTTPRequestHandler):
    def handle(self):
        try:
            super().handle()
        except ConnectionError:
            pass  # Whole-test abort may reset another VU before it sends a request line.

    def log_message(self, *_):
        pass

    def send(self, payload, cookie=False, status=200):
        content = json.dumps(payload).encode()
        try:
            self.send_response(status)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(content)))
            if cookie:
                self.send_header('Set-Cookie', 'XSRF-TOKEN=fixture%20token; Path=/')
            self.end_headers()
            self.wfile.write(content)
        except ConnectionError:
            pass

    def owner(self):
        cookies = http.cookies.SimpleCookie(self.headers.get('Cookie', ''))
        return int(cookies['WEASEL_SESSION'].value.split('-')[-1])

    def event(self, name, data, owner):
        # Match Spring's no-space fields and split a frame across socket writes.
        frame = f'id:lease-{owner}\nevent:{name}\ndata:' + json.dumps(data) + '\n\n'
        payload = frame.encode()
        midpoint = len(payload) // 2
        self.wfile.write(payload[:midpoint])
        self.wfile.flush()
        self.wfile.write(payload[midpoint:])
        self.wfile.flush()

    def stream(self, owner):
        if self.server.behavior == 'stalled_handshake':
            self.server.stopping.wait(10)
            return
        if self.server.behavior == 'redirect':
            self.send_response(302)
            self.send_header('Location', 'http://127.0.0.1:18765/cookie-sink')
            self.send_header('Content-Length', '0')
            self.end_headers()
            return
        if self.server.behavior == 'invalid_type':
            self.send({'not': 'an event stream'})
            return
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream')
        self.send_header('Cache-Control', 'no-cache')
        self.end_headers()
        with self.server.lock:
            self.server.opens[owner] += 1
            opening = self.server.opens[owner]
            if self.headers.get('Last-Event-ID') == f'lease-{owner}':
                self.server.resumed += 1
            self.server.queues[owner] = queue.Queue()
            events = self.server.queues[owner]
            states = [record for record in self.server.records.values() if record['threadId'] == owner]
        try:
            self.event('connected', {'threadId': owner}, owner)
            self.event('snapshot', {'threadId': owner, 'serverTime': int(time.time()),
                                   'requests': states if opening > 1 else []}, owner)
            while not self.server.stopping.is_set():
                try:
                    name, state = events.get(timeout=0.1)
                except queue.Empty:
                    self.wfile.write(b':keepalive\n\n')
                    self.wfile.flush()
                    continue
                self.event(name, state, owner)
                if name == 'server-restarting':
                    return
        except ConnectionError:
            pass

    def do_GET(self):
        if self.path == '/cookie-sink':
            self.server.redirect_hits += 1
            self.send({})
            return
        owner = self.owner()
        if self.path == '/api/v1/auth/me':
            self.send({'userId': owner, 'sub': f'loadtest:fixture-01:{owner}', 'role': 'admin', 'accountTier': 'FREE'})
        elif self.path == '/api/v1/public/ping':
            self.send({'ok': True}, cookie=True)
        elif self.path.startswith('/api/v1/chart-search/stream?'):
            self.stream(owner)
        elif '/chart-search/requests/' in self.path:
            request_id = int(self.path.rsplit('/', 1)[-1])
            with self.server.lock:
                self.server.audits[request_id] += 1
                record = dict(self.server.records[request_id])
            if self.server.behavior == 'mismatch':
                record['requestId'] += 100
            self.send(record)
        else:
            self.server.unexpected_gets += 1
            self.send({}, status=404)

    def do_POST(self):
        owner = self.owner()
        body = self.rfile.read(int(self.headers['Content-Length']))
        if self.headers.get('X-XSRF-TOKEN') != 'fixture token' or 'multipart/form-data' not in self.headers.get('Content-Type', ''):
            self.send({}, status=403)
        elif self.path == '/api/v1/chat/threads':
            self.send({'id': owner})
        else:
            if (b'images' not in body or b'contentJson' not in body or owner not in self.server.queues
                    or b'name="content"\r\n\r\n\r\n' not in body):
                self.send({}, status=400)
                return
            with self.server.lock:
                multipart = BytesParser(policy=policy.default).parsebytes(
                    ('Content-Type: ' + self.headers['Content-Type'] + '\r\n\r\n').encode() + body)
                uploaded = [part for part in multipart.iter_parts()
                            if part.get_param('name', header='content-disposition') == 'images']
                if len(uploaded) != 1:
                    self.send({}, status=400)
                    return
                image = uploaded[0]
                self.server.images.setdefault(owner, []).append({
                    'name': image.get_filename(), 'contentType': image.get_content_type(),
                    'data': image.get_payload(decode=True)})
                self.server.submissions += 1
                request_id = self.server.submissions
                message_id = request_id * 10
                record = {'requestId': request_id, 'threadId': owner, 'userMessageId': message_id,
                          'assistantMessageId': message_id + 1, 'createdAt': int(time.time()) - 1,
                          'completedAt': int(time.time()), 'status': 'SUCCEEDED', 'stage': 'COMPLETED',
                          'assistantContentJson': {'resultSet': {'resultCount': 0, 'results': []}}}
                self.server.records[request_id] = record
            self.send({'id': message_id})
            events = self.server.queues[owner]
            events.put(('chart-search', dict(record, userMessageId=1, requestId=999)))  # Old completion.
            events.put(('chart-search', dict(record, status='RUNNING', completedAt=None)))
            if self.server.behavior == 'recover':
                events.put(('server-restarting', {'retryAfterMillis': 100}))
            elif self.server.behavior != 'lost':
                events.put(('chart-search', record))
                events.put(('chart-search', record))  # Duplicate terminal must not trigger another search.


@unittest.skipUnless(os.environ.get('K6_BIN'), 'K6_BIN must point to the hardened SSE build')
class SearchLoadTest(unittest.TestCase):
    def run_script(self, behavior='normal', image_set=False, **settings):
        server = ThreadingHTTPServer(('127.0.0.1', 18765), FakeApi)
        server.submissions, server.records, server.lock, server.behavior = 0, {}, threading.Lock(), behavior
        server.opens, server.audits, server.queues = Counter(), Counter(), {}
        server.images = {}
        server.resumed, server.redirect_hits, server.unexpected_gets = 0, 0, 0
        server.stopping = threading.Event()
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            with tempfile.TemporaryDirectory(prefix='search-load-mock-') as directory:
                manifest = Path(directory) / 'accounts.json'
                manifest.write_text(json.dumps({'runId': 'fixture-01', 'accountTier': 'FREE', 'accounts': [
                    {'userId': i, 'subject': f'loadtest:fixture-01:{i}', 'cookie': f'fake-{i}'} for i in range(1, 5)
                ]}))
                image = Path(directory) / 'fixture.png'
                image.write_bytes(b'fake-image-only-for-loopback-api')
                environment = {k: v for k, v in os.environ.items()
                               if not k.lower().endswith('_proxy') and not k.startswith('LOAD_TEST_')}
                environment.update(LOAD_TEST_MOCK='yes', LOAD_TEST_ACK='YES', LOAD_TEST_MANIFEST=str(manifest),
                                   LOAD_TEST_IMAGE=str(image), LOAD_TEST_TIMEOUT_SECONDS='3', K6_NO_USAGE_REPORT='true',
                                   LOAD_TEST_USERS='4', LOAD_TEST_MODE='smoke', LOAD_TEST_MAX_SEARCHES='4',
                                   LOAD_TEST_SECONDS='2')
                if image_set:
                    paths = []
                    for index in range(1, 8):
                        extension = 'png' if index == 2 else 'jpg'
                        path = Path(directory) / f'chart{index}.{extension}'
                        path.write_bytes(f'image-{index}-loopback-only'.encode())
                        paths.append(str(path))
                    environment.pop('LOAD_TEST_IMAGE')
                    environment['LOAD_TEST_IMAGES'] = json.dumps(paths)
                environment.update(settings)
                result = subprocess.run([os.environ['K6_BIN'], 'run', '--quiet', str(ROOT / 'tools/loadtest/search-load.js')],
                                        env=environment, capture_output=True, text=True, encoding='utf-8', timeout=40)
                return result, server
        finally:
            server.stopping.set()
            server.shutdown()
            server.server_close()
            thread.join()

    def test_four_distinct_users_complete_via_sse_with_one_final_get_each(self):
        result, server = self.run_script()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(server.submissions, 4)
        self.assertEqual(list(server.audits.values()), [1] * 4)
        self.assertEqual(server.unexpected_gets, 0)
        self.assertEqual(result.stderr.count('search_record'), 4)

    def test_repeated_searches_reuse_one_connection_per_user(self):
        result, server = self.run_script(LOAD_TEST_MODE='closed', LOAD_TEST_MAX_SEARCHES='40')
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertGreaterEqual(server.submissions, 8)
        self.assertEqual(list(server.opens.values()), [1] * 4)
        self.assertEqual(len(server.audits), server.submissions)
        self.assertTrue(all(count == 1 for count in server.audits.values()))
        self.assertEqual(server.unexpected_gets, 0)

    def test_seven_images_rotate_real_multipart_payloads_for_each_user(self):
        result, server = self.run_script(image_set=True, LOAD_TEST_MODE='closed',
                                         LOAD_TEST_MAX_SEARCHES='80', LOAD_TEST_SECONDS='9')
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(len(server.images), 4)
        for uploads in server.images.values():
            self.assertGreaterEqual(len(uploads), 8)
            for sequence, uploaded in enumerate(uploads):
                index = sequence % 7 + 1
                extension = 'png' if index == 2 else 'jpg'
                self.assertEqual(uploaded['name'], f'chart{index}.{extension}')
                self.assertEqual(uploaded['contentType'], 'image/png' if index == 2 else 'image/jpeg')
                self.assertEqual(uploaded['data'], f'image-{index}-loopback-only'.encode())
        for index in range(1, 8):
            digest = hashlib.sha256(f'image-{index}-loopback-only'.encode()).hexdigest()
            self.assertIn(digest, result.stderr)
        self.assertEqual(list(server.opens.values()), [1] * 4)
        self.assertEqual(len(server.audits), server.submissions)
        self.assertTrue(all(count == 1 for count in server.audits.values()))
        self.assertEqual(server.unexpected_gets, 0)

    def test_reconnect_uses_last_event_id_and_sse_snapshot_without_resubmission(self):
        result, server = self.run_script('recover')
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(server.submissions, 4)
        self.assertEqual(server.resumed, 4)
        self.assertEqual(result.stderr.count('snapshot'), 4)

    def test_missing_sse_completion_is_failure_even_when_final_api_says_success(self):
        result, server = self.run_script('lost')
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(server.submissions, 4)
        self.assertTrue(server.audits)
        self.assertTrue(all(count == 1 for count in server.audits.values()))
        self.assertIn('search_abort', result.stderr)

    def test_wrong_final_identity_aborts_without_retrying_submission(self):
        result, server = self.run_script('mismatch')
        self.assertNotEqual(result.returncode, 0)
        self.assertLessEqual(server.submissions, 4)
        self.assertIn('search_abort', result.stderr)

    def test_redirect_is_not_followed_and_does_not_submit(self):
        result, server = self.run_script('redirect')
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(server.redirect_hits, 0)
        self.assertEqual(server.submissions, 0)

    def test_non_sse_content_type_does_not_submit(self):
        result, server = self.run_script('invalid_type')
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(server.submissions, 0)

    def test_stalled_handshake_is_bounded_without_submitting(self):
        started = time.monotonic()
        result, server = self.run_script('stalled_handshake')
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(server.submissions, 0)
        self.assertLess(time.monotonic() - started, 8)


if __name__ == '__main__':
    unittest.main()
