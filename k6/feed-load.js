import http from 'k6/http';
import { check } from 'k6';

// Usage:
//   k6 run -e MODE=pull k6/feed-load.js
//   k6 run -e MODE=push k6/feed-load.js
// Optional env vars: BASE_URL, CLINICIANS, PATIENTS, WRITE_RATIO

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const MODE = (__ENV.MODE || 'pull').toLowerCase();
const CLINICIANS = Number(__ENV.CLINICIANS || 500);
const PATIENTS = Number(__ENV.PATIENTS || 2000);
const WRITE_RATIO = Number(__ENV.WRITE_RATIO || 0.05);

export const options = {
  vus: 10,
  duration: '30s',
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{op:read}': [],
    'http_req_duration{op:write}': [],
  },
};

export default function () {
  if (Math.random() < WRITE_RATIO) {
    const patientId = 1 + Math.floor(Math.random() * PATIENTS);
    const payload = JSON.stringify({
      patientId,
      alertType: 'FALL_DETECTED',
      severity: 'HIGH',
      message: `Load test alert for patient ${patientId}`,
    });
    const res = http.post(`${BASE_URL}/api/alerts?mode=${MODE}`, payload, {
      headers: { 'Content-Type': 'application/json' },
      tags: { op: 'write' },
    });
    check(res, { 'write status 201': (r) => r.status === 201 });
  } else {
    const clinicianId = 1 + Math.floor(Math.random() * CLINICIANS);
    const res = http.get(`${BASE_URL}/api/clinicians/${clinicianId}/feed/${MODE}?limit=50`, {
      tags: { op: 'read' },
    });
    check(res, { 'read status 200': (r) => r.status === 200 });
  }
}
