package com.dwl.registry.client.core;

import com.dwl.registry.client.model.DwlRegistryModels.ClientInstance;
import org.springframework.cloud.client.ServiceInstance;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 星枢 v1.0.1 客户端全链路泳道路由与加权选择器：
 * <p>调用上游微服务时，若当前请求携带泳道标识（如 {@code x-xingshu-lane: canary}）：</p>
 * <ol>
 *   <li>优先筛选目标服务中 {@code metadata.lane == requestLane} 的健康启用实例；</li>
 *   <li>若目标服务尚未部署该灰度泳道，则自动安全回落至基线实例（无 {@code lane} 或 {@code lane=stable}），避免灰度链断裂；</li>
 *   <li>在候选集合内按实例权重（{@code weight}）平滑加权选点。</li>
 * </ol>
 */
public class DwlTrafficRouter {

    private final DwlRegistryGrpcClient client;

    public DwlTrafficRouter(DwlRegistryGrpcClient client) {
        this.client = client;
    }

    /** 按泳道规则选择一台健康目标实例 */
    public ClientInstance choose(String serviceName, String requestLane) {
        List<ClientInstance> candidates = filterByLane(client.getInstances(serviceName), requestLane);
        return pickWeighted(candidates);
    }

    /** 自动读取 DwlLaneContextHolder 当前线程染色泳道并选点 */
    public ClientInstance chooseFromContext(String serviceName) {
        return choose(serviceName, DwlLaneContextHolder.getLane());
    }

    /** 纯函数：便于单元测试与自定义 LoadBalancer 集成 */
    public static List<ClientInstance> filterByLane(List<ClientInstance> all, String requestLane) {
        if (all == null || all.isEmpty()) return List.of();
        List<ClientInstance> healthy = new ArrayList<>();
        for (ClientInstance i : all) {
            if (i != null && i.isEnabled() && i.isHealthy()) {
                healthy.add(i);
            }
        }
        if (healthy.isEmpty()) return List.of();

        String lane = requestLane == null ? "" : requestLane.trim();
        if (!lane.isEmpty()) {
            List<ClientInstance> exact = new ArrayList<>();
            for (ClientInstance i : healthy) {
                String instLane = i.getMetadata() == null ? "" : i.getMetadata().getOrDefault("lane", "");
                if (lane.equalsIgnoreCase(instLane.trim())) {
                    exact.add(i);
                }
            }
            if (!exact.isEmpty()) return exact;
        }

        // 回落至基线实例（无 lane 标签或 lane=stable）
        List<ClientInstance> baseline = new ArrayList<>();
        for (ClientInstance i : healthy) {
            String instLane = i.getMetadata() == null ? "" : i.getMetadata().getOrDefault("lane", "").trim();
            if (instLane.isEmpty() || "stable".equalsIgnoreCase(instLane) || "default".equalsIgnoreCase(instLane)) {
                baseline.add(i);
            }
        }
        return baseline.isEmpty() ? healthy : baseline;
    }

    /**
     * 针对 Spring Cloud LoadBalancer {@link ServiceInstance} 的泳道隔离与基线安全回落选择器。
     */
    public static List<ServiceInstance> filterServiceInstancesByLane(List<ServiceInstance> instances, String requestLane) {
        if (instances == null || instances.isEmpty()) return List.of();
        String lane = requestLane == null ? "" : requestLane.trim();
        if (!lane.isEmpty()) {
            List<ServiceInstance> exact = new ArrayList<>();
            for (ServiceInstance inst : instances) {
                if (inst == null) continue;
                String instLane = inst.getMetadata() == null ? "" : inst.getMetadata().getOrDefault("lane", "");
                if (lane.equalsIgnoreCase(instLane.trim())) {
                    exact.add(inst);
                }
            }
            if (!exact.isEmpty()) return exact;
        }
        List<ServiceInstance> baseline = new ArrayList<>();
        for (ServiceInstance inst : instances) {
            if (inst == null) continue;
            String instLane = inst.getMetadata() == null ? "" : inst.getMetadata().getOrDefault("lane", "").trim();
            if (instLane.isEmpty() || "stable".equalsIgnoreCase(instLane) || "default".equalsIgnoreCase(instLane)) {
                baseline.add(inst);
            }
        }
        return baseline.isEmpty() ? instances : baseline;
    }

    public static ClientInstance pickWeighted(List<ClientInstance> candidates) {
        if (candidates == null || candidates.isEmpty()) return null;
        if (candidates.size() == 1) return candidates.get(0);
        double totalWeight = 0d;
        for (ClientInstance i : candidates) {
            totalWeight += Math.max(0.01d, i.getWeight());
        }
        double r = ThreadLocalRandom.current().nextDouble(totalWeight);
        double acc = 0d;
        for (ClientInstance i : candidates) {
            acc += Math.max(0.01d, i.getWeight());
            if (r <= acc) return i;
        }
        return candidates.get(candidates.size() - 1);
    }
}
