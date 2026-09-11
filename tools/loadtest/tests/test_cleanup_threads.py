import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location('cleanup_threads', Path(__file__).parents[1] / 'cleanup_threads.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class Client:
    def __init__(self, account, active=False, foreign=False):
        self.account, self.active, self.foreign, self.deleted = account, active, foreign, False

    def request(self, method, path):
        if path.endswith('/auth/me'):
            return {'userId': self.account['userId'], 'sub': self.account['subject'], 'role': 'admin'}
        if path.endswith('/ping'):
            return {}
        if path.endswith('threads?limit=100'):
            return {'threads': [] if self.deleted else [{'id': 1, 'title': 'unrelated' if self.foreign else 'loadtest-fixture-01-1'}]}
        if '/messages?' in path:
            return {'threadId': 1, 'messages': [{'role': 'ASSISTANT', 'contentJson': {'requestId': 2}}]}
        if '/requests/' in path:
            return {'threadId': 1, 'requestId': 2, 'status': 'RUNNING' if self.active else 'SUCCEEDED'}
        if method == 'DELETE':
            self.deleted = True


class CleanupTest(unittest.TestCase):
    def setUp(self):
        self.manifest = {'runId': 'fixture-01', 'accounts': [{'userId': 1, 'subject': 'loadtest:fixture-01:1', 'cookie': 'fake'}]}

    def test_deletes_only_terminal_owned_threads(self):
        module.validate(self.manifest, 'fixture-01')
        result = module.cleanup(self.manifest, Client)
        self.assertEqual(result['deletedThreadIds'], [1])
        self.assertFalse(result['databasePurged'])

    def test_active_search_is_not_implicitly_cancelled(self):
        client = Client(self.manifest['accounts'][0], active=True)
        with self.assertRaises(RuntimeError):
            module.cleanup(self.manifest, lambda _: client)
        self.assertFalse(client.deleted)

    def test_foreign_thread_is_not_deleted(self):
        client = Client(self.manifest['accounts'][0], foreign=True)
        with self.assertRaises(ValueError):
            module.cleanup(self.manifest, lambda _: client)
        self.assertFalse(client.deleted)

    def test_run_confirmation_cannot_be_changed(self):
        with self.assertRaises(ValueError):
            module.validate(self.manifest, 'fixture-02')


if __name__ == '__main__':
    unittest.main()
