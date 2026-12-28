# RCA-001: N+1 query on `GET /orders`

## Status
Identified — fix tracked in the following commit, referencing this document.

## Summary
Listing orders (`GET /orders`) issues one query to fetch the orders, then one
additional query per order to fetch that order's line items. For N orders this
is `1 + N` queries instead of a single query, so response time degrades
linearly with the number of orders returned.

## Impact
- `OrderService.listOrders()` → `OrderRepository.findAll()` followed by mapping
  each `Order` to `OrderResponse`, which reads `order.getLineItems()`.
- At 3 orders this is 4 queries; at 1,000 orders it would be 1,001 queries.
- Severity is currently low (no production traffic), but the pattern is
  reused by any future endpoint that lists orders with their items.

## Root cause
`Order.lineItems` is a `@OneToMany(mappedBy = "order")` association, which
defaults to `FetchType.LAZY` per the JPA spec. `OrderRepository.findAll()`
loads only the `Order` rows; Hibernate issues a separate
`select ... from line_items where order_id = ?` the first time each order's
`lineItems` collection is accessed — one per order, inside the
`OrderResponse.from(order)` mapping loop.

`LineItem.product` (`@ManyToOne`, default `FetchType.EAGER`) does not add
further per-row queries here: Hibernate folds it into the same line_items
query via `LEFT JOIN products`, since a to-one association on an already
session-managed entity is resolved by join rather than a separate select.

## Evidence
Reproduction: 3 products created, 3 orders created (2 line items each), then
`GET /orders` called with `logging.level.org.hibernate.SQL=debug` enabled.

Observed queries (Hibernate SQL log):

```sql
-- 1: fetch all orders
select o1_0.id, o1_0.created_at, o1_0.status, o1_0.total_price
from orders o1_0

-- 2, 3, 4: one per order, triggered by order.getLineItems()
select li1_0.order_id, li1_0.id, li1_0.product_id,
       p1_0.id, p1_0.name, p1_0.price, p1_0.stock_quantity,
       li1_0.quantity, li1_0.unit_price
from line_items li1_0
left join products p1_0 on p1_0.id = li1_0.product_id
where li1_0.order_id = ?
```

Query 2-4 is the identical SQL shape executed 3 times, once per order id —
confirming the `1 + N` pattern.

## Automated regression test
`src/test/java/com/orderlab/order/OrderListingQueryCountTest.java` reproduces
this as an automated, repeatable check instead of relying on the manual log
read above: it creates 3 orders, resets Hibernate's statement counter, calls
`OrderService.listOrders()`, and asserts the executed-statement count is `<=
2`. Run before the fix, it fails with `expected <= 2, got 4` — the same
evidence as the manual log, captured as a regression test rather than a
one-off observation.

Caveat: this test runs against the real dev MySQL database (no dedicated
test datasource or Testcontainers setup exists yet), relying on
`@Transactional` test-method rollback to avoid leaving data behind. This is
a known, accepted gap for now — see the project's test-DB-isolation note —
not something this RCA is meant to fix.

## Fix
Replace the implicit per-order lazy load with a single fetch-joined query for
the listing path (`@EntityGraph` or `JOIN FETCH` on
`OrderRepository.findAll()`'s equivalent), scoped to that query only so the
default lazy mapping for `Order.lineItems` elsewhere is unaffected. See the
commit immediately following this one.
