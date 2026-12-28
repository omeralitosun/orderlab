package com.orderlab.order;

import com.orderlab.order.dto.OrderCreateRequest;
import com.orderlab.order.dto.OrderResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/orders")
public class OrderController {

	private final OrderService orderService;
	private final OrderCreationService orderCreationService;

	public OrderController(OrderService orderService, OrderCreationService orderCreationService) {
		this.orderService = orderService;
		this.orderCreationService = orderCreationService;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public OrderResponse createOrder(@Valid @RequestBody OrderCreateRequest request) {
		return orderCreationService.createOrder(request);
	}

	@GetMapping("/{orderId}")
	public OrderResponse getOrder(@PathVariable Long orderId) {
		return orderService.getOrder(orderId);
	}

	@GetMapping
	public List<OrderResponse> listOrders() {
		return orderService.listOrders();
	}
}
