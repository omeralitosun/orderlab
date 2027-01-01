package com.orderlab.order;

import com.orderlab.order.dto.LineItemRequest;
import com.orderlab.order.dto.OrderCreateRequest;
import com.orderlab.order.dto.OrderResponse;
import com.orderlab.product.Product;
import com.orderlab.product.ProductService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

@Service
public class OrderService {

	private final OrderRepository orderRepository;
	private final ProductService productService;

	public OrderService(OrderRepository orderRepository, ProductService productService) {
		this.orderRepository = orderRepository;
		this.productService = productService;
	}

	@Transactional
	public OrderResponse createOrder(OrderCreateRequest request) {
		Order order = new Order();
		BigDecimal totalPrice = BigDecimal.ZERO;

		List<LineItemRequest> itemsInLockOrder = request.items().stream()
				.sorted(Comparator.comparing(LineItemRequest::productId))
				.toList();

		for (LineItemRequest itemRequest : itemsInLockOrder) {
			Product product = productService.findProductForUpdateOrThrow(itemRequest.productId());
			int quantity = itemRequest.quantity();

			if (product.getStockQuantity() < quantity) {
				throw new InsufficientStockException(product.getId(), quantity, product.getStockQuantity());
			}
			product.setStockQuantity(product.getStockQuantity() - quantity);
			productService.evictProductCache(product.getId());

			LineItem lineItem = new LineItem(product, quantity, product.getPrice());
			order.addLineItem(lineItem);
			totalPrice = totalPrice.add(lineItem.getLineTotal());
		}

		order.setTotalPrice(totalPrice);
		return OrderResponse.from(orderRepository.save(order));
	}

	@Transactional(readOnly = true)
	public OrderResponse getOrder(Long orderId) {
		return OrderResponse.from(findOrderOrThrow(orderId));
	}

	@Transactional(readOnly = true)
	public List<OrderResponse> listOrders() {
		return orderRepository.findAll().stream().map(OrderResponse::from).toList();
	}

	private Order findOrderOrThrow(Long orderId) {
		return orderRepository.findById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
	}
}
