# RCA-003: Cross-product deadlock from inconsistent lock ordering

## Status
Identified — fix tracked in the following commit, referencing this document.

## Summary
[[RCA-002]]'s pessimistic-locking fix removes deadlocks caused by
*single-row* contention (many concurrent orders for the same product), but
does not address a second, independent deadlock shape: orders that lock
**multiple different products** can still deadlock each other if the lock
acquisition order isn't consistent across requests.

## Impact
Any order with 2+ distinct line items is exposed: if order A locks
`product1` then `product2`, while order B (running concurrently) locks
`product2` then `product1`, each can end up holding the lock the other
needs next — a classic multi-resource lock-ordering deadlock, independent
of how any single row's lock is implemented (optimistic or pessimistic).

## Root cause
`OrderService.createOrder()` iterates `request.items()` and locks each
product in **request order** — i.e., whatever order the client happened to
list the line items in `OrderCreateRequest`. Two concurrent orders
referencing the same two products in reversed order will, with high enough
concurrency, eventually interleave into a circular wait.

## Evidence
`docs/load-tests/rca-003-cross-product-deadlock.js` (k6): seeds two products
(A, B) with high stock (1,000 each, deliberately far from exhaustion so any
rejection is attributable only to lock ordering, not stock). Half the
virtual users submit `[A, B]` order items, the other half `[B, A]`
(`__VU % 2`), 40 concurrent requests total.

**Run (pre-fix, using RCA-002's pessimistic-lock code as the baseline):**
```
orders_created = 33
orders_unexpected_status = 7   (17.5%, despite 967 units left in both products)
```
Both products' stock dropped by exactly 33 (consistent — no lost update,
this is purely a lock-ordering failure, not a stock-accounting one).
Confirmed in the server console during the run:
```
WARN ... Deadlock found when trying to get lock; try restarting transaction
```
The 7 failures are requests that exhausted `OrderCreationService`'s 3-attempt
retry budget (itself a `ConcurrencyFailureException`-driven retry, see
RCA-002) — the retry wrapper absorbs *some* of these collisions but not all
of them under this load, because the underlying circular-wait condition can
recur on every retry attempt as long as lock order stays inconsistent.

## Fix
Lock products in a **canonical, deterministic order** regardless of the
order they appear in the request — `OrderService.createOrder()` now sorts
`request.items()` by `productId` before iterating. If every transaction
always acquires locks in ascending `productId` order, two transactions can
never form a cycle: whichever one reaches the lower `productId` first simply
blocks the other until it finishes, no circularity possible.

## Verification
Re-ran `rca-003-cross-product-deadlock.js` unchanged (same 40 concurrent,
reversed-order requests) against the fix:
```
orders_created = 40
orders_unexpected_status = 0
```
Both products' stock dropped by exactly 40 (1,000 → 960). Latency went up
(p95 ~726ms vs ~368ms pre-fix) since requests now genuinely queue behind a
consistent lock order instead of racing and partly failing — the same
trade-off as RCA-002's pessimistic-lock fix: higher tail latency in exchange
for zero false rejections.
