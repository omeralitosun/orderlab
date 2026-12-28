# RCA-002: Oversell via lost update, and MySQL deadlock, on concurrent `POST /orders`

## Status
Identified — fix tracked in the following commit, referencing this document.

## Summary
`OrderService.createOrder()` performs an unguarded check-then-act on
`Product.stockQuantity`: read the current stock, check it in Java, decrement
it in memory, let Hibernate's dirty checking write it back at commit. Under
concurrent requests targeting the same product, this produces two distinct
failure modes instead of one:

1. **Lost update** — two transactions read the same stale stock value;
   whichever commits last silently overwrites the other's decrement, so
   fewer units are actually deducted than the number of orders that reported
   success.
2. **Deadlock** — MySQL/InnoDB takes an implicit lock on the referenced
   `products` row when inserting a `line_items` row (to enforce the foreign
   key), *before* the later `UPDATE products` statement in the same
   transaction asks for an exclusive lock on that same row. Under enough
   concurrent transactions this ordering (shared lock first, exclusive lock
   second, repeated by many transactions at once) produces a genuine
   circular wait, which MySQL detects and kills one side of as the
   "deadlock victim".

## Impact
- Any product that receives concurrent orders can be oversold (stock
  silently drifts above what was actually decremented) or, under contention,
  return spurious `500` errors for completely valid requests.
- Severity is currently low (no production traffic), but this is the same
  class of risk flagged generically in the project's earlier domain design
  notes about unguarded read-modify-write on shared state.

## Root cause
`Product` had no version/locking column, so nothing prevents two concurrent
transactions from reading, computing, and writing `stockQuantity`
independently. `OrderRepository`/`ProductRepository` used plain
`findById`/`save`, relying only on each transaction's own isolation level
(MySQL default `REPEATABLE READ`), which does **not** block a plain
`SELECT` from seeing a value another uncommitted transaction is about to
overwrite.

## Evidence
Reproduction: `docs/load-tests/rca-002-oversell-race.js` (k6) seeds one
product with a known stock quantity, then fires N concurrent
`POST /orders` (1 unit each) against it, and reports:
- `orders_created` — HTTP 201 responses
- `orders_conflicted_insufficient_stock` — genuine 409s (stock really was 0)
- `orders_conflicted_retries_exhausted` — 409s caused by exhausting the
  fix's retry budget, not by actual stock exhaustion (see Fix section)
- `orders_unexpected_status` — anything else (e.g. an unhandled 500)
- the product's final `stockQuantity`, compared against the expected drop

**Run 1 — 5 units of stock, 20 concurrent requests (pre-fix):**
```
orders_created = 5
final stockQuantity = 2   (expected 0 if all 5 decrements persisted: LOST UPDATE)
orders_unexpected_status = 15
```
Server log for the 15 unexpected responses:
```
WARN ... HHH000247: ErrorCode: 1213, SQLState: 40001
WARN ... Deadlock found when trying to get lock; try restarting transaction
ERROR ... org.springframework.dao.CannotAcquireLockException: could not execute
  statement [Deadlock found when trying to get lock; try restarting transaction]
  [update products set name=?,price=?,stock_quantity=? where id=?]
Caused by: com.mysql.cj.jdbc.exceptions.MySQLTransactionRollbackException:
  Deadlock found when trying to get lock; try restarting transaction
```
Not caught by `GlobalExceptionHandler` → surfaces to the client as a bare
`500`.

## Fix — attempt 1: optimistic locking (`@Version`) + retry (insufficient under load)
Added a `@Version` column to `Product`, and a separate `OrderCreationService`
bean that calls `OrderService.createOrder()` in a loop, retrying (3 attempts)
on `ConcurrencyFailureException` — the common superclass of both
`ObjectOptimisticLockingFailureException` (version conflict) *and*
`CannotAcquireLockException` (deadlock), since both are genuinely transient
and retryable.

This fully fixed the original 5-stock/20-request scenario (0 lost updates,
0 unexpected statuses, all rejections genuine). But re-running at a scale
designed to isolate contention from stock exhaustion (1,000 units of stock —
never actually exhausted — against 50 concurrent requests) showed the retry
budget itself breaking down under contention:
```
orders_created = 14
orders_conflicted_retries_exhausted = 36   (72% — stock had 986 units left!)
```
3 retries is not a fix for a hot row under real contention — it just raises
the concurrency level at which the problem reappears, as a different
symptom. See [[project_github_remote_pending]]-style evidence discipline:
this was measured, not assumed, before deciding what to do about it.

## Fix — attempt 2 (adopted): pessimistic locking (`SELECT ... FOR UPDATE`)
Replaced the optimistic read with `ProductRepository.findByIdForUpdate()`
(`@Lock(LockModeType.PESSIMISTIC_WRITE)`), acquiring the product's row lock
**immediately**, before anything else in `createOrder()` runs. This avoids
the shared-lock-then-exclusive-lock escalation entirely: concurrent
transactions now queue cleanly behind the pessimistic lock instead of each
doing full (wasted) work before colliding at commit time.

Re-running both scenarios against this version:
| Scenario | Optimistic + retry | Pessimistic lock |
|---|---|---|
| 5 stock / 20 requests | 5 created, 15 genuine 409 | 5 created, 15 genuine 409 (same) |
| 1,000 stock / 50 requests | 14 created, **36 false 409** | **50 created, 0 false 409** |

Pessimistic locking fully eliminates both the lost update and the false
rejections under contention, at the cost of requests now genuinely
serializing (higher tail latency: ~383ms max vs ~192ms) instead of racing
and mostly failing. The `OrderCreationService` retry wrapper is kept as
defense-in-depth (see RCA-003 for the remaining deadlock class it still
catches), but is no longer load-bearing for this specific row-contention
case.

## Known limitations (not fixed here, scoped out deliberately)
- **Cross-product lock ordering deadlock**: multi-line-item orders that lock
  more than one product can still deadlock if two orders request the same
  two products in reversed order. This is a different root cause (lock
  *ordering*, not single-row contention) — tracked separately as RCA-003.
- **Engine-specific, not a database "design flaw"**: the single-row
  contention limit is universal (every RDBMS serializes writes to the same
  row eventually; Oracle would also queue or eventually time out/deadlock
  under high enough load). The *specific* shared-then-exclusive-lock
  deadlock pattern observed here is a MySQL/InnoDB implicit-FK-locking
  behavior; Oracle's FK validation (on an indexed FK column) typically does
  not take a blocking lock on the parent row for this check, so this exact
  failure shape is less likely there — but the underlying throughput limit
  of one row under heavy concurrent writes is not something any engine
  removes for free.
- Removing the foreign key constraint (or `SET foreign_key_checks=0`) would
  also eliminate this specific deadlock, but was rejected: it trades a
  concurrency bug for giving up DB-enforced referential integrity, which is
  a worse trade for a problem that pessimistic locking solves directly.
