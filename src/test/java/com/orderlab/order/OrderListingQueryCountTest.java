package com.orderlab.order;

import com.orderlab.order.dto.LineItemRequest;
import com.orderlab.order.dto.OrderCreateRequest;
import com.orderlab.order.dto.OrderResponse;
import com.orderlab.product.ProductService;
import com.orderlab.product.dto.ProductCreateRequest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Evidence for RCA-001 (docs/rca/RCA-001-orders-list-n-plus-one.md).
 * Fails before the fix (1 + N queries for N orders), passes after it.
 */
@SpringBootTest
@Transactional
class OrderListingQueryCountTest {

	@Autowired
	private ProductService productService;

	@Autowired
	private OrderService orderService;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	@Autowired
	private OrderRepository orderRepository;

	@Test
	@Disabled("RCA-001: fails until the EntityGraph fix lands in the following commit")
	void listingOrdersDoesNotIssueOneQueryPerOrder() {
		orderRepository.deleteAll();

		Long productAId = productService.createProduct(new ProductCreateRequest("Test Product A", BigDecimal.TEN, 100)).id();
		Long productBId = productService.createProduct(new ProductCreateRequest("Test Product B", BigDecimal.ONE, 100)).id();

		orderService.createOrder(new OrderCreateRequest(List.of(
				new LineItemRequest(productAId, 1),
				new LineItemRequest(productBId, 1))));
		orderService.createOrder(new OrderCreateRequest(List.of(new LineItemRequest(productAId, 2))));
		orderService.createOrder(new OrderCreateRequest(List.of(new LineItemRequest(productBId, 3))));

		entityManager.flush();
		entityManager.clear();

		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();

		List<OrderResponse> orders = orderService.listOrders();

		assertEquals(3, orders.size());
		assertTrue(statistics.getPrepareStatementCount() <= 2,
				"Expected at most 2 queries (orders + fetch-joined line items), got " + statistics.getPrepareStatementCount());
	}
}
