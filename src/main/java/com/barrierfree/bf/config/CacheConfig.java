package com.barrierfree.bf.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.List;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Bounded TTL 캐시 설정. Spring 기본 ConcurrentMapCacheManager의 무제한 메모리 증가를 방지하고 외부 경로(ORS) 및
 * 공공데이터(TourAPI) 캐시의 최신성을 유지합니다.
 */
@Configuration
public class CacheConfig {

  @Bean
  public CacheManager cacheManager() {
    SimpleCacheManager cacheManager = new SimpleCacheManager();
    cacheManager.setCaches(
        List.of(
            buildCache("ors_routes", Duration.ofHours(6), 2_000),
            buildCache("tourBarrierFreePlaceInfo", Duration.ofHours(12), 3_000),
            buildCache("tourBarrierFreeKeywordSearch", Duration.ofHours(6), 1_000),
            buildCache("tourBarrierFreePlaceDetail", Duration.ofHours(12), 2_000)));
    return cacheManager;
  }

  private CaffeineCache buildCache(String name, Duration ttl, long maxSize) {
    return new CaffeineCache(
        name, Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(maxSize).build());
  }
}
