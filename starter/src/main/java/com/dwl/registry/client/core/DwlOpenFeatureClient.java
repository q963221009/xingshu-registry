package com.dwl.registry.client.core;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 星枢 v1.0.3 客户端 OpenFeature 亚毫秒本地缓存求值器：
 * <p>针对高频热路径缓存 {@code (flagKey, targetingKey)} 的求值结果（默认 TTL 15s），
 * 后端网络抖动或未定义开关时自动安全回落至调用方传入的 {@code defaultValue}，保证零阻塞、零业务故障。</p>
 */
public class DwlOpenFeatureClient {

    private static final long DEFAULT_TTL_MS = 15_000L;

    private final DwlRegistryGrpcClient client;
    private final long cacheTtlMs;
    private final ConcurrentHashMap<String, CachedEval> cache = new ConcurrentHashMap<>();

    private record CachedEval(Object value, String variant, String reason, long expiresAtMs) {}

    public DwlOpenFeatureClient(DwlRegistryGrpcClient client) {
        this(client, DEFAULT_TTL_MS);
    }

    public DwlOpenFeatureClient(DwlRegistryGrpcClient client, long cacheTtlMs) {
        this.client = client;
        this.cacheTtlMs = Math.max(500L, cacheTtlMs);
    }

    public boolean getBoolean(String flagKey, String targetingKey, Map<String, Object> ctx, boolean defaultValue) {
        Object val = evaluateCached(flagKey, targetingKey, ctx);
        if (val instanceof Boolean b) return b;
        if (val instanceof String s) return Boolean.parseBoolean(s);
        return defaultValue;
    }

    public String getString(String flagKey, String targetingKey, Map<String, Object> ctx, String defaultValue) {
        Object val = evaluateCached(flagKey, targetingKey, ctx);
        return val == null ? defaultValue : String.valueOf(val);
    }

    public int getInt(String flagKey, String targetingKey, Map<String, Object> ctx, int defaultValue) {
        Object val = evaluateCached(flagKey, targetingKey, ctx);
        if (val instanceof Number n) return n.intValue();
        if (val instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (Exception ignored) {}
        }
        return defaultValue;
    }

    /** 预热或测试直接注入本地缓存 */
    public void putLocalCache(String flagKey, String targetingKey, Object value, String variant, String reason) {
        cache.put(cacheKey(flagKey, targetingKey), new CachedEval(value, variant, reason, System.currentTimeMillis() + cacheTtlMs));
    }

    public void clearCache() {
        cache.clear();
    }

    private Object evaluateCached(String flagKey, String targetingKey, Map<String, Object> ctx) {
        if (flagKey == null || flagKey.isBlank()) return null;
        String ck = cacheKey(flagKey, targetingKey);
        long now = System.currentTimeMillis();
        CachedEval hit = cache.get(ck);
        if (hit != null && hit.expiresAtMs() > now) {
            return hit.value();
        }
        if (client == null) {
            return hit == null ? null : hit.value();
        }
        try {
            Map<String, Object> res = client.evaluateFeatureFlag(flagKey, targetingKey, ctx);
            if (res != null && res.containsKey("value") && !"NOT_FOUND".equals(res.get("reason"))) {
                Object val = res.get("value");
                cache.put(ck, new CachedEval(val, String.valueOf(res.getOrDefault("variant", "")),
                        String.valueOf(res.getOrDefault("reason", "")), now + cacheTtlMs));
                return val;
            }
        } catch (Exception ignored) {}
        return hit == null ? null : hit.value();
    }

    private static String cacheKey(String flagKey, String targetingKey) {
        return flagKey.trim() + "@@" + (targetingKey == null ? "anon" : targetingKey.trim());
    }
}
