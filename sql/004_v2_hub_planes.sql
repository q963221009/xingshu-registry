-- ============================================================================
-- XingShu Registry v2.0 精简核心表结构（PostgreSQL 幂等脚本）
-- 1. 配置灰度双轨表（reg_config_gray）
-- 2. AI 智能体 / MCP Server / 模型端点统一注册表（reg_ai_asset）
-- 3. OpenFeature 特性开关与渐进式放量表（reg_feature_flag）
-- 4. 实时流量/泳道路由策略表（reg_traffic_policy）
-- 5. 实测调用链拓扑边表（reg_observed_trace_edge）
-- ============================================================================

CREATE SCHEMA IF NOT EXISTS dwl_registry;

CREATE TABLE IF NOT EXISTS dwl_registry.reg_config_gray (
    id              BIGSERIAL    PRIMARY KEY,
    namespace_id    VARCHAR(64)  NOT NULL DEFAULT 'public',
    group_name      VARCHAR(128) NOT NULL DEFAULT 'DEFAULT_GROUP',
    data_id         VARCHAR(256) NOT NULL,
    gray_name       VARCHAR(64)  NOT NULL DEFAULT 'canary',
    gray_rule_type  VARCHAR(32)  NOT NULL DEFAULT 'IP_OR_LANE',
    gray_rule_expr  TEXT         NOT NULL DEFAULT '',
    content         TEXT         NOT NULL DEFAULT '',
    content_type    VARCHAR(32)  NOT NULL DEFAULT 'yaml',
    md5             VARCHAR(64)  NOT NULL DEFAULT '',
    encrypted       BOOLEAN      NOT NULL DEFAULT FALSE,
    enabled         BOOLEAN      NOT NULL DEFAULT TRUE,
    operator        VARCHAR(64)  NOT NULL DEFAULT 'system',
    update_time     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_reg_config_gray UNIQUE (namespace_id, group_name, data_id)
);

CREATE TABLE IF NOT EXISTS dwl_registry.reg_ai_asset (
    id                BIGSERIAL    PRIMARY KEY,
    namespace_id      VARCHAR(64)  NOT NULL DEFAULT 'prod',
    asset_code        VARCHAR(64)  NOT NULL,
    asset_name        VARCHAR(128) NOT NULL,
    asset_type        VARCHAR(32)  NOT NULL DEFAULT 'MCP_HTTP',
    protocol          VARCHAR(32)  NOT NULL DEFAULT 'MCP-2025',
    endpoint_url      VARCHAR(512) NOT NULL DEFAULT '',
    health_url        VARCHAR(512) NOT NULL DEFAULT '',
    version           VARCHAR(64)  NOT NULL DEFAULT 'v1.0.0',
    gray_version      VARCHAR(64)  NOT NULL DEFAULT '',
    gray_endpoint_url VARCHAR(512) NOT NULL DEFAULT '',
    gray_rules        TEXT         NOT NULL DEFAULT '',
    risk_tier         VARCHAR(24)  NOT NULL DEFAULT 'LOW',
    capabilities_json TEXT         NOT NULL DEFAULT '[]',
    tools_json        TEXT         NOT NULL DEFAULT '[]',
    upstream_services VARCHAR(512) NOT NULL DEFAULT '',
    enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    health_status     VARCHAR(24)  NOT NULL DEFAULT 'UNKNOWN',
    last_latency_ms   INT          NOT NULL DEFAULT 0,
    last_error        VARCHAR(500) NOT NULL DEFAULT '',
    last_check_time   TIMESTAMP(6),
    description       VARCHAR(500) NOT NULL DEFAULT '',
    update_by         VARCHAR(64)  NOT NULL DEFAULT 'system',
    update_time       TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_reg_ai_asset UNIQUE (namespace_id, asset_code)
);

CREATE INDEX IF NOT EXISTS idx_reg_ai_asset_ns_type ON dwl_registry.reg_ai_asset (namespace_id, asset_type, enabled);

CREATE TABLE IF NOT EXISTS dwl_registry.reg_feature_flag (
    id               BIGSERIAL    PRIMARY KEY,
    namespace_id     VARCHAR(64)  NOT NULL DEFAULT 'prod',
    flag_key         VARCHAR(128) NOT NULL,
    flag_name        VARCHAR(160) NOT NULL,
    value_type       VARCHAR(24)  NOT NULL DEFAULT 'BOOLEAN',
    default_variant  VARCHAR(64)  NOT NULL DEFAULT 'off',
    variants_json    TEXT         NOT NULL DEFAULT '{"on":true,"off":false}',
    rules_json       TEXT         NOT NULL DEFAULT '[]',
    rollout_percent  INT          NOT NULL DEFAULT 0,
    linked_service   VARCHAR(128) NOT NULL DEFAULT '',
    enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
    revision         BIGINT       NOT NULL DEFAULT 1,
    description      VARCHAR(500) NOT NULL DEFAULT '',
    update_by        VARCHAR(64)  NOT NULL DEFAULT 'system',
    update_time      TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_reg_feature_flag UNIQUE (namespace_id, flag_key)
);

CREATE INDEX IF NOT EXISTS idx_reg_flag_ns ON dwl_registry.reg_feature_flag (namespace_id, enabled);

CREATE TABLE IF NOT EXISTS dwl_registry.reg_traffic_policy (
    id             BIGSERIAL    PRIMARY KEY,
    namespace_id   VARCHAR(64)  NOT NULL DEFAULT 'prod',
    policy_code    VARCHAR(64)  NOT NULL,
    policy_name    VARCHAR(160) NOT NULL,
    service_name   VARCHAR(128) NOT NULL,
    policy_type    VARCHAR(32)  NOT NULL DEFAULT 'ROUTE',
    priority       INT          NOT NULL DEFAULT 100,
    spec_json      TEXT         NOT NULL DEFAULT '{}',
    enabled        BOOLEAN      NOT NULL DEFAULT TRUE,
    revision       BIGINT       NOT NULL DEFAULT 1,
    description    VARCHAR(500) NOT NULL DEFAULT '',
    update_by      VARCHAR(64)  NOT NULL DEFAULT 'system',
    update_time    TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_reg_traffic_policy UNIQUE (namespace_id, policy_code)
);

CREATE INDEX IF NOT EXISTS idx_reg_traffic_ns_svc ON dwl_registry.reg_traffic_policy (namespace_id, service_name, enabled);

CREATE TABLE IF NOT EXISTS dwl_registry.reg_observed_trace_edge (
    id              BIGSERIAL        PRIMARY KEY,
    namespace_id    VARCHAR(64)      NOT NULL DEFAULT 'prod',
    source_service  VARCHAR(128)     NOT NULL,
    target_service  VARCHAR(128)     NOT NULL,
    target_plane    VARCHAR(32)      NOT NULL DEFAULT 'SERVICE',
    protocol        VARCHAR(32)      NOT NULL DEFAULT 'HTTP',
    call_count      BIGINT           NOT NULL DEFAULT 0,
    error_count     BIGINT           NOT NULL DEFAULT 0,
    avg_latency_ms  DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    p95_latency_ms  DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    last_trace_id   VARCHAR(128)     NOT NULL DEFAULT '',
    last_seen_time  TIMESTAMP(6)     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_reg_observed_trace_edge UNIQUE (namespace_id, source_service, target_service, protocol)
);
