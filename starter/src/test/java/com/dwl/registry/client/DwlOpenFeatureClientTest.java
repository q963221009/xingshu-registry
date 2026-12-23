package com.dwl.registry.client;

import com.dwl.registry.client.core.DwlOpenFeatureClient;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DwlOpenFeatureClientTest {

    @Test
    void evaluatesFromLocalCacheAndFallsBackSafelyToDefault() {
        DwlOpenFeatureClient of = new DwlOpenFeatureClient(null, 60_000L);
        // 未命中且无网络客户端 -> 安全返回默认值
        assertFalse(of.getBoolean("missing_flag", "u1", Map.of(), false));
        assertEquals("fallback", of.getString("missing_str", "u1", Map.of(), "fallback"));
        assertEquals(42, of.getInt("missing_int", "u1", Map.of(), 42));

        // 命中本地缓存 -> 亚毫秒零网络返回
        of.putLocalCache("ai_fast_path", "u1", true, "on", "RULE_MATCH");
        of.putLocalCache("checkout_theme", "u1", "modern", "v2", "SPLIT");
        of.putLocalCache("max_batch", "u1", 256, "high", "DEFAULT");

        assertTrue(of.getBoolean("ai_fast_path", "u1", Map.of(), false));
        assertEquals("modern", of.getString("checkout_theme", "u1", Map.of(), "legacy"));
        assertEquals(256, of.getInt("max_batch", "u1", Map.of(), 10));
    }
}
