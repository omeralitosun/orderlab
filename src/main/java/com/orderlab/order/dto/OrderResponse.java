package com.orderlab.order.dto;

import com.orderlab.order.Order;
import com.orderlab.order.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record OrderResponse(
		Long id,
		OrderStatus status,
		Instant createdAt,
		BigDecimal totalPrice,
		List<LineItemResponse> items) {

	public static OrderResponse from(Order order) {
		return new OrderResponse(
				order.getId(),
				order.getStatus(),
				order.getCreatedAt(),
				order.getTotalPrice(),
				order.getLineItems().stream().map(LineItemResponse::from).toList());
	}
}
