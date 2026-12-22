package com.dwl.registry.client.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

@Data
@ConfigurationProperties(prefix = "dwl.registry")
public class DwlRegistryClientProperties {
    /** 默认关闭，灰度切换或独立接入时显式开启 */
    private boolean enabled = false;
    /** 支持单节点（http://127.0.0.1:9008）或多节点逗号列表（http://n1:9008,http://n2:9008） */
    private String serverHttpAddr = "http://dwl-registry:9008";
    /** 可选多节点 gRPC 逗号列表（host1:9009,host2:9009）；为空时回退 grpcHost:grpcPort */
    private String grpcAddrs = "";
    private String grpcHost = "dwl-registry";
    private int grpcPort = 9009;
    /** 是否自动从服务端 GET /v1/data/cluster/nodes 动态识别集群在线节点列表（不写死节点数） */
    private boolean autoDiscoverNodes = true;
    private String token = "";
    private String namespaceId = "public";
    private String groupName = "DEFAULT_GROUP";
    private String serviceName = "";
    private String instanceIp = "";
    private int instancePort = 0;
    private double weight = 1.0d;
    private String clusterName = "DEFAULT";
    /** 灰度泳道标签（如 canary / blue / green，自动写入实例元数据并用于配置灰度与泳道路由） */
    private String lane = "";
    private boolean registerEnabled = true;
    private long heartbeatIntervalMs = 10_000L;
    private long reconcileIntervalMs = 60_000L;
    private String cacheDir = System.getProperty("user.home") + "/.dwl-registry-cache";
    private Map<String, String> metadata = new LinkedHashMap<>();
}
