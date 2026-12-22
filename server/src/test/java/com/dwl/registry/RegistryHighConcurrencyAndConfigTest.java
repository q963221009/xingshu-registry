package com.dwl.registry;

import com.dwl.registry.config.RegistryAdminAuthService;
import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.core.PushCoalescer;
import com.dwl.registry.core.RegistryClusterSync;
import com.dwl.registry.core.RegistryConfigStore;
import com.dwl.registry.core.RegistryInstanceStore;
import com.dwl.registry.core.RegistryMetrics;
import com.dwl.registry.core.RegistryWsSessionHub;
import com.dwl.registry.model.ConfigEntry;
import com.dwl.registry.model.RegistryInstance;
import com.dwl.registry.model.ServiceSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RegistryHighConcurrencyAndConfigTest {

    private RegistryProperties props;
    private RegistryMetrics metrics;
    private PushCoalescer coalescer;
    private RegistryInstanceStore store;
    private RegistryWsSessionHub hub;
    private RegistryClusterSync sync;
    private RegistryConfigStore configStore;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper();
        props = new RegistryProperties();
        props.setClusterSyncEnabled(false);
        props.setPushCoalesceMs(180L);
        props.setDefaultProtectThreshold(0.30d);
        props.setAdminUsername("dwladmin");
        props.setAdminPassword("Sec!2026");
        props.setAdminJwtSecret("unit-test-hmac-secret-32-bytes!!");

        metrics = new RegistryMetrics();
        coalescer = new PushCoalescer(props, metrics);
        store = new RegistryInstanceStore(props, metrics, coalescer, mapper);
        hub = new RegistryWsSessionHub(store, coalescer, metrics, mapper);
        hub.bindCoalescer();
        sync = new RegistryClusterSync(props, store, hub, mapper, emptyProvider());
        configStore = new RegistryConfigStore(props, metrics, hub, sync, emptyProvider());
    }

    @AfterEach
    void tearDown() {
        coalescer.shutdown();
    }

    @Test
    void tenThousandConcurrentInstancesAndCoalescing() throws Exception {
        AtomicInteger flushedBatches = new AtomicInteger();
        coalescer.setFlushHandler(sk -> flushedBatches.incrementAndGet());

        int total = 10_000;
        int services = 50;
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(total);
        long t0 = System.currentTimeMillis();

        for (int i = 0; i < total; i++) {
            final int idx = i;
            pool.execute(() -> {
                try {
                    String svc = "svc-" + (idx % services);
                    store.register(RegistryInstance.builder()
                            .namespaceId("prod")
                            .groupName("DEFAULT_GROUP")
                            .serviceName(svc)
                            .ip("10.10." + (idx / 250) + "." + (idx % 250 + 1))
                            .port(8080 + (idx % 10))
                            .build(), false);
                } finally {
                    latch.countDown();
                }
            });
        }
        assertTrue(latch.await(20, TimeUnit.SECONDS), "10,000 实例并发注册超时");
        long regElapsedMs = System.currentTimeMillis() - t0;
        pool.shutdownNow();

        assertEquals(services, store.countServices());
        assertEquals(total, store.countInstances());
        assertEquals(total, store.countHealthyInstances());

        // 验证微秒级内存快照读取
        long readStart = System.nanoTime();
        for (int i = 0; i < 1000; i++) {
            ServiceSnapshot snap = store.getSnapshot("prod", "DEFAULT_GROUP", "svc-0", true);
            assertEquals(total / services, snap.getInstances().size());
        }
        long readAvgUs = (System.nanoTime() - readStart) / 1_000_000L;
        assertTrue(readAvgUs < 500, "1000 次快照读耗时过高: " + readAvgUs + "ms");

        // 等待 180ms 合并窗口 flush，确认 10,000 次注册被大幅合并
        Thread.sleep(350L);
        assertTrue(flushedBatches.get() >= services && flushedBatches.get() < total / 10,
                "推送合并未生效 batches=" + flushedBatches.get() + ", regElapsedMs=" + regElapsedMs);
    }

    @Test
    void protectThresholdTriggersFailOpen() {
        for (int i = 1; i <= 10; i++) {
            store.register(RegistryInstance.builder()
                    .namespaceId("public").groupName("DEFAULT_GROUP").serviceName("dwl-order")
                    .ip("10.0.0." + i).port(9000).build(), false);
        }
        // 下线 8 个实例（剩余 20% < 30% 阈值，触发保护；先通过过期模拟不健康实例）
        store.setProtectThreshold("public", "DEFAULT_GROUP", "dwl-order", 0.50d);
        ServiceSnapshot full = store.getSnapshot("public", "DEFAULT_GROUP", "dwl-order", false);
        for (int i = 0; i < 8; i++) {
            full.getInstances().get(i).setLastBeatMs(System.currentTimeMillis() - 40_000L);
        }
        store.evictExpiredInstances();

        ServiceSnapshot route = store.getSnapshot("public", "DEFAULT_GROUP", "dwl-order", true);
        assertTrue(route.isProtectTriggered(), "健康比例低于 50% 应触发推空保护");
        assertEquals(10, route.getInstances().size(), "触发 Fail-Open 应返回全量启用实例防止雪崩推空");
    }

    @Test
    void configCrudRollbackAndSensitiveMasking() {
        String yamlV1 = "spring:\n  datasource:\n    password: SuperSecret123\n    url: jdbc:postgresql://u:RawPwd@db:5432/app\n";
        String yamlV2 = "spring:\n  datasource:\n    password: NewSecret456\n";

        ConfigEntry.Item v1 = configStore.publishConfig("prod", "DEFAULT_GROUP", "app.yml", yamlV1, "yaml", "v1", "init", "dwladmin");
        assertEquals(1L, v1.getRevision());

        ConfigEntry.Item v2 = configStore.publishConfig("prod", "DEFAULT_GROUP", "app.yml", yamlV2, "yaml", "v2", "update", "dwladmin");
        assertEquals(2L, v2.getRevision());

        List<ConfigEntry.Item> masked = configStore.listConfigs("prod", "DEFAULT_GROUP", "app", true);
        assertEquals(1, masked.size());
        assertFalse(masked.get(0).getContent().contains("NewSecret456"));
        assertTrue(masked.get(0).getContent().contains("<REDACTED_BY_DWL_REGISTRY>"));

        ConfigEntry.Item v3 = configStore.rollbackConfig("prod", "DEFAULT_GROUP", "app.yml", 1L, "dwladmin");
        assertEquals(3L, v3.getRevision());
        assertEquals(yamlV1, v3.getContent());
        assertEquals(3, configStore.listHistory("prod", "DEFAULT_GROUP", "app.yml", 10).size());
    }

    @Test
    void minimalJsonDeserializesWithJackson3Defaults() {
        String json = "{\"serviceName\":\"smoke-svc\",\"ip\":\"10.99.0.10\",\"port\":8888}";
        RegistryInstance inst = mapper.readValue(json, RegistryInstance.class);
        assertEquals("smoke-svc", inst.getServiceName());
        assertEquals("10.99.0.10", inst.getIp());
        assertEquals(8888, inst.getPort());
        assertTrue(inst.isEnabled());
        assertTrue(inst.isHealthy());
        assertTrue(inst.isEphemeral());
        assertEquals(1.0d, inst.getWeight());
    }

    @Test
    void peerOwnedInstancesPreservedWhileAliveAndReapedWhenOwnerDead() {
        store.setOwnerAliveChecker(owner -> "alive-node-2".equals(owner));
        store.register(RegistryInstance.builder()
                .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("dwl-system")
                .ip("10.0.1.1").port(9001).ownerNodeId("alive-node-2").build(), true);
        store.register(RegistryInstance.builder()
                .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("dwl-system")
                .ip("10.0.1.2").port(9001).ownerNodeId("dead-node-3").build(), true);

        // 模拟超过 2*TTL，存活属主的实例保留，宕机属主的孤儿实例被自动清理
        ServiceSnapshot before = store.getSnapshot("prod", "DEFAULT_GROUP", "dwl-system", false);
        for (RegistryInstance inst : before.getInstances()) {
            inst.setLastBeatMs(System.currentTimeMillis() - 120_000L);
        }
        // 首次失联判定为观察态（防瞬时抖动误摘），连续第 2 个巡检周期仍失联后确认清理宕机属主孤儿实例
        store.evictExpiredInstances();
        assertEquals(2, store.getSnapshot("prod", "DEFAULT_GROUP", "dwl-system", false).getInstances().size());
        store.evictExpiredInstances();

        ServiceSnapshot after = store.getSnapshot("prod", "DEFAULT_GROUP", "dwl-system", false);
        assertEquals(1, after.getInstances().size());
        assertEquals("10.0.1.1", after.getInstances().get(0).getIp());
    }

    @Test
    void staleRemoveFromOldOwnerDoesNotEvictReconnectedInstance() {
        // 1. 实例原归属 old-node-1
        store.register(RegistryInstance.builder()
                .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("dwl-ai")
                .ip("10.0.2.1").port(9006).ownerNodeId("old-node-1").build(), true);
        // 2. old-node-1 故障，客户端重连至当前节点（ownerNodeId 变为当前节点）
        RegistryInstance reconnected = store.register(RegistryInstance.builder()
                .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("dwl-ai")
                .ip("10.0.2.1").port(9006).build(), false);
        assertEquals(props.resolveNodeId(), reconnected.getOwnerNodeId());

        // 3. 此时延迟到达的 old-node-1 INST_REMOVE 必须被忽略，绝不可误删已切到新属主的实例
        String sk = RegistryInstance.buildServiceKey("prod", "DEFAULT_GROUP", "dwl-ai");
        boolean removed = store.deregisterByKeyIfOwner(sk, reconnected.getInstanceId(), "old-node-1", true);
        assertFalse(removed, "旧属主节点的延迟摘流事件不得误删已重连到新属主的实例");
        assertEquals(1, store.getSnapshot("prod", "DEFAULT_GROUP", "dwl-ai", true).getInstances().size());
    }

    @Test
    void independentAdminHmacAuth() {
        RegistryAdminAuthService auth = new RegistryAdminAuthService(props);
        auth.init();
        assertNull(auth.login("dwladmin", "wrong"));
        String token = auth.login("dwladmin", "Sec!2026");
        assertNotNull(token);
        assertTrue(token.startsWith("DWLREG1."));
        assertEquals("dwladmin", auth.verifyToken("Bearer " + token));
        assertNull(auth.verifyToken(token + "tampered"));
    }

    private static <T> ObjectProvider<T> emptyProvider() {
        return new ObjectProvider<>() {
            @Override public T getObject(Object... args) { return null; }
            @Override public T getIfAvailable() { return null; }
            @Override public T getIfUnique() { return null; }
            @Override public T getObject() { return null; }
        };
    }
}
