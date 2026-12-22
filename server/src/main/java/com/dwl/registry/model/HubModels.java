package com.dwl.registry.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * XingShu Registry v2.0 新一代全域枢纽领域模型集合：
 * AI MCP/A2A 资产、CNCF OpenFeature 特性开关、实时流量策略、配置灰度与监听一致性、
 * 四维全域拓扑与爆炸半径、PQC-SPIFFE 后量子工作负载 SVID、控制面时间机器事件。
 */
public final class HubModels {

    private HubModels() {}

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ConfigGray {
        @JsonCreator
        public ConfigGray() {
            this.namespaceId = "public";
            this.groupName = "DEFAULT_GROUP";
            this.grayName = "canary";
            this.grayRuleType = "IP_OR_LANE";
            this.contentType = "yaml";
            this.enabled = true;
        }
        private Long id;
        private String namespaceId;
        private String groupName;
        private String dataId;
        private String grayName;
        /** IP_OR_LANE | PERCENTAGE */
        private String grayRuleType;
        /** 例如：ip:10.0.0.1,lane:canary 或 percentage:20 */
        private String grayRuleExpr;
        private String content;
        private String contentType;
        private String md5;
        private boolean encrypted;
        private boolean enabled;
        private String operator;
        private LocalDateTime updateTime;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ConfigWatcherInfo {
        @JsonCreator
        public ConfigWatcherInfo() {}
        private String sessionId;
        private String serviceName;
        private String clientIp;
        private String lane;
        private String appliedMd5;
        private String serverMd5;
        /** SYNCED | DRIFTED | UNKNOWN */
        private String syncState;
        private long connectedAtMs;
        private long lastHeartbeatMs;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AiAsset {
        @JsonCreator
        public AiAsset() {
            this.namespaceId = "prod";
            this.assetType = "MCP_HTTP";
            this.protocol = "MCP-2025";
            this.version = "v1.0.0";
            this.riskTier = "LOW";
            this.capabilitiesJson = "[]";
            this.toolsJson = "[]";
            this.enabled = true;
            this.healthStatus = "UNKNOWN";
        }
        private Long id;
        private String namespaceId;
        private String assetCode;
        private String assetName;
        /** MCP_HTTP | MCP_SSE | A2A_AGENT | MODEL_ENDPOINT */
        private String assetType;
        private String protocol;
        private String endpointUrl;
        private String healthUrl;
        private String version;
        private String grayVersion;
        private String grayEndpointUrl;
        private String grayRules;
        /** LOW | MEDIUM | HIGH */
        private String riskTier;
        private String capabilitiesJson;
        private String toolsJson;
        private String upstreamServices;
        private boolean enabled;
        /** HEALTHY | DEGRADED | DOWN | UNKNOWN */
        private String healthStatus;
        private int lastLatencyMs;
        private String lastError;
        private LocalDateTime lastCheckTime;
        private String description;
        private String updateBy;
        private LocalDateTime updateTime;
        /** 动态聚合字段 */
        private int toolCount;
        private String upstreamSummary;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class FeatureFlag {
        @JsonCreator
        public FeatureFlag() {
            this.namespaceId = "prod";
            this.valueType = "BOOLEAN";
            this.defaultVariant = "off";
            this.variantsJson = "{\"on\":true,\"off\":false}";
            this.rulesJson = "[]";
            this.rolloutPercent = 0;
            this.enabled = true;
            this.revision = 1L;
        }
        private Long id;
        private String namespaceId;
        private String flagKey;
        private String flagName;
        /** BOOLEAN | STRING | NUMBER | JSON */
        private String valueType;
        private String defaultVariant;
        private String variantsJson;
        private String rulesJson;
        private int rolloutPercent;
        private String linkedService;
        private boolean enabled;
        private long revision;
        private String description;
        private String updateBy;
        private LocalDateTime updateTime;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class FlagEvaluationResult {
        @JsonCreator
        public FlagEvaluationResult() {}
        private String flagKey;
        private String variant;
        private Object value;
        /** DISABLED | RULE_MATCH | ROLLOUT_BUCKET | DEFAULT | NOT_FOUND */
        private String reason;
        private String matchedRule;
        private long revision;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class TrafficPolicy {
        @JsonCreator
        public TrafficPolicy() {
            this.namespaceId = "prod";
            this.policyType = "ROUTE";
            this.priority = 100;
            this.specJson = "{}";
            this.enabled = true;
            this.revision = 1L;
        }
        private Long id;
        private String namespaceId;
        private String policyCode;
        private String policyName;
        private String serviceName;
        /** ROUTE | RATE_LIMIT | CIRCUIT_BREAKER | FAULT_INJECTION */
        private String policyType;
        private int priority;
        private String specJson;
        private boolean enabled;
        private long revision;
        private String description;
        private String updateBy;
        private LocalDateTime updateTime;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class TopologyNode {
        @JsonCreator
        public TopologyNode() {}
        private String id;
        private String label;
        /** FRONTEND | SERVICE | AI_ASSET | CONFIG | FLAG | POLICY */
        private String plane;
        private String subType;
        private String namespaceId;
        /** HEALTHY | DEGRADED | DOWN | ACTIVE */
        private String health;
        private Map<String, Object> meta;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class TopologyEdge {
        @JsonCreator
        public TopologyEdge() {}
        private String source;
        private String target;
        /** CALLS | WATCHES | GOVERNS | EXPOSES_TOOL */
        private String relation;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BlastRadiusReport {
        @JsonCreator
        public BlastRadiusReport() {}
        private String targetNodeId;
        private String targetPlane;
        private String targetLabel;
        /** LOW | MEDIUM | HIGH | CRITICAL */
        private String riskLevel;
        private int riskScore;
        private int impactedServiceCount;
        private int impactedFrontendCount;
        private int impactedAiAssetCount;
        private int impactedInstanceCount;
        private List<TopologyNode> directlyImpacted;
        private List<TopologyNode> transitivelyImpacted;
        private List<String> recommendations;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class WorkloadSvid {
        @JsonCreator
        public WorkloadSvid() {}
        private String svidId;
        private String spiffeId;
        private String namespaceId;
        private String workloadKind;
        private String workloadName;
        private String trustDomain;
        private String algorithm;
        private String dsaKeyId;
        private long issuedAtEpochSec;
        private long expiresAtEpochSec;
        private String token;
    }

    @Data
    @Builder(toBuilder = true)
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class TimelineEvent {
        @JsonCreator
        public TimelineEvent() {}
        private Long id;
        private String eventId;
        private String namespaceId;
        /** SERVICE | CONFIG | FRONTEND | AI_ASSET | FLAG | TRAFFIC | SECURITY */
        private String plane;
        private String eventType;
        private String targetId;
        /** INFO | WARN | HIGH */
        private String severity;
        private String operator;
        private String summary;
        private String snapshotJson;
        private LocalDateTime createTime;
    }
}
