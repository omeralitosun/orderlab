package com.orderlab.product;

import com.orderlab.product.dto.ProductCreateRequest;
import com.orderlab.product.dto.ProductResponse;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
public class ProductService {

	private static final String PRODUCTS_CACHE = "products";
	private static final Duration LOCK_TTL = Duration.ofSeconds(5);
	private static final Duration LOCK_WAIT_TIMEOUT = Duration.ofSeconds(5);
	private static final Duration LOCK_WAIT_POLL_INTERVAL = Duration.ofMillis(50);

	private final ProductRepository productRepository;
	private final CacheManager cacheManager;
	private final StringRedisTemplate redisTemplate;

	public ProductService(ProductRepository productRepository, CacheManager cacheManager,
			StringRedisTemplate redisTemplate) {
		this.productRepository = productRepository;
		this.cacheManager = cacheManager;
		this.redisTemplate = redisTemplate;
	}

	@Transactional
	public ProductResponse createProduct(ProductCreateRequest request) {
		Product product = new Product(request.name(), request.price(), request.stockQuantity());
		return ProductResponse.from(productRepository.save(product));
	}

	// RCA-004 (fix): manual cache lookup instead of a bare @Cacheable, so a
	// miss can be single-flighted. Spring's RedisCache doesn't support
	// @Cacheable(sync = true) (that only works with in-process providers like
	// Caffeine), so the "only one caller repopulates the cache" guarantee has
	// to be built by hand with a short-lived Redis lock per product id.
	public ProductResponse getProduct(Long productId) {
		Cache cache = cacheManager.getCache(PRODUCTS_CACHE);
		ProductResponse cached = cache.get(productId, ProductResponse.class);
		if (cached != null) {
			return cached;
		}
		return loadWithSingleFlight(productId, cache);
	}

	private ProductResponse loadWithSingleFlight(Long productId, Cache cache) {
		String lockKey = "products:lock:" + productId;
		boolean acquired = Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(lockKey, "1", LOCK_TTL));
		if (!acquired) {
			return waitForCacheFill(productId, cache);
		}
		try {
			ProductResponse fresh = loadProductFromDatabase(productId);
			cache.put(productId, fresh);
			return fresh;
		} finally {
			redisTemplate.delete(lockKey);
		}
	}

	// Callers that lost the lock race wait for the winner to populate the
	// cache instead of also hitting the database. If the winner takes longer
	// than LOCK_WAIT_TIMEOUT (e.g. it crashed mid-lock), fall back to a direct
	// read rather than hang the caller forever.
	private ProductResponse waitForCacheFill(Long productId, Cache cache) {
		Instant deadline = Instant.now().plus(LOCK_WAIT_TIMEOUT);
		while (Instant.now().isBefore(deadline)) {
			ProductResponse cached = cache.get(productId, ProductResponse.class);
			if (cached != null) {
				return cached;
			}
			sleepQuietly(LOCK_WAIT_POLL_INTERVAL);
		}
		return loadProductFromDatabase(productId);
	}

	// No @Transactional here: this is called via self-invocation (not through
	// the Spring proxy), so a method-level annotation would be silently
	// ignored anyway. That's fine -- productRepository.findById() already
	// runs inside its own Spring Data JPA-managed transaction.
	private ProductResponse loadProductFromDatabase(Long productId) {
		return ProductResponse.from(findProductOrThrow(productId));
	}

	private void sleepQuietly(Duration duration) {
		try {
			Thread.sleep(duration.toMillis());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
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
