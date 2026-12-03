// k6 load test of the public, read-only paths a visitor hits first: catalogue, venues, live matches, health.
// It does not log in, write or pay, so it is safe to run against any environment that holds demonstration data, and it says nothing about checkout,
// booking or scoring throughput (those are not measured; see docs/runbook/load-test.md).
//
//   k6 run -e BASE_URL=http://localhost:8080 tools/loadtest/browse.js
//   docker run --rm -i -e BASE_URL=http://host.docker.internal:8080 grafana/k6 run - < tools/loadtest/browse.js
//
// Use the environment variables VUS (default 20) and DURATION (default 60s) to change the load. Rate limits protect login/registration and the community
// routes, not these reads, so none of the numbers below is distorted by a limiter.
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const catalogue = new Trend('latency_catalogue', true);
const venues = new Trend('latency_venues', true);
const live = new Trend('latency_live_matches', true);

export const options = {
  vus: Number(__ENV.VUS || 20),
  duration: __ENV.DURATION || '60s',
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<800'],
  },
};

function get(path, trend) {
  const r = http.get(`${BASE}${path}`, { tags: { name: path.split('?')[0] } });
  trend.add(r.timings.duration);
  check(r, { [`${path.split('?')[0]} is 200`]: (x) => x.status === 200 });
  return r;
}

export default function () {
  const roll = Math.random();
  if (roll < 0.6) {
    get(`/api/catalog/products?page=${Math.floor(Math.random() * 3)}&size=12`, catalogue);
  } else if (roll < 0.8) {
    get('/api/v1/venues', venues);
  } else if (roll < 0.95) {
    get('/api/v1/public/matches/live', live);
  } else {
    const r = http.get(`${BASE}/actuator/health/readiness`);
    check(r, { 'readiness is 200': (x) => x.status === 200 });
  }
  sleep(Math.random() * 0.5);
}
