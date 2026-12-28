package com.orderlab.order;

public class OrderNotFoundException extends RuntimeException {

	public OrderNotFoundException(Long orderId) {
		super("Order not found: " + orderId);
	}
}
