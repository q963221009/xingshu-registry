package com.dwl.registry;

import com.dwl.registry.config.RegistryProperties;
import com.dwl.registry.core.PushCoalescer;
import com.dwl.registry.core.RegistryInstanceStore;
import com.dwl.registry.core.RegistryMetrics;
import com.dwl.registry.model.RegistryInstance;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class RegistryClusterAntiSplitBrainTest {

    @Test
    void transientSingleBlipNeverEvictsPeerInstancesEvenWithMultipleInstances() {
        RegistryProperties props = new RegistryProperties();
        props.setNodeId("node-a");
        RegistryMetrics metrics = new RegistryMetrics();
        PushCoalescer coalescer = new PushCoalescer(props, metrics);
        RegistryInstanceStore store = new RegistryInstanceStore(props, metrics, coalescer, new ObjectMapper());

        AtomicBoolean peerBAlive = new AtomicBoolean(true);
        store.setOwnerAliveChecker(owner -> !"node-b".equals(owner) || peerBAlive.get());
        List<String> orphanRemoved = new ArrayList<>();
        store.setOrphanRemoveHook((sk, iid, deadOwner) -> orphanRemoved.add(sk + "|" + iid + "|" + deadOwner));

        // 模拟 node-b 拥有 3 个业务微服务实例同步到 node-a
        for (String svc : List.of("dwl-auth", "dwl-finance", "dwl-wms")) {
            store.register(RegistryInstance.builder()
                    .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName(svc)
                    .ip("10.244.1.10").port(9000).ephemeral(true).ownerNodeId("node-b").build(), true);
        }
        // 本节点 node-a 自身拥有 1 个实例
        store.register(RegistryInstance.builder()
                .namespaceId("prod").groupName("DEFAULT_GROUP").serviceName("dwl-system")
                .ip("10.244.1.20").port(9001).ephemeral(true).build(), false);

        // 模拟瞬时单次抖动（1 个巡检周期探测失败，随后立刻恢复）
        peerBAlive.set(false);
        store.evictExpiredInstances();
        assertEquals(4, store.countInstances(), "单次抖动不得误摘远端属主任何实例（即便是多实例也按属主去重计数）");
        assertTrue(orphanRemoved.isEmpty());

        // 下一周期恢复存活，连续失联计数归零
        peerBAlive.set(true);
        store.evictExpiredInstances();
        assertEquals(4, store.countInstances());

        // 再次单次抖动仍不得误摘
        peerBAlive.set(false);
        store.evictExpiredInstances();
        assertEquals(4, store.countInstances(), "失联计数归零后单次抖动仍不得误摘");

        // 连续第 2 次确认失联，触发精准孤儿收割
        store.evictExpiredInstances();
        assertEquals(1, store.countInstances(), "确认属主宕机后应清理其全部 3 个孤儿实例并保留本节点实例");
        assertEquals(3, orphanRemoved.size());
        assertTrue(orphanRemoved.stream().allMatch(s -> s.endsWith("|node-b")));

        // 验证 listOwnActiveInstances 仅返回本节点 node-a 持有的实例
        Map<String, List<RegistryInstance>> own = store.listOwnActiveInstances();
        assertEquals(1, own.size());
        assertTrue(store.hasInstance("prod@@DEFAULT_GROUP@@dwl-system", "10.244.1.20:9001#DEFAULT"));
        assertFalse(store.hasInstance("prod@@DEFAULT_GROUP@@dwl-auth", "10.244.1.10:9000#DEFAULT"));
    }
}
