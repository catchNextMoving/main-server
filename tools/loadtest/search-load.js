import http from 'k6/http';
import sse from 'k6/x/sse';
import { sleep } from 'k6';
import exec from 'k6/execution';
import { sha256 } from 'k6/crypto';
import { Counter, Rate, Trend } from 'k6/metrics';
import { multipartText, matchEvent, verifyStatus, validateManifest, terminalStates, successfulResult } from './search-contract.mjs';
import { parseImages, imageForRequest } from './image-input.mjs';

const manifest = JSON.parse(open(__ENV.LOAD_TEST_MANIFEST));
const images = parseImages(__ENV.LOAD_TEST_IMAGE, __ENV.LOAD_TEST_IMAGES).map(input => {
  const data = open(input.path, 'b');
  if (!data.byteLength) throw new Error('Image file is empty: ' + input.name);
  return { ...input, data, sha256: sha256(data, 'hex') };
});
const users = Number(__ENV.LOAD_TEST_USERS || 4);
const mode = __ENV.LOAD_TEST_MODE || 'smoke';
const durationSeconds = Number(__ENV.LOAD_TEST_SECONDS || 120);
const budget = Number(__ENV.LOAD_TEST_MAX_SEARCHES || 4);
const timeoutSeconds = Number(__ENV.LOAD_TEST_TIMEOUT_SECONDS || 120);
const mock = __ENV.LOAD_TEST_MOCK === 'yes';
const base = mock ? 'http://127.0.0.1:18765' : 'https://catchnexttrading.com';
validateManifest(manifest, users);
if (__ENV.LOAD_TEST_ACK !== 'YES' || !['smoke', 'closed', 'arrival'].includes(mode)
    || !Number.isInteger(budget) || budget < users || budget > 1000
    || !Number.isInteger(durationSeconds) || durationSeconds < 1 || durationSeconds > 600
    || !Number.isInteger(timeoutSeconds) || timeoutSeconds < 2 || timeoutSeconds > 300) {
  throw new Error('Explicit acknowledgment and bounded workload settings are required');
}
const arrivalRate = Number(__ENV.LOAD_TEST_RATE_PER_MINUTE || 4);
if (!Number.isInteger(arrivalRate) || arrivalRate < 1 || arrivalRate > 600) throw new Error('Invalid arrival rate');
// A closed-model iteration is an entire user session, not an individual search.
const scenario = mode !== 'arrival'
  ? { executor: 'per-vu-iterations', vus: users, iterations: 1,
      maxDuration: (durationSeconds + timeoutSeconds + 90) + 's' }
  : { executor: 'constant-arrival-rate', rate: arrivalRate, timeUnit: '1m', duration: durationSeconds + 's',
      preAllocatedVUs: users, maxVUs: users };
scenario.gracefulStop = (timeoutSeconds + 30) + 's';
export const options = {
  scenarios: { search: scenario },
  hosts: mock ? {} : { 'catchnexttrading.com': '172.30.1.200' },
  noCookiesReset: true,
  maxRedirects: 0,
  systemTags: ['status', 'method', 'name', 'scenario', 'expected_response'],
  thresholds: {
    search_failed: ['rate<0.05'], search_completed: ['count>0'],
    search_sse_deadline_exceeded: ['count==0'], search_budget_exhausted: ['count==0'],
  },
};

const attempts = new Counter('search_attempted');
const admissions = new Counter('search_admitted');
const completed = new Counter('search_completed');
const failed = new Rate('search_failed');
const observed = new Trend('search_sse_observed_ms', true);
const firstEvent = new Trend('search_first_event_ms', true);
const serverCompletion = new Trend('search_server_completion_ms', true);
const admission = new Trend('search_admission_ms', true);
const terminalOutcomes = new Counter('search_terminal_outcomes');
const budgetExhausted = new Counter('search_budget_exhausted');
const streamOpens = new Counter('search_sse_connections');
const reconnects = new Counter('search_sse_reconnects');
const disconnects = new Counter('search_sse_disconnects');
const recovered = new Counter('search_sse_snapshot_completions');
const deadlines = new Counter('search_sse_deadline_exceeded');
let threadId = null, csrf = null;

function params(name, mutating = false) {
  return { redirects: 0, timeout: '20s', tags: { name },
    headers: mutating ? { 'X-XSRF-TOKEN': csrf } : {} };
}
function decode(response, expected = 200) {
  if (response.status !== expected) throw new Error('Unexpected HTTP status ' + response.status);
  try { return response.json(); } catch (_) { throw new Error('Invalid JSON response'); }
}
function initialize(account) {
  http.cookieJar().set(base, 'WEASEL_SESSION', account.cookie, { path: '/', secure: !mock });
  const me = decode(http.get(base + '/api/v1/auth/me', params('auth_me')));
  if (me.userId !== account.userId || me.sub !== account.subject || me.role !== 'admin' || me.accountTier !== 'FREE') {
    throw new Error('Authenticated identity does not match the assigned fixture');
  }
  const ping = http.get(base + '/api/v1/public/ping', params('csrf_bootstrap'));
  if (ping.status !== 200) throw new Error('CSRF bootstrap failed');
  if (!mock && ping.headers['X-Catchnext-Loadtest-Exempt'] !== '1') {
    throw new Error('Development PC rate-limit exemption was not verified');
  }
  const xsrf = http.cookieJar().cookiesForURL(base)['XSRF-TOKEN'];
  if (!xsrf || !xsrf.length) throw new Error('CSRF cookie missing');
  csrf = decodeURIComponent(xsrf[0]);
  const boundary = 'fixture-' + manifest.runId + '-' + exec.vu.idInTest;
  const requestParams = params('thread_create', true);
  requestParams.headers['Content-Type'] = 'multipart/form-data; boundary=' + boundary;
  const created = decode(http.post(base + '/api/v1/chat/threads', multipartText({
    title: 'loadtest-' + manifest.runId + '-' + exec.vu.idInTest, content: 'Synthetic load test setup',
  }, boundary), requestParams));
  if (!Number.isSafeInteger(created.id)) throw new Error('Invalid thread identifier');
  threadId = created.id;
  console.log(JSON.stringify({ type: 'fixture_thread', runId: manifest.runId, userId: account.userId, threadId }));
}

export default function () {
  budgetExhausted.add(0);
  deadlines.add(0);
  if (mode === 'arrival' && exec.scenario.iterationInTest >= budget) {
    budgetExhausted.add(1);
    exec.test.abort('Search budget exhausted; arrival-rate measurement is censored');
    return;
  }
  const account = manifest.accounts[exec.vu.idInTest - 1];
  const quota = mode === 'closed' ? Math.floor((budget - exec.vu.idInTest) / users) + 1 : 1;
  const records = [];
  let active = null, fatal = null, done = false, lastEventId = null, retrySeconds = 3;
  let streamAttempts = 0, measurementEnd = null;

  function submit(client) {
    // Each closed-session VU starts at image 1. Arrival iterations rotate globally.
    const image = imageForRequest(images, mode === 'arrival' ? exec.scenario.iterationInTest : records.length);
    active = { startedAt: Date.now(), messageId: null, requestId: null, event: null, observedAt: null,
      imageName: image.name, imageIndex: image.index, imageSha256: image.sha256 };
    records.push(active); // Ambiguous submissions are retained, never retried.
    client.setTimeout(timeoutSeconds * 1000);
    attempts.add(1);
    const submitted = http.post(base + '/api/v1/chat/threads/' + threadId + '/messages', {
      content: '', // Run labels belong in logs/title, never in the image-search prompt.
      contentJson: http.file(JSON.stringify({ resultLimit: 10, resultOffset: 0, searchPreferences: {
        searchProfile: 'fixed_window', timeframeMode: 'ANY_TIMEFRAME', symbolMode: 'ANY_SYMBOL',
        assetScope: 'ANY_ASSET_CLASS', instrumentTypeScope: 'ANY', productFormScope: 'ANY',
      } }), 'settings.json', 'application/json'),
      images: http.file(image.data, image.name, image.contentType),
    }, params('search_submit', true));
    admission.add(Date.now() - active.startedAt);
    active.messageId = decode(submitted).id;
    if (!Number.isSafeInteger(active.messageId)) throw new Error('Invalid submitted message identifier');
    admissions.add(1);
  }

  function update(state, source, client) {
    if (!active || !matchEvent(state, threadId, active.messageId, active.requestId)) return;
    if (active.requestId === null) firstEvent.add(Date.now() - active.startedAt);
    active.requestId = state.requestId;
    if (!terminalStates.has(state.status)) return;
    if (Date.now() - active.startedAt >= timeoutSeconds * 1000) {
      deadlines.add(1);
      throw new Error('SSE terminal deadline exceeded');
    }
    active.event = state;
    active.source = source;
    active.observedAt = Date.now();
    observed.add(active.observedAt - active.startedAt);
    terminalOutcomes.add(1, { outcome: state.status });
    if (source === 'snapshot') recovered.add(1);
    client.setTimeout(0);
    active = null;
    if (!successfulResult(state)) throw new Error('SSE terminal result was not successful');
    if (mode !== 'closed' || Date.now() >= measurementEnd) { done = true; client.close(); return; }
    if (records.length >= quota) {
      budgetExhausted.add(1);
      done = true;
      client.close();
      return;
    }
    sleep(1); // Explicit user think time; does not poll any API.
    if (Date.now() >= measurementEnd) { done = true; client.close(); return; }
    submit(client);
  }

  try {
    if (threadId === null) initialize(account);
    const connectDeadline = Date.now() + Math.min(timeoutSeconds, 20) * 1000;
    while (!done && !fatal) {
      const deadline = active ? active.startedAt + timeoutSeconds * 1000 : connectDeadline;
      if (Date.now() >= deadline) {
        deadlines.add(1);
        throw new Error('SSE connection/completion deadline exceeded');
      }
      const headers = { Accept: 'text/event-stream', 'Cache-Control': 'no-cache' };
      if (lastEventId) headers['Last-Event-ID'] = lastEventId;
      if (streamAttempts++) reconnects.add(1);
      const response = sse.open(base + '/api/v1/chart-search/stream?threadId=' + threadId, {
        headers, tags: { name: 'search_sse' },
        connectTimeout: Math.max(1, deadline - Date.now()) + 'ms',
        timeout: ((mode === 'closed' ? durationSeconds : 0) + timeoutSeconds + 20) + 's',
      }, client => {
        streamOpens.add(1);
        client.setTimeout(Math.max(1, deadline - Date.now()));
        client.on('error', () => client.close());
        client.on('event', event => {
          if (done || fatal) return;
          try {
            if (event.id) lastEventId = event.id;
            if (event.name === 'server-restarting') {
              const delay = JSON.parse(event.data).retryAfterMillis;
              if (Number.isFinite(delay)) retrySeconds = Math.min(Math.max(delay / 1000, 0), 60);
              return;
            }
            if (event.name === 'snapshot') {
              const snapshot = JSON.parse(event.data);
              if (snapshot.threadId !== threadId || !Array.isArray(snapshot.requests)
                  || snapshot.requests.some(state => state.threadId !== threadId)) throw new Error('Invalid SSE snapshot');
              // A ready snapshot precedes submission, avoiding a subscription race.
              if (!records.length) {
                measurementEnd = Date.now() + durationSeconds * 1000;
                submit(client);
              } else {
                for (const state of snapshot.requests) update(state, 'snapshot', client);
              }
            } else if (event.name === 'chart-search') {
              update(JSON.parse(event.data), 'chart-search', client);
            }
          } catch (error) { fatal = error; client.close(); }
        });
      });
      if (!done && !fatal) {
        disconnects.add(1);
        if (response.error || response.status !== 200) {
          if (Date.now() >= deadline) deadlines.add(1);
          throw new Error('SSE handshake failed');
        }
        const remaining = (active ? active.startedAt + timeoutSeconds * 1000 : connectDeadline) - Date.now();
        if (remaining > 0) sleep(Math.min(retrySeconds, remaining / 1000));
      }
    }
  } catch (error) { fatal = error; }

  // One diagnostic GET per known request, only after the SSE user session ends.
  // REST success never substitutes for a missing SSE completion.
  for (const record of records) {
    let status = null, success = false, reason = null;
    try {
      if (record.requestId !== null) {
        status = decode(http.get(base + '/api/v1/chart-search/requests/' + record.requestId, params('search_final_audit')));
        const terminal = verifyStatus(status, record.requestId, threadId, record.messageId);
        success = terminal && record.event !== null && successfulResult(record.event) && successfulResult(status)
          && status.status === record.event.status && status.completedAt === record.event.completedAt
          && status.assistantMessageId === record.event.assistantMessageId
          && status.assistantContentJson.resultSet.resultCount === record.event.assistantContentJson.resultSet.resultCount;
        if (terminal) serverCompletion.add((status.completedAt - status.createdAt) * 1000); // API uses epoch seconds.
      }
    } catch (error) { reason = error.message; }
    failed.add(!success);
    if (success) completed.add(1);
    else fatal = fatal || new Error(reason || 'SSE completion and final status do not agree');
    console.log(JSON.stringify({ type: 'search_record', runId: manifest.runId, userId: account.userId,
      threadId, messageId: record.messageId, requestId: record.requestId, startedAt: record.startedAt,
      imageName: record.imageName, imageIndex: record.imageIndex, imageSha256: record.imageSha256,
      observedAt: record.observedAt, source: record.source, sseStatus: record.event?.status,
      status: status?.status, createdAt: status?.createdAt, completedAt: status?.completedAt, success }));
  }
  if (fatal) {
    if (!records.length) failed.add(true);
    console.log(JSON.stringify({ type: 'search_abort', runId: manifest.runId, userId: account?.userId,
      threadId, reason: String(fatal.message) }));
    exec.test.abort('SSE/search verification failed; stop submissions and inspect fixture requests before cleanup');
  }
}
