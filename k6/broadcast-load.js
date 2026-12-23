import http from 'k6/http';
import { check } from 'k6';

// Experiment 3: Broadcast / Alert Storm ("Celebrity")
// Sends writes to 1 broadcast patient followed by ALL clinicians.
//
// Usage:
//   k6 run -e MODE=pull -e PATIENT_ID=2001 k6/broadcast-load.js
//   k6 run -e MODE=push -e PATIENT_ID=2001 k6/broadcast-load.js

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const MODE = (__ENV.MODE || 'pull').toLowerCase();
const PATIENT_ID = Number(__ENV.PATIENT_ID || 2001);

export const options = {
  vus: 10,
  duration: '15s',
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{op:write}': [],
  },
};

export default function () {
  const payload = JSON.stringify({
    patientId: PATIENT_ID,
    alertType: 'CODE_BLUE',
    severity: 'CRITICAL',
    message: `Hospital-wide broadcast alert (${MODE})`,
  });

  const res = http.post(`${BASE_URL}/api/alerts?mode=${MODE}`, payload, {
    headers: { 'Content-Type': 'application/json' },
    tags: { op: 'write' },
  });

  check(res, { 'broadcast write status 201': (r) => r.status === 201 });
}
