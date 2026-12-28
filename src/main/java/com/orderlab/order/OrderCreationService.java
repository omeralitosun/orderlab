package com.orderlab.order;

import com.orderlab.order.dto.OrderCreateRequest;
import com.orderlab.order.dto.OrderResponse;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Service;

@Service
public class OrderCreationService {

	private static final int MAX_ATTEMPTS = 3;

	private final OrderService orderService;

	public OrderCreationService(OrderService orderService) {
		this.orderService = orderService;
	}

	public OrderResponse createOrder(OrderCreateRequest request) {
		for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
			try {
				return orderService.createOrder(request);
			} catch (ConcurrencyFailureException e) {
				if (attempt == MAX_ATTEMPTS) {
					throw new OrderConflictException(MAX_ATTEMPTS);
				}
			}
		}
		throw new IllegalStateException("Unreachable: retry loop must either return or throw");
	}
}
