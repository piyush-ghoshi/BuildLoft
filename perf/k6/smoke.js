// k6 smoke and concurrency test for the BuildLoft backend.
//
// Run only against our own local or staging instance, never a third party or production.
// Usage (Docker, no local k6 install):
//   docker run --rm -i -e BASE_URL=http://host.docker.internal:8080 grafana/k6:2.4.0 run - < perf/k6/smoke.js
//
// Thresholds below are the product targets from docs/engineering/performance.md. A pass here means
// "this build meets the target on this machine under this load", not "production is ready".
import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';

// 404 and 405 are expected answers in this test; only 5xx and network errors count as failures.
http.setResponseCallback(http.expectedStatuses({ min: 200, max: 299 }, 404, 405));

export const options = {
  scenarios: {
    // One user, sequential: shows the unloaded latency and catches functional breakage.
    smoke: { executor: 'constant-vus', vus: 1, duration: '10s', exec: 'browse', tags: { scenario: 'smoke' } },
    // Ten then twenty-five concurrent users hitting the API. Starts after the smoke scenario.
    concurrency: {
      executor: 'ramping-vus',
      startTime: '12s',
      startVUs: 0,
      stages: [
        { duration: '5s', target: 10 },
        { duration: '20s', target: 10 },
        { duration: '5s', target: 25 },
        { duration: '15s', target: 25 },
        { duration: '5s', target: 0 },
      ],
      exec: 'browse',
      tags: { scenario: 'concurrency' },
    },
  },
  thresholds: {
    // API 5xx and network errors under 0.5% (docs/engineering/performance.md).
    http_req_failed: ['rate<0.005'],
    // Common API p95 300 ms.
    'http_req_duration{endpoint:features}': ['p(95)<300'],
    'http_req_duration{endpoint:health}': ['p(95)<300'],
    'http_req_duration{endpoint:not_found}': ['p(95)<300'],
    checks: ['rate>0.999'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

export function browse() {
  const features = http.get(`${BASE_URL}/api/v1/features`, { tags: { endpoint: 'features' } });
  check(features, {
    'features 200': (r) => r.status === 200,
    'features json has flags': (r) => r.json('aiAnalyzer') === false,
  });

  const health = http.get(`${BASE_URL}/actuator/health`, { tags: { endpoint: 'health' } });
  check(health, { 'health UP': (r) => r.status === 200 && r.json('status') === 'UP' });

  const missing = http.get(`${BASE_URL}/api/v1/does-not-exist`, { tags: { endpoint: 'not_found' } });
  check(missing, {
    'unknown route 404 with error contract': (r) => r.status === 404 && r.json('code') === 'NOT_FOUND',
  });

  sleep(0.5);
}

export function handleSummary(data) {
  return { stdout: textSummary(data), '/results/k6-summary.json': JSON.stringify(data, null, 2) };
}

function textSummary(data) {
  const m = data.metrics;
  const line = (name, metric) => {
    const v = m[metric];
    if (!v) return '';
    const t = v.values;
    return `${name}: avg=${t.avg.toFixed(1)}ms med=${t.med.toFixed(1)}ms p90=${t['p(90)'].toFixed(1)}ms p95=${t['p(95)'].toFixed(1)}ms p99=${t['p(99)'].toFixed(1)}ms max=${t.max.toFixed(1)}ms`;
  };
  return [
    `requests=${m.http_reqs.values.count} rate=${m.http_reqs.values.rate.toFixed(1)}/s failed=${(m.http_req_failed.values.rate * 100).toFixed(3)}% checks=${(m.checks.values.rate * 100).toFixed(2)}%`,
    line('all', 'http_req_duration'),
    line('features', 'http_req_duration{endpoint:features}'),
    line('health', 'http_req_duration{endpoint:health}'),
    line('not_found', 'http_req_duration{endpoint:not_found}'),
    `max VUs=${m.vus_max.values.max}`,
    '',
  ].join('\n');
}
