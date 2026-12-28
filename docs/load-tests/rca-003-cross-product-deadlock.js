import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

// RCA-002 follow-up: cross-product lock-ordering deadlock.
// Half the VUs order [productA, productB] in that order, the other half
// order [productB, productA] -- reversed. If OrderService locks line items
// in request order (not a canonical order), two transactions can each hold
// the lock the other needs next -> a genuine deadlock, even with
// pessimistic locking, independent of the single-row contention already
// covered by rca-002-oversell-race.js.

const createdCount = new Counter('orders_created');
const unexpectedCount = new Counter('orders_unexpected_status');

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const STOCK = Number(__ENV.STOCK || 1000); // high on purpose: isolate lock ordering from stock exhaustion
const CONCURRENT_REQUESTS = Number(__ENV.REQUESTS || 40);

export const options = {
  scenarios: {
    crossLock: {
      executor: 'per-vu-iterations',
      vus: CONCURRENT_REQUESTS,
      iterations: 1,
      maxDuration: '30s',
    },
  },
};

function createProduct(name) {
  const res = http.post(
    `${BASE_URL}/products`,
    JSON.stringify({ name, price: 10.0, stockQuantity: STOCK }),
    { headers: { 'Content-Type': 'application/json' } }
  );
  check(res, { [`${name} created (201)`]: (r) => r.status === 201 });
  return res.json('id');
}

export function setup() {
  const productAId = createProduct('k6 Cross-Lock Product A');
  const productBId = createProduct('k6 Cross-Lock Product B');
  console.log(`[setup] productA=${productAId} productB=${productBId}, both stock=${STOCK}`);
  return { productAId, productBId };
}

export default function (data) {
  const reversed = __VU % 2 === 0;
  const items = reversed
    ? [{ productId: data.productBId, quantity: 1 }, { productId: data.productAId, quantity: 1 }]
    : [{ productId: data.productAId, quantity: 1 }, { productId: data.productBId, quantity: 1 }];

  const res = http.post(
    `${BASE_URL}/orders`,
    JSON.stringify({ items }),
    { headers: { 'Content-Type': 'application/json' } }
  );
  check(res, {
    'status is 201 (created)': (r) => r.status === 201,
  });

  if (res.status === 201) {
    createdCount.add(1);
  } else {
    unexpectedCount.add(1);
  }
}

export function teardown(data) {
  const a = http.get(`${BASE_URL}/products/${data.productAId}`).json('stockQuantity');
  const b = http.get(`${BASE_URL}/products/${data.productBId}`).json('stockQuantity');
  console.log(`[teardown] productA stock=${a}, productB stock=${b} (both started at ${STOCK})`);
}
