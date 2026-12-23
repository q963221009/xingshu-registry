package com.dwl.registry.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

public final class SecurityModels {

    private SecurityModels() {}

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class RegistryUser {
        @JsonCreator
        public RegistryUser() {
            this.roleCode = "VIEWER";
            this.allowedNamespaces = "*";
            this.status = 1;
            this.tokenVersion = 1L;
        }
        private Long id;
        private String username;
        private String displayName;
        @JsonIgnore
        private String passwordHash;
        private String roleCode;           // SUPER_ADMIN | OPERATOR | VIEWER
        private String allowedNamespaces;  // "*" 或逗号分隔命名空间
        private int status;                // 1 启用 | 0 禁用
        private boolean pwdResetRequired;
        private long tokenVersion;
        private LocalDateTime lastLoginAt;
        private String lastLoginIp;
        private String createBy;
        private LocalDateTime createTime;
        private String updateBy;
        private LocalDateTime updateTime;

        public boolean allowsNamespace(String ns) {
            if ("SUPER_ADMIN".equals(roleCode)) return true;
            if (allowedNamespaces == null || allowedNamespaces.isBlank() || "*".equals(allowedNamespaces.trim())) return true;
            if (ns == null || ns.isBlank()) return true;
            return Arrays.stream(allowedNamespaces.split(","))
                    .map(String::trim)
                    .anyMatch(s -> s.equals("*") || s.equals(ns.trim()));
        }
    }

    public record AuthPrincipal(
            Long userId,
            String username,
            String displayName,
            String roleCode,
            String allowedNamespaces,
            boolean pwdResetRequired,
            long tokenVersion,
            String tokenId,
            String authSource,
            String appKey
    ) {
        public AuthPrincipal(Long userId, String username, String displayName, String roleCode,
                             String allowedNamespaces, boolean pwdResetRequired, long tokenVersion, String tokenId) {
            this(userId, username, displayName, roleCode, allowedNamespaces, pwdResetRequired, tokenVersion, tokenId, "LOCAL", "");
        }

        public boolean isSuperAdmin() { return "SUPER_ADMIN".equals(roleCode); }
        public boolean canWrite() { return "SUPER_ADMIN".equals(roleCode) || "OPERATOR".equals(roleCode); }
        public boolean isFederated() { return "APP_INTEGRATION".equals(authSource); }
        public boolean allowsNamespace(String ns) {
            if (isSuperAdmin() || allowedNamespaces == null || allowedNamespaces.isBlank() || "*".equals(allowedNamespaces.trim())) {
                return true;
            }
            if (ns == null || ns.isBlank()) return true;
            return Arrays.stream(allowedNamespaces.split(","))
                    .map(String::trim)
                    .anyMatch(s -> s.equals("*") || s.equals(ns.trim()));
        }
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class IntegratedApp {
        @JsonCreator
        public IntegratedApp() {
            this.signAlg = "HMAC-SHA256";
            this.allowedRoles = "SUPER_ADMIN,OPERATOR,VIEWER";
            this.allowedNamespaces = "*";
            this.allowedOrigins = "https://admin.example.com";
            this.status = 1;
        }
        private Long id;
        private String appKey;
        private String appName;
        @JsonIgnore
        private String appSecretEnc;
        private String secretPrefix;
        private String signAlg;
        private String allowedRoles;
        private String allowedNamespaces;
        private String allowedOrigins;
        private int status;
        private long callCount;
        private LocalDateTime lastUsedAt;
        private String remark;
        /** 双向网关授权配置（仅平台集成嵌入模式生效；独立访问不受影响） */
        private boolean bidirectionalEnabled;
        private String gatewayBaseUrl;
        private String gatewayRoutePrefix;
        private String gatewayAppId;
        @JsonIgnore
        private String gatewayAppKeyEnc;
        private String gatewayKeyPrefix;
        private boolean gatewayKeyConfigured;
        private String createBy;
        private LocalDateTime createTime;
        private String updateBy;
        private LocalDateTime updateTime;
    }

    @Data
    @Builder
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AuditRecord {
        @JsonCreator public AuditRecord() {}
        private Long id;
        private String operator;
        private String roleCode;
        private String clientIp;
        private String category;
        private String action;
        private String target;
        private String riskLevel;
        private String result;
        private String detail;
        private LocalDateTime createTime;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class FrontendApp {
        @JsonCreator
        public FrontendApp() {
            this.namespaceId = "prod";
            this.appType = "QIANKUN_MICRO_APP";
            this.version = "v1.0.0";
            this.enabled = true;
            this.healthStatus = "UNKNOWN";
        }
        private Long id;
        private String namespaceId;
        private String appCode;
        private String appName;
        private String appType;           // QIANKUN_MICRO_APP | STANDALONE_WEB | H5_APP | MINIAPP
        private String entryUrl;
        private String activeRule;
        private String healthUrl;
        private String version;
        private String grayVersion;
        private String grayEntryUrl;
        private String grayRules;
        private String upstreamServices;  // 逗号分隔关联后端服务名
        private boolean enabled;
        private String healthStatus;      // HEALTHY | DEGRADED | DOWN | UNKNOWN
        private int lastLatencyMs;
        private int lastHttpStatus;
        private LocalDateTime lastCheckTime;
        private String lastError;
        private String description;
        private String updateBy;
        private LocalDateTime updateTime;
        /** 运行时联动：关联后端服务在线实例摘要（不落库） */
        private List<String> upstreamSummary;
    }
}
