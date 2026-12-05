// Load test: steady traffic of page loads and small CSV uploads against one environment.
// It also checks SLO 1 from the client side: at most 0.5% of the requests may fail.
//
// Run in WSL, in the repository root (k6 is installed by the Ansible playbook):
//
//   k6 run -q -e DURATION=5m tests/load/load.js
//
// BASE_URL is staging by default; prod: -e BASE_URL=http://localhost:8082
import http from 'k6/http';
import { check } from 'k6';
import encoding from 'k6/encoding';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8081';
const DURATION = __ENV.DURATION || '5m';
const CSV = open('../../samples/02-egy-honap-2026-08.csv', 'b'); // 207 rows
const PAGES = ['/api/imports', '/api/months', '/api/summary?month=2026-08', '/api/transactions?month=2026-08'];

export const options = {
  scenarios: {
    // 5 page loads per second
    browse: { executor: 'constant-arrival-rate', exec: 'browse', rate: 5, timeUnit: '1s', duration: DURATION, preAllocatedVUs: 10 },
    // one small import every 2 seconds
    upload: { executor: 'constant-arrival-rate', exec: 'upload', rate: 1, timeUnit: '2s', duration: DURATION, preAllocatedVUs: 5 },
  },
  thresholds: {
    http_req_failed: ['rate<0.005'], // SLO 1: at most 0.5% of the requests fail
    http_req_duration: ['p(95)<1000'], // 95% of the requests are answered within 1 s
  },
};

// Five new users; the virtual users share them.
export function setup() {
  const users = [];
  for (let i = 0; i < 5; i++) {
    const name = `k6-${Date.now()}-${i}`;
    const pass = `${Math.random().toString(36).slice(2)}-${Date.now()}`;
    const res = http.post(`${BASE_URL}/api/auth/register`, JSON.stringify({ username: name, password: pass }),
      { headers: { 'Content-Type': 'application/json' } });
    check(res, { 'user registered': (r) => r.status === 201 });
    users.push(`Basic ${encoding.b64encode(`${name}:${pass}`)}`);
  }
  return { users };
}

function asUser(data, name) {
  const user = data.users[Math.floor(Math.random() * data.users.length)];
  return { headers: { Authorization: user }, tags: { name } };
}

export function browse(data) {
  const page = PAGES[Math.floor(Math.random() * PAGES.length)];
  const res = http.get(BASE_URL + page, asUser(data, page.split('?')[0]));
  check(res, { 'page loaded (200)': (r) => r.status === 200 });
}

export function upload(data) {
  const res = http.post(`${BASE_URL}/api/imports`, { file: http.file(CSV, 'k6.csv', 'text/csv') },
    asUser(data, '/api/imports (upload)'));
  check(res, { 'upload accepted (202)': (r) => r.status === 202 });
}
