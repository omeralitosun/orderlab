import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const createdCount = new Counter('orders_created');
const genuineInsufficientStockCount = new Counter('orders_conflicted_insufficient_stock');
const retriesExhaustedCount = new Counter('orders_conflicted_retries_exhausted');
const unexpectedCount = new Counter('orders_unexpected_status');

// RCA-002: oversell/race condition evidence script.
// Fires CONCURRENT_REQUESTS parallel "buy 1 unit" orders against a single
// product seeded with STOCK units of stock, then reports how many succeeded
// vs. how many were rejected, and the product's final stock. If stock ever
// goes negative, or more orders succeed than STOCK allows, the race was not
// prevented.

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const STOCK = Number(__ENV.STOCK || 5);
const CONCURRENT_REQUESTS = Number(__ENV.REQUESTS || 20);

export const options = {
  scenarios: {
    race: {
      executor: 'per-vu-iterations',
      vus: CONCURRENT_REQUESTS,
      iterations: 1,
      maxDuration: '30s',
    },
  },
};

export function setup() {
  const res = http.post(
    `${BASE_URL}/products`,
    JSON.stringify({ name: 'k6 Race Test Product', price: 10.0, stockQuantity: STOCK }),
    { headers: { 'Content-Type': 'application/json' } }
  );
  check(res, { 'product created (201)': (r) => r.status === 201 });
  const productId = res.json('id');
  console.log(`[setup] created product id=${productId} with stock=${STOCK}`);
  return { productId };
}

export default function (data) {
  const res = http.post(
    `${BASE_URL}/orders`,
    JSON.stringify({ items: [{ productId: data.productId, quantity: 1 }] }),
    { headers: { 'Content-Type': 'application/json' } }
  );
  check(res, {
    'status is 201 (created) or 409 (rejected)': (r) => r.status === 201 || r.status === 409,
  });

  if (res.status === 201) {
    createdCount.add(1);
  } else if (res.status === 409) {
    // Both rejection reasons return 409; the ProblemDetail "detail" message
    // tells them apart. "Insufficient stock" is a genuine, correct rejection.
    // "after N attempts" means the retry budget ran out under contention
    // while stock was still available -- a false rejection caused by load,
    // not by business rules.
    const detail = res.json('detail') || '';
    if (detail.includes('after') && detail.includes('attempts')) {
      retriesExhaustedCount.add(1);
    } else {
      genuineInsufficientStockCount.add(1);
    }
  } else {
    unexpectedCount.add(1);
  }
}

export function teardown(data) {
  const res = http.get(`${BASE_URL}/products/${data.productId}`);
  const stockQuantity = res.json('stockQuantity');
  console.log(`[teardown] final stockQuantity=${stockQuantity} (started at ${STOCK})`);
  if (stockQuantity < 0) {
    console.log('[teardown] OVERSELL DETECTED: stock went negative');
  }
}
