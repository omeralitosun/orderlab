import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter } from 'k6/metrics';

const okCount = new Counter('reads_ok');
const unexpectedCount = new Counter('reads_unexpected_status');

// RCA-004: cache stampede evidence script.
// Seeds one product, reads it once to warm the "products" cache entry, then
// sleeps past its TTL (app.cache.products-ttl-seconds, 10s by default) so the
// entry is guaranteed expired. It then fires CONCURRENT_REQUESTS simultaneous
// GET /products/{id} calls -- all of them see the same expired/missing key.
//
// To measure the actual DB hits, watch the app's console: this project's
// application.properties already has logging.level.org.hibernate.SQL=debug
// on, so every real SQL statement prints. A correctly single-flighted cache
// should print ~1 "select" for the whole burst; a naive @Cacheable (no sync
// guard) prints roughly one "select" per concurrent request that arrives
// before the first one refills the cache. Count the "select ... from
// products" lines that appear between this script's "[setup] ... waiting"
// log line and its "[teardown]" log line.

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const CONCURRENT_REQUESTS = Number(__ENV.REQUESTS || 20);
const TTL_SECONDS = Number(__ENV.TTL_SECONDS || 10);

export const options = {
  scenarios: {
    stampede: {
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
    JSON.stringify({ name: 'k6 Stampede Test Product', price: 10.0, stockQuantity: 1000 }),
    { headers: { 'Content-Type': 'application/json' } }
  );
  check(res, { 'product created (201)': (r) => r.status === 201 });
  const productId = res.json('id');

  http.get(`${BASE_URL}/products/${productId}`); // warm the cache entry
  console.log(`[setup] created product id=${productId}, warmed cache, waiting ${TTL_SECONDS + 1}s for the entry to expire -- start counting "select" lines in the app console now`);
  sleep(TTL_SECONDS + 1);

  return { productId };
}

export default function (data) {
  const res = http.get(`${BASE_URL}/products/${data.productId}`);
  check(res, { 'status is 200': (r) => r.status === 200 });
  if (res.status === 200) {
    okCount.add(1);
  } else {
    unexpectedCount.add(1);
  }
}

export function teardown(data) {
  console.log(`[teardown] burst of ${CONCURRENT_REQUESTS} concurrent GET /products/${data.productId} done -- stop counting "select" lines now`);
}
