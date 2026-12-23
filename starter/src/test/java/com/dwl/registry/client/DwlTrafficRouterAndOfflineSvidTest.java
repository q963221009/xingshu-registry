package com.dwl.registry.client;

import com.dwl.registry.client.core.DwlTrafficRouter;
import com.dwl.registry.client.model.DwlRegistryModels.ClientInstance;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Starter SDK 单测：客户端全链路泳道路由（命中灰度泳道 / 无泳道回落基线 / 过滤不健康实例）。
 */
class DwlTrafficRouterAndOfflineSvidTest {

    @Test
    void laneRoutingMatchesExactLaneAndFallsBackToBaseline() {
        ClientInstance stable = ClientInstance.builder()
                .instanceId("stable-1").ip("10.0.0.1").port(8080).healthy(true).enabled(true).weight(1.0)
                .metadata(Map.of()).build();
        ClientInstance canary = ClientInstance.builder()
                .instanceId("canary-1").ip("10.0.0.2").port(8080).healthy(true).enabled(true).weight(1.0)
                .metadata(Map.of("lane", "canary")).build();
        ClientInstance unhealthy = ClientInstance.builder()
                .instanceId("canary-down").ip("10.0.0.3").port(8080).healthy(false).enabled(true).weight(1.0)
                .metadata(Map.of("lane", "canary")).build();

        List<ClientInstance> all = List.of(stable, canary, unhealthy);

        List<ClientInstance> hitCanary = DwlTrafficRouter.filterByLane(all, "canary");
        assertEquals(1, hitCanary.size());
        assertEquals("canary-1", hitCanary.get(0).getInstanceId());

        List<ClientInstance> fallback = DwlTrafficRouter.filterByLane(all, "blue");
        assertEquals(1, fallback.size());
        assertEquals("stable-1", fallback.get(0).getInstanceId());

        List<ClientInstance> normal = DwlTrafficRouter.filterByLane(all, "");
        assertEquals(1, normal.size());
        assertEquals("stable-1", normal.get(0).getInstanceId());
    }
}
