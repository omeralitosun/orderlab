package com.orderlab.product.dto;

import java.math.BigDecimal;

public record ProductResponse(Long id, String name, BigDecimal price, int stockQuantity) {

	public static ProductResponse from(com.orderlab.product.Product product) {
		return new ProductResponse(product.getId(), product.getName(), product.getPrice(), product.getStockQuantity());
	}
}
