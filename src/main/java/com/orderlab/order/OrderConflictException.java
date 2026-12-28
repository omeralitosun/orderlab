package com.orderlab.order;

public class OrderConflictException extends RuntimeException {

	public OrderConflictException(int attempts) {
		super("Could not create order after " + attempts + " attempts due to concurrent stock updates on the same product(s)");
	}
}
