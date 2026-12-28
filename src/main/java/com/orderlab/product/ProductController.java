package com.orderlab.product;

import com.orderlab.product.dto.ProductCreateRequest;
import com.orderlab.product.dto.ProductResponse;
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
@RequestMapping("/products")
public class ProductController {

	private final ProductService productService;

	public ProductController(ProductService productService) {
		this.productService = productService;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public ProductResponse createProduct(@Valid @RequestBody ProductCreateRequest request) {
		return productService.createProduct(request);
	}

	@GetMapping("/{productId}")
	public ProductResponse getProduct(@PathVariable Long productId) {
		return productService.getProduct(productId);
	}

	@GetMapping
	public List<ProductResponse> listProducts() {
		return productService.listProducts();
	}
}
