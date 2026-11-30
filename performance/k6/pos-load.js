import http from "k6/http";
import { check, sleep } from "k6";
import { randomString } from "https://jslib.k6.io/k6-utils/1.4.0/index.js";

const BASE_URL = (__ENV.BASE_URL || "http://127.0.0.1:17890").replace(/\/$/, "");
const LOCAL_TOKEN = __ENV.POS_LOCAL_TOKEN;

export const options = {
  scenarios: {
    cashier_terminals: {
      executor: "constant-vus",
      vus: Number(__ENV.K6_VUS || 10),
      duration: __ENV.K6_DURATION || "60s",
    },
  },
  thresholds: {
    http_req_failed: ["rate<0.01"],
    http_req_duration: ["p(95)<1200", "p(99)<2500"],
    checks: ["rate>0.99"],
  },
  summaryTrendStats: ["avg", "min", "med", "p(90)", "p(95)", "p(99)", "max"],
};

function headers(token, extra = {}) {
  return {
    "Content-Type": "application/json",
    "X-POS-Local-Token": LOCAL_TOKEN,
    Authorization: `Bearer ${token}`,
    ...extra,
  };
}

export function setup() {
  if (!LOCAL_TOKEN) throw new Error("POS_LOCAL_TOKEN is required.");

  const bootstrap = http.post(
    `${BASE_URL}/api/v1/auth/bootstrap`,
    JSON.stringify({
      username: `load_owner_${randomString(8).toLowerCase()}`,
      displayName: "Load Test Owner",
      password: "Load-Test-Owner-Password-2026",
    }),
    { headers: { "Content-Type": "application/json", "X-POS-Local-Token": LOCAL_TOKEN } },
  );
  check(bootstrap, { "first owner bootstrap succeeded": (r) => r.status === 200 });
  if (bootstrap.status !== 200) throw new Error(`Bootstrap failed: ${bootstrap.status} ${bootstrap.body}`);
  const token = bootstrap.json("accessToken");

  const category = http.post(
    `${BASE_URL}/api/v1/catalog/categories`,
    JSON.stringify({ name: `Load ${randomString(8)}`, sortOrder: 0 }),
    { headers: headers(token) },
  );
  check(category, { "load category created": (r) => r.status === 201 || r.status === 200 });
  if (![200, 201].includes(category.status)) throw new Error(`Category setup failed: ${category.status} ${category.body}`);

  const product = http.post(
    `${BASE_URL}/api/v1/catalog/products`,
    JSON.stringify({
      categoryId: category.json("id"),
      name: "Load Test Product",
      unit: "piece",
      pricingMode: "FIXED",
      price: 4.25,
      stockTracked: false,
    }),
    { headers: headers(token) },
  );
  check(product, { "load product created": (r) => r.status === 201 || r.status === 200 });
  if (![200, 201].includes(product.status)) throw new Error(`Product setup failed: ${product.status} ${product.body}`);

  return { token, productId: product.json("id"), currency: "ILS" };
}

export default function (data) {
  const catalog = http.get(`${BASE_URL}/api/v1/catalog/products?query=Load`, {
    headers: headers(data.token),
    tags: { operation: "catalog-read" },
  });
  check(catalog, { "catalog read returns 200": (r) => r.status === 200 });

  const key = `k6-${__VU}-${__ITER}-${randomString(12)}`;
  const request = {
    customerName: `Load Customer ${__VU}`,
    orderType: "TAKEAWAY",
    lines: [{ productId: data.productId, quantity: 1 }],
    discountAmount: 0,
    taxAmount: 0,
    currency: data.currency,
    payments: [],
  };
  const order = http.post(
    `${BASE_URL}/api/v1/orders`,
    JSON.stringify(request),
    {
      headers: headers(data.token, { "Idempotency-Key": key }),
      tags: { operation: "order-create" },
    },
  );
  check(order, {
    "order create returns 201": (r) => r.status === 201,
    "order response includes an id": (r) => Boolean(r.json("id")),
  });

  // Periodically replay the exact key and body to exercise duplicate-click safety.
  if (__ITER % 20 === 0 && order.status === 201) {
    const replay = http.post(
      `${BASE_URL}/api/v1/orders`,
      JSON.stringify(request),
      {
        headers: headers(data.token, { "Idempotency-Key": key }),
        tags: { operation: "order-idempotency-replay" },
      },
    );
    check(replay, {
      "idempotent replay returns 201": (r) => r.status === 201,
      "replay returns the original order": (r) => r.json("id") === order.json("id"),
    });
  }

  sleep(0.2);
}
