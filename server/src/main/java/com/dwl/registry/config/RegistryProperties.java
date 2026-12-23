package com.dwl.registry.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "dwl.registry")
public class RegistryProperties {
    private String nodeId = "";
    /** 集群模式：AUTO（自动识别：有 Redis 自动集群、无 Redis 自动单节点）| STANDALONE（强制单节点）| CLUSTER（多节点集群） */
    private String clusterMode = "AUTO";
    /** 抗量子策略模式：DUAL_TRACK（双轨兼容）| STRICT_PQC_ONLY（严格单轨：拒绝明文控制面请求与经典 enc:v1: 密文） */
    private String pqcMode = "DUAL_TRACK";
    private String advertiseHost = "";
    private int advertiseHttpPort = 9008;
    private int advertiseGrpcPort = 0;
    private boolean grpcEnabled = true;
    private int grpcPort = 9009;
    private String clientToken = "";
    private String adminUsername = "dwladmin";
    private String adminPassword = "";
    private String adminJwtSecret = "";
    private long adminTokenTtlSec = 43_200L;
    private long instanceTtlMs = 30_000L;
    private long pushCoalesceMs = 180L;
    private double defaultProtectThreshold = 0.30d;
    private boolean clusterSyncEnabled = true;
    private boolean autoInitSchema = true;

    /** 应用集成（App Integration / Federated SSO）与双向网关授权配置 */
    private boolean integrationEnabled = true;
    private String integrationPlatformAppKey = "dwl_ops_platform";
    private String integrationPlatformAppSecret = "";
    private String integrationAllowedOrigins = "https://admin.example.com";
    private long integrationTicketTtlSec = 60L;
    private long integrationTokenTtlSec = 14_400L;
    private String integrationGatewayBaseUrl = "https://api.example.com";
    private String integrationGatewayRoutePrefix = "/admin-api/registry-ops";
    private String integrationGatewayAppId = "dwl-registry-ops";
    private String integrationGatewayAppKey = "";

    public String resolvePlatformIntegrationSecret() {
        if (integrationPlatformAppSecret != null && !integrationPlatformAppSecret.isBlank()) {
            return integrationPlatformAppSecret.trim();
        }
        String seed = (clientToken != null && !clientToken.isBlank())
                ? clientToken.trim()
                : (adminJwtSecret == null ? "" : adminJwtSecret.trim());
        if (seed.isEmpty()) return "";
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(("dwl-reg-app-integration|" + seed).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public String resolvePlatformGatewayAppKey() {
        if (integrationGatewayAppKey != null && !integrationGatewayAppKey.isBlank()) {
            return integrationGatewayAppKey.trim();
        }
        String seed = (clientToken != null && !clientToken.isBlank())
                ? clientToken.trim()
                : (adminJwtSecret == null ? "" : adminJwtSecret.trim());
        if (seed.isEmpty()) return "";
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(("dwl-reg-gateway-app-key|" + seed).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "dwlgwk_" + java.util.HexFormat.of().formatHex(hash).substring(0, 32);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public String resolveNodeId() {
        if (nodeId != null && !nodeId.isBlank()) {
            return nodeId.trim();
        }
        String host = System.getenv("HOSTNAME");
        if (host == null || host.isBlank()) {
            try { host = java.net.InetAddress.getLocalHost().getHostName(); } catch (Exception e) { host = "dwl-registry"; }
        }
        return host.trim() + "-" + (advertiseGrpcPort > 0 ? advertiseGrpcPort : grpcPort);
    }

    public int resolveAdvertiseGrpcPort() {
        return advertiseGrpcPort > 0 ? advertiseGrpcPort : grpcPort;
    }

    public boolean isStandaloneForced() {
        return "STANDALONE".equalsIgnoreCase(clusterMode == null ? "" : clusterMode.trim()) || !clusterSyncEnabled;
    }

    public boolean isStrictPqcOnly() {
        return "STRICT_PQC_ONLY".equalsIgnoreCase(pqcMode == null ? "" : pqcMode.trim());
    }
}
