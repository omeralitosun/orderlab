# RCA-004: Cache stampede and avalanche on product reads

## Status
Identified — fix tracked in follow-up commits, referencing this document.
Evidence below is pre-fix, captured against the discovery commit. Verification
is **proposed, pending the fix actually being implemented and re-run** (see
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
*(Pending — not yet implemented.)*

- **Stampede**: add a manual single-flight guard around the cache miss in
  `ProductService.getProduct` — on miss, acquire a per-key Redis lock
  (`SET key NX PX <lock-ttl>`), double-check the cache after acquiring it, load
  from the database once, populate the cache, then release the lock. Callers
  that lose the race wait briefly and re-read rather than hitting the database
  themselves.
- **Avalanche**: give each cache entry a randomized TTL (base ± jitter) instead
  of one fixed value, so entries written close together don't expire in
  lockstep.

## Verification
*(Pending — will be filled in with real post-fix k6 numbers once the fix above
is implemented and re-run. Do not treat any number in this section as real
until that has happened.)*
