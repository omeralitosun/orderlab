package com.orderlab.order.dto;

import com.orderlab.order.LineItem;

import java.math.BigDecimal;

public record LineItemResponse(
		Long productId,
		String productName,
		int quantity,
		BigDecimal unitPrice,
		BigDecimal lineTotal) {

	public static LineItemResponse from(LineItem lineItem) {
		return new LineItemResponse(
				lineItem.getProduct().getId(),
				lineItem.getProduct().getName(),
				lineItem.getQuantity(),
				lineItem.getUnitPrice(),
				lineItem.getLineTotal());
	}
}
