package com.orderlab.common;

import com.orderlab.product.dto.ProductResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

import java.time.Duration;

@Configuration
@EnableCaching
public class CacheConfig {

	// RCA-004 (discovery): every entry in the "products" cache shares this
	// single fixed TTL with no jitter. When many products get cached around
	// the same time, they also expire around the same time -- a synchronized
	// burst of misses hits the database instead of a smooth trickle (the
	// "avalanche" failure mode). Fixed in a follow-up commit.
	@Bean
	public RedisCacheManagerBuilderCustomizer productsCacheCustomizer(
			@Value("${app.cache.products-ttl-seconds:10}") long productsTtlSeconds) {
		RedisCacheConfiguration productsConfig = RedisCacheConfiguration.defaultCacheConfig()
				.entryTtl(Duration.ofSeconds(productsTtlSeconds))
				.serializeValuesWith(RedisSerializationContext.SerializationPair
						.fromSerializer(new JacksonJsonRedisSerializer<>(ProductResponse.class)));
		return builder -> builder.withCacheConfiguration("products", productsConfig);
	}
}
