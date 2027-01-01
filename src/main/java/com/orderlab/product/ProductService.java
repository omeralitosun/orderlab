package com.orderlab.product;

import com.orderlab.product.dto.ProductCreateRequest;
import com.orderlab.product.dto.ProductResponse;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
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

	// RCA-004 (discovery): cached with no protection against concurrent
	// misses. When this entry expires, every request that arrives before the
	// first one refills the cache will also miss and hit the database --
	// N concurrent callers at expiry means N concurrent DB reads instead of
	// one (the "stampede" failure mode). Fixed in a follow-up commit.
	@Cacheable(cacheNames = "products", key = "#productId")
	@Transactional(readOnly = true)
	public ProductResponse getProduct(Long productId) {
		return ProductResponse.from(findProductOrThrow(productId));
	}

	@CacheEvict(cacheNames = "products", key = "#productId")
	public void evictProductCache(Long productId) {
		// Intentionally empty: eviction is the side effect of the annotation,
		// called after a product's stock changes outside this service (see
		// OrderService.createOrder) so the cache can't serve stale stock
		// past this point.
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
