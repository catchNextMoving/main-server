import http from 'k6/http';
import { check } from 'k6';
import exec from 'k6/execution';

// Contents include credentials. Never log the manifest, response body, cookies, or headers.
const manifest = JSON.parse(open(__ENV.LOAD_TEST_MANIFEST));
const base = 'https://catchnexttrading.com';
const expectRevoked = __ENV.EXPECT_REVOKED === 'yes';
if (expectRevoked) http.setResponseCallback(http.expectedStatuses(401, 403, 302));
if (manifest.accounts.length !== 4 || new Set(manifest.accounts.map(a => a.userId)).size !== 4) {
  throw new Error('Preflight requires exactly four distinct fixture accounts');
}
export const options = {
  hosts: { 'catchnexttrading.com': '172.30.1.200' },
  maxRedirects: 0,
  noCookiesReset: true,
  scenarios: { authentication: { executor: 'per-vu-iterations', vus: 4, iterations: 1, maxDuration: '30s' } },
  thresholds: { checks: ['rate==1'], http_req_failed: ['rate==0'] },
};

export default function () {
  const account = manifest.accounts[exec.vu.idInTest - 1];
  const jar = http.cookieJar();
  jar.set(base, 'WEASEL_SESSION', account.cookie, { path: '/', secure: true });
  const response = http.get(base + '/api/v1/auth/me', { timeout: '10s', tags: { name: 'fixture_identity' } });
  if (expectRevoked) {
    check(response, { 'revoked fixture cannot authenticate': r => [401, 403, 302].includes(r.status) });
    return;
  }
  let me = {};
  try { me = response.json(); } catch (_) { /* Report a failed check without logging a response. */ }
  check(response, {
    'authenticated': r => r.status === 200,
    'exact fixture user': () => me.userId === account.userId && me.sub === account.subject,
    'admin role': () => me.role === 'admin',
    'free tier': () => me.accountTier === 'FREE',
  });
}
