package com.barrierfree.bf.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;

class CacheConfigTest {

  private final CacheConfig config = new CacheConfig();

  @Test
  void configuresBoundedCaffeineCachesForExternalApis() {
    CacheManager cacheManager = config.cacheManager();
    ((org.springframework.cache.support.SimpleCacheManager) cacheManager).afterPropertiesSet();

    for (String cacheName :
        new String[] {
          "ors_routes",
          "tourBarrierFreePlaceInfo",
          "tourBarrierFreeKeywordSearch",
          "tourBarrierFreePlaceDetail"
        }) {
      Cache cache = cacheManager.getCache(cacheName);
      assertThat(cache).isInstanceOf(CaffeineCache.class);
      cache.put("key", "value");
      assertThat(cache.get("key", String.class)).isEqualTo("value");
    }
  }
}
