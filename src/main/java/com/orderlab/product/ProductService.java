package com.orderlab.product;

import com.orderlab.product.dto.ProductCreateRequest;
import com.orderlab.product.dto.ProductResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ProductService {

	private final ProductRepository productRepository;

	public ProductService(ProductRepository productRepository) {
		this.productRepository = productRepository;
	}

	@Transactional
	public ProductResponse createProduct(ProductCreateRequest request) {
		Product product = new Product(request.name(), request.price(), request.stockQuantity());
		return ProductResponse.from(productRepository.save(product));
	}

	@Transactional(readOnly = true)
	public ProductResponse getProduct(Long productId) {
		return ProductResponse.from(findProductOrThrow(productId));
	}

	@Transactional(readOnly = true)
	public List<ProductResponse> listProducts() {
		return productRepository.findAll().stream().map(ProductResponse::from).toList();
	}

	public Product findProductOrThrow(Long productId) {
		return productRepository.findById(productId).orElseThrow(() -> new ProductNotFoundException(productId));
	}

	public Product findProductForUpdateOrThrow(Long productId) {
		return productRepository.findByIdForUpdate(productId).orElseThrow(() -> new ProductNotFoundException(productId));
	}
}
