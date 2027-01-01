# RCA-004: Cache stampede and avalanche on product reads

## Status
Stampede fixed and verified (single-flight lock). Avalanche fix (TTL jitter)
still pending, tracked in a follow-up commit referencing this document (see
[[git_commit_sequencing_break_before_fix]]).

## Summary
`GET /products/{id}` (`ProductService.getProduct`) is now backed by a Redis
cache (`@Cacheable(cacheNames = "products")`), introduced to take load off the
database on this hot read path. Two classic caching failure modes are present
by construction:

- **Stampede**: the cache has no protection against concurrent misses. When an
  entry expires, every request that arrives before the first one refills the
  cache also misses and hits the database.
- **Avalanche**: every entry shares one fixed TTL (`app.cache.products-ttl-seconds`,
  10s) with no jitter, so many keys cached around the same time also expire
  around the same time, sending a synchronized burst of DB reads instead of a
  smooth trickle.

## Impact
Under load, a single expiring key (stampede) or a batch of simultaneously
expiring keys (avalanche) can momentarily drive the database read load back up
to "no cache at all" levels, right when the request rate is highest (that's
exactly when a cache is supposed to help most). In production this compounds:
a DB slowdown under the spike increases request latency, which keeps more
requests in flight, which makes the next expiry's spike worse.

## Root cause
- `ProductService.getProduct` (`src/main/java/com/orderlab/product/ProductService.java`)
  is annotated `@Cacheable(cacheNames = "products", key = "#productId")` with no
  `sync` guard. Spring's `RedisCacheManager`/`RedisCache` does not support
  `@Cacheable(sync = true)` (that option only works with in-process cache
  providers like Caffeine), so nothing serializes concurrent misses for the
  same key — each one runs `findProductOrThrow` independently.
- `CacheConfig` (`src/main/java/com/orderlab/common/CacheConfig.java`)
  configures the `"products"` cache with a single fixed `entryTtl` and no
  per-entry jitter, so cache population and expiry are both synchronized
  across entries that were written around the same time.

## Evidence
`docs/load-tests/rca-004-cache-stampede.js` (k6): seeds one product, warms its
cache entry, sleeps past the TTL so the entry is guaranteed expired, then fires
`REQUESTS` (default 20) simultaneous `GET /products/{id}` calls. DB reads are
counted directly from the app console's Hibernate SQL debug log
(`logging.level.org.hibernate.SQL=debug`, already on from earlier RCAs) --
counting the `select ... from products` lines printed between the script's
`[setup] ... waiting` log line and its `[teardown]` log line.

(An earlier attempt exposed a `/debug/db-stats` endpoint backed by Hibernate's
`Statistics.getQueryExecutionCount()`, but that counter only tracks explicit
JPQL/native queries, not simple `repository.findById()` entity loads -- it
stayed at 0 regardless of cache behavior and was removed. Counting the raw SQL
log lines is both simpler and correct.)

**Run (pre-fix, discovery-commit state, product id=32, 20 concurrent requests):**
```
INFO[0000] [setup] created product id=32, warmed cache, waiting 11s for the entry to expire -- start counting "select" lines in the app console now
INFO[0011] [teardown] burst of 20 concurrent GET /products/32 done -- stop counting "select" lines now
```
App console, between those two log lines: **20** occurrences of
```
Hibernate: select p1_0.id,p1_0.name,p1_0.price,p1_0.stock_quantity,p1_0.version from products p1_0 where p1_0.id=?
```
one per concurrent request, each from a different Tomcat worker thread
(`nio-8080-exec-1` .. `exec-20`) within the same ~8ms window. All 20 burst
requests returned HTTP 200 (`reads_ok=20`, `checks_succeeded=100%`) — the
stampede didn't break correctness, it just meant the "cache" provided zero
protection for this expiry: every single concurrent reader independently
missed and read the database, instead of one reader refilling it for all 20.

## Fix

### Stampede (done)
`ProductService.getProduct` no longer uses a bare `@Cacheable`. It now does a
manual cache lookup; on miss, it tries to acquire a per-product Redis lock
(`SET products:lock:{id} NX PX 5s`, via `StringRedisTemplate.opsForValue()
.setIfAbsent`). Whoever acquires the lock reads the database once, populates
the cache, then releases the lock. Everyone else polls the cache every 50ms
for up to 5s waiting for the winner to fill it, and only falls back to a
direct database read if that 5s safety timeout is hit (e.g. the lock holder
crashed mid-load).

A real bug surfaced while fixing this: the cache was configured with
`GenericJacksonJsonRedisSerializer`, which needs embedded type metadata to
deserialize back to `ProductResponse` and wasn't configured to add it with a
plain `ObjectMapper` — reads came back as a generic `LinkedHashMap`, and the
typed `cache.get(productId, ProductResponse.class)` call used by waiting
callers threw `IllegalStateException: Cached value is not of required type`.
Fixed by switching to `JacksonJsonRedisSerializer<>(ProductResponse.class)`
(`CacheConfig`), which is bound to one concrete type and needs no polymorphic
type info.

### Avalanche (pending)
Give each cache entry a randomized TTL (base ± jitter) instead of one fixed
value, so entries written close together don't expire in lockstep.

## Verification

### Stampede
Re-ran `rca-004-cache-stampede.js` unchanged (20 concurrent requests, same
wait-past-TTL setup) against the fix:
```
INFO[0000] [setup] created product id=34, warmed cache, waiting 11s for the entry to expire -- start counting "select" lines in the app console now
INFO[0011] [teardown] burst of 20 concurrent GET /products/34 done -- stop counting "select" lines now
```
App console, between those two log lines: **1** occurrence of
```
Hibernate: select p1_0.id,p1_0.name,p1_0.price,p1_0.stock_quantity,p1_0.version from products p1_0 where p1_0.id=?
```
(at `20:46:12.779`, thread `nio-8080-exec-6`) instead of 20. All 20 burst
requests returned HTTP 200 (`checks_succeeded=100%`, `reads_ok=20`) — the 19
callers that lost the lock race correctly waited for and read the winner's
cached value instead of hitting the database themselves.

### Avalanche
*(Pending — will be filled in with real numbers once the TTL-jitter fix above
is implemented and re-run.)*
