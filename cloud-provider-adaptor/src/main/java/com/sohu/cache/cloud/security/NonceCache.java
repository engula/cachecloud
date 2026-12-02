package com.sohu.cache.cloud.security;

import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;

import java.util.concurrent.TimeUnit;

/**
 * 防重放 Nonce 缓存，按 accessKey:nonce 分客户端隔离，TTL 为 2 倍时间窗口
 */
public class NonceCache {

    private static final long MAX_SIZE = 100_000L;

    private final Cache<String, Boolean> cache;

    public NonceCache(int clockSkewSeconds) {
        this(clockSkewSeconds, Ticker.systemTicker());
    }

    public NonceCache(int clockSkewSeconds, Ticker ticker) {
        long ttlSeconds = Math.max(1L, (long) clockSkewSeconds * 2L);
        this.cache = CacheBuilder.newBuilder()
                .ticker(ticker)
                .expireAfterWrite(ttlSeconds, TimeUnit.SECONDS)
                .maximumSize(MAX_SIZE)
                .build();
    }

    /**
     * 若在窗口期内首次见到该客户端的 nonce 则写入并返回 true，重复则返回 false
     */
    public boolean putIfAbsent(String accessKey, String nonce) {
        String key = accessKey + ":" + nonce;
        return cache.asMap().putIfAbsent(key, Boolean.TRUE) == null;
    }
}
