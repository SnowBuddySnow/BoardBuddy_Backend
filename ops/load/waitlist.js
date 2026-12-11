import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { SharedArray } from 'k6/data';
import { Rate } from 'k6/metrics';

function integer(name, fallback, min, max) {
  const value = Number(__ENV[name] || fallback);
  if (!Number.isInteger(value) || value < min || value > max) throw new Error(`Invalid ${name}`);
  return value;
}

// One request per arrival: rates below are aggregate HTTP requests/sec, not VUs or
// iterations with a hidden GET multiplier. No sleep: the executor paces arrivals.
const mode = __ENV.MODE || 'smoke';
if (!['smoke', 'load'].includes(mode)) throw new Error('MODE must be smoke or load');
const base = (__ENV.BASE_URL || '').replace(/\/$/, '');
const origin = /^(https?):\/\/([^/?#]+)$/.exec(base);
if (!origin || origin[2].includes('@') || __ENV.CONFIRM_TARGET !== base) throw new Error('Set BASE_URL and matching CONFIRM_TARGET origin');
const host = origin[2].replace(/:\d+$/, '');
const local = ['127.0.0.1', 'localhost', '[::1]'].includes(host);
// The configured staging API origin (ops/deploy STG host, CI PUBLIC_API_URL) is matched exactly;
// other hosts still need a leading stg/staging label. HTTPS only, so production and lookalikes such
// as api-stg.boardbuddy.kr.example.com or http:// origins stay refused.
const STAGING_API_HOSTS = ['api-stg.boardbuddy.kr'];
const staging = origin[1] === 'https' && (STAGING_API_HOSTS.includes(host) || /(^|\.)(stg|staging)[.-]/.test(host));
if (!(local && __ENV.TARGET_ENV === 'local') && !(staging && __ENV.TARGET_ENV === 'staging')) {
  throw new Error('Only loopback local or HTTPS stg/staging hosts are supported');
}
if (mode === 'load' && __ENV.ALLOW_HIGH_LOAD !== 'yes') throw new Error('Load mode requires ALLOW_HIGH_LOAD=yes');
const date = __ENV.RESERVATION_DATE;
if (!/^\d{4}-\d{2}-\d{2}$/.test(date || '')) throw new Error('Set RESERVATION_DATE (KST stay date)');
const crew = integer('CREW_ID', 0, 1, Number.MAX_SAFE_INTEGER);
const reads = integer('READS_PER_WRITE', 10, 1, 100);
const policy = integer('STAY_POLICY_VERSION', 1, 1, 1000);
const writeMode = __ENV.WRITE_MODE || 'unique';
if (!['unique', 'replay'].includes(writeMode)) throw new Error('WRITE_MODE must be unique or replay');
const users = new SharedArray('synthetic accounts', () => {
  if (!__ENV.USERS_FILE) throw new Error('Set USERS_FILE to a private synthetic-account JSON file');
  const data = JSON.parse(open(__ENV.USERS_FILE));
  if (!Array.isArray(data) || data.length === 0 || data.some(u =>
    !Number.isSafeInteger(u.accountId) || u.accountId < 1 || typeof u.token !== 'string' || !u.token.trim())) {
    throw new Error('USERS_FILE needs accountId and token for each synthetic account');
  }
  if (new Set(data.map(u => u.accountId)).size !== data.length) throw new Error('Duplicate synthetic accountId');
  return data;
});
const targets = mode === 'smoke' ? [2] : (__ENV.RATES || '500,1000,2000').split(',').map(Number);
if (targets.length === 0 || targets.some(n => !Number.isInteger(n) || n < 1 || n > 100000)) throw new Error('Invalid RATES');
const seconds = integer('STAGE_SECONDS', mode === 'smoke' ? 6 : 30, 1, mode === 'smoke' ? 30 : 600);
const vus = integer('PREALLOCATED_VUS', mode === 'smoke' ? 4 : 500, 1, mode === 'smoke' ? 10 : 10000);
const maxVus = integer('MAX_VUS', mode === 'smoke' ? 10 : 3000, vus, mode === 'smoke' ? 10 : 10000);
const p95 = integer('P95_MS', 1000, 1, 60000);
const applicationFailed = new Rate('application_failed');

export const options = {
  scenarios: {
    waitlist: {
      executor: 'ramping-arrival-rate', startRate: 0, timeUnit: '1s',
      preAllocatedVUs: vus, maxVUs: maxVus,
      stages: targets.map(target => ({ target, duration: `${seconds}s` })),
      gracefulStop: '15s',
    },
  },
  // Never forward authorization to a redirect destination. No token-bearing logs.
  maxRedirects: 0,
  thresholds: {
    http_req_failed: ['rate<0.01'],
    application_failed: ['rate<0.01'],
    checks: ['rate==1'],
    http_req_duration: [`p(95)<${p95}`],
    'http_req_duration{operation:register}': [`p(95)<${p95}`],
    'http_req_duration{operation:position}': [`p(95)<${p95}`],
    dropped_iterations: ['count==0'],
  },
};

export function setup() {
  // The area under the piecewise-linear rate curve bounds POSTs. Provision enough
  // distinct users before a unique run; never silently wrap into idempotent replays.
  let previous = 0;
  let arrivals = 0;
  for (const target of targets) { arrivals += (previous + target) * seconds / 2; previous = target; }
  const needed = Math.ceil(arrivals / (reads + 1)) + 1;
  if (writeMode === 'unique' && users.length < needed) throw new Error(`Unique run needs at least ${needed} synthetic users`);
}

export default function () {
  const iteration = exec.scenario.iterationInTest;
  const post = iteration % (reads + 1) === 0;
  const index = Math.floor(iteration / (reads + 1));
  if (post && writeMode === 'unique' && index >= users.length) exec.test.abort('Synthetic users exhausted');
  const user = users[index % users.length];
  const operation = post ? 'register' : 'position';
  const params = {
    headers: { Authorization: `Bearer ${user.token}`, 'Content-Type': 'application/json' },
    tags: { operation, name: post ? 'POST reservations' : 'GET reservation day' },
    redirects: 0, timeout: '10s',
    responseCallback: http.expectedStatuses(post ? 201 : 200),
  };
  const path = `${base}/api/crews/${crew}/reservations`;
  const response = post
    ? http.post(path, JSON.stringify({ dates: [date], stayPolicyVersion: policy }), params)
    : http.get(`${path}/days/${date}`, params);
  let data;
  try { data = response.json().data; } catch (_) { /* Count malformed/empty replies as failures. */ }
  let valid;
  if (post) {
    const result = data && data.results && data.results.length === 1 && data.results[0];
    valid = response.status === 201 && !!result && result.success === true &&
      Number.isSafeInteger(result.reservationId) && result.reservationId > 0 &&
      ['CONFIRMED', 'WAITING'].includes(result.status) && result.date === date &&
      (result.status !== 'WAITING' || (Number.isInteger(result.waitlistPosition) && result.waitlistPosition > 0));
  } else {
    valid = response.status === 200 && !!data && data.reservationDate === date && Array.isArray(data.reservations);
  }
  check(response, { 'reservation contract succeeded': () => valid }, { operation });
  applicationFailed.add(!valid, { operation });
}
