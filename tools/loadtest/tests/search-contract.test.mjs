import test from 'node:test';
import assert from 'node:assert/strict';
import { validateManifest, matchEvent, verifyStatus } from '../search-contract.mjs';
import { parseImages, imageForRequest } from '../image-input.mjs';

test('ordered images preserve names and MIME types and wrap after the last entry', () => {
  const paths = ['testImg1.jpg', 'testImg2.png', 'testImg3.jpg', 'test4.jpg', 'test5.jpg', 'test6.jpg', 'testImg7.jpg'];
  const images = parseImages(undefined, JSON.stringify(paths));
  assert.deepEqual(Array.from({ length: 15 }, (_, index) => imageForRequest(images, index).name),
    [...paths, ...paths, paths[0]]);
  assert.deepEqual(images.map(image => image.contentType), ['image/jpeg', 'image/png', ...Array(5).fill('image/jpeg')]);
  assert.equal(imageForRequest(images, 7).index, 1);
  assert.equal(parseImages('C:\\charts\\chart.JPG')[0].name, 'chart.JPG');
  assert.equal(parseImages('/charts/chart.png')[0].contentType, 'image/png');
});

test('invalid or ambiguous image inputs fail before requests', () => {
  for (const values of [[], Array(65).fill('chart.jpg'), ['chart.gif'], [''], [null], ['https://host/chart.jpg'],
    ['chart.jpg\n'], ['chart.jpg', 'chart.jpg'], ['C:\\charts\\chart.jpg', 'C:/charts/chart.jpg']]) {
    assert.throws(() => parseImages(undefined, JSON.stringify(values)));
  }
  assert.throws(() => parseImages());
  assert.throws(() => parseImages(undefined, '{}'));
  assert.throws(() => parseImages(undefined, 'invalid-json'));
  assert.throws(() => parseImages('chart.jpg', '["chart.png"]'));
  assert.throws(() => imageForRequest([], 0));
  assert.throws(() => imageForRequest([{}], -1));
});

test('each VU must own a unique fixture account and session', () => {
  const manifest = { runId: 'fixture-01', accountTier: 'FREE', accounts: [
    { userId: 1, subject: 'loadtest:fixture-01:1', cookie: 'fake-a' },
    { userId: 2, subject: 'loadtest:fixture-01:2', cookie: 'fake-b' },
  ] };
  validateManifest(manifest, 2);
  assert.throws(() => validateManifest(manifest, 3));
  manifest.accounts[1].cookie = 'fake-a';
  assert.throws(() => validateManifest(manifest, 2));
});

test('SSE correlation ignores old messages but rejects changed thread/request identity', () => {
  const event = { requestId: 100, threadId: 2, userMessageId: 4, status: 'RUNNING' };
  assert.equal(matchEvent(event, 2, 5, null), false);
  assert.equal(matchEvent(event, 2, 4, null), true);
  assert.equal(matchEvent(event, 2, 4, 100), true);
  assert.throws(() => matchEvent(event, 1, 4, 100));
  assert.throws(() => matchEvent(event, 2, 4, 101));
  assert.throws(() => matchEvent({ ...event, status: 'SUCCEEDED' }, 2, 4, 100));
});

test('terminal state requires exact request/thread/message and valid completion time', () => {
  const status = { requestId: 1, threadId: 2, userMessageId: 3, status: 'RUNNING', createdAt: 10, completedAt: null };
  assert.equal(verifyStatus(status, 1, 2, 3), false);
  assert.throws(() => verifyStatus(status, 1, 2, 4));
  status.status = 'SUCCEEDED';
  assert.throws(() => verifyStatus(status, 1, 2, 3));
  status.completedAt = 9;
  assert.throws(() => verifyStatus(status, 1, 2, 3));
  status.completedAt = 20;
  assert.equal(verifyStatus(status, 1, 2, 3), true);
});
