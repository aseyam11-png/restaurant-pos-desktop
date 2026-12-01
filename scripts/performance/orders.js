import http from 'k6/http';
import { check, sleep } from 'k6';

const baseUrl = __ENV.POS_BASE_URL;
const localToken = __ENV.POS_LOCAL_TOKEN;
const sessionToken = __ENV.POS_SESSION_TOKEN;
const productId = __ENV.POS_TEST_PRODUCT_ID;
const currency = __ENV.POS_CURRENCY || 'ILS';

if (!baseUrl || !localToken || !sessionToken || !productId) {
  throw new Error('Set POS_BASE_URL, POS_LOCAL_TOKEN, POS_SESSION_TOKEN and POS_TEST_PRODUCT_ID.');
}

export const options = {
  stages: [
    { duration: '15s', target: 5 },
    { duration: '60s', target: 20 },
    { duration: '15s', target: 0 },
  ],
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<800', 'p(99)<1500'],
  },
};

export default function () {
  const unique = `${__VU}-${__ITER}-${Date.now()}`;
  const body = {
    customerName: `Load test ${unique}`,
    orderType: 'TAKEAWAY',
    lines: [{ productId, quantity: 1 }],
    discountAmount: 0,
    taxAmount: 0,
    currency,
    payments: [],
  };
  const response = http.post(`${baseUrl}/api/v1/orders`, JSON.stringify(body), {
    headers: {
      'Content-Type': 'application/json',
      'X-POS-Local-Token': localToken,
      Authorization: `Bearer ${sessionToken}`,
      'Idempotency-Key': `k6-${unique}`.slice(0, 128),
    },
    tags: { endpoint: 'create-order' },
  });
  check(response, {
    'order accepted': (r) => r.status === 201,
    'response is JSON': (r) => (r.headers['Content-Type'] || '').includes('application/json'),
  });
  sleep(0.2);
}
