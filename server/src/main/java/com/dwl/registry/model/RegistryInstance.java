package com.dwl.registry.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 单个微服务实例元数据（面向万级实例轻量化内存布局）。
 */
@Data
@Builder(toBuilder = true)
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class RegistryInstance {

    @JsonCreator
    public RegistryInstance() {
        this.weight = 1.0d;
        this.healthy = true;
        this.enabled = true;
        this.ephemeral = true;
        this.clusterName = "DEFAULT";
        this.metadata = new LinkedHashMap<>();
    }

    private String namespaceId;
    private String groupName;
    private String serviceName;
    private String instanceId;
    private String ip;
    private int port;
    @Builder.Default
    private double weight = 1.0d;
    @Builder.Default
    private boolean healthy = true;
    @Builder.Default
    private boolean enabled = true;
    @Builder.Default
    private boolean ephemeral = true;
    @Builder.Default
    private String clusterName = "DEFAULT";
    @Builder.Default
    private Map<String, String> metadata = new LinkedHashMap<>();
    private long registeredAtMs;
    private long lastBeatMs;
    /** 绑定此实例的 WebSocket 长连接会话 ID（断连毫秒级摘流；HTTP 注册时为空） */
    private String sessionId;
    /** 写入该实例的注册中心副本节点 ID */
    private String ownerNodeId;

    public static String buildServiceKey(String namespaceId, String groupName, String serviceName) {
        String ns = (namespaceId == null || namespaceId.isBlank()) ? "public" : namespaceId.trim();
        String grp = (groupName == null || groupName.isBlank()) ? "DEFAULT_GROUP" : groupName.trim();
        String svc = serviceName == null ? "" : serviceName.trim();
        return ns + "@@" + grp + "@@" + svc;
    }

    public static String buildInstanceId(String ip, int port, String clusterName) {
        String c = (clusterName == null || clusterName.isBlank()) ? "DEFAULT" : clusterName.trim();
        return ip + ":" + port + "#" + c;
    }

    public String serviceKey() {
        return buildServiceKey(namespaceId, groupName, serviceName);
    }

    @JsonIgnore
    public boolean isRoutable() {
        return enabled && healthy && weight > 0d;
    }
}
