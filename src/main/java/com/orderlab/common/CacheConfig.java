package com.orderlab.common;

import com.orderlab.product.dto.ProductResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

@Configuration
@EnableCaching
public class CacheConfig {

	// RCA-004 (fix): +/-20% random jitter around the base TTL, computed fresh
	// on every put. Without this, every entry written around the same time
	// shared the exact same fixed TTL and expired in lockstep -- a
	// synchronized burst of misses hitting the database all at once (the
	// "avalanche" failure mode), instead of expiries spreading out over time.
	private static final double TTL_JITTER_RATIO = 0.2;

	@Bean
	public RedisCacheManagerBuilderCustomizer productsCacheCustomizer(
			@Value("${app.cache.products-ttl-seconds:10}") long productsTtlSeconds) {
		RedisCacheWriter.TtlFunction jitteredTtl = (key, value) -> jitter(Duration.ofSeconds(productsTtlSeconds));
		RedisCacheConfiguration productsConfig = RedisCacheConfiguration.defaultCacheConfig()
				.entryTtl(jitteredTtl)
				.serializeValuesWith(RedisSerializationContext.SerializationPair
						.fromSerializer(new JacksonJsonRedisSerializer<>(ProductResponse.class)));
		return builder -> builder.withCacheConfiguration("products", productsConfig);
	}

	private static Duration jitter(Duration baseTtl) {
		double factor = 1 + ThreadLocalRandom.current().nextDouble(-TTL_JITTER_RATIO, TTL_JITTER_RATIO);
		return Duration.ofMillis(Math.round(baseTtl.toMillis() * factor));
	}
}
