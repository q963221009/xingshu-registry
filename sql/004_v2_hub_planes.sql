-- ============================================================================
-- XingShu Registry v2.0 增量表结构：新一代全域控制面枢纽（PostgreSQL 幂等脚本）
-- 1. 配置灰度双轨表（reg_config_gray）
-- 2. AI 智能体 / MCP Server / 模型端点统一注册表（reg_ai_asset）
-- 3. CNCF OpenFeature 特性开关与渐进式放量表（reg_feature_flag）
-- 4. 实时流量治理策略表（reg_traffic_policy：泳道路由/限流/熔断/混沌注入）
-- 5. 控制面时间机器不可变事件流（reg_timeline_event）
-- ============================================================================

CREATE SCHEMA IF NOT EXISTS dwl_registry;

-- 1. 配置灰度发布双轨表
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

-- 2. AI 平面资产统一目录（MCP_HTTP / MCP_SSE / A2A_AGENT / MODEL_ENDPOINT）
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

-- 3. CNCF OpenFeature 特性开关与渐进式放量表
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

-- 4. 实时流量治理策略表（ROUTE / RATE_LIMIT / CIRCUIT_BREAKER / FAULT_INJECTION）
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

-- 5. 控制面时间机器不可变事件流
CREATE TABLE IF NOT EXISTS dwl_registry.reg_timeline_event (
    id             BIGSERIAL    PRIMARY KEY,
    event_id       VARCHAR(64)  NOT NULL UNIQUE,
    namespace_id   VARCHAR(64)  NOT NULL DEFAULT 'prod',
    plane          VARCHAR(32)  NOT NULL DEFAULT 'SYSTEM',
    event_type     VARCHAR(64)  NOT NULL,
    target_id      VARCHAR(256) NOT NULL DEFAULT '',
    severity       VARCHAR(16)  NOT NULL DEFAULT 'INFO',
    operator       VARCHAR(64)  NOT NULL DEFAULT 'system',
    summary        VARCHAR(500) NOT NULL DEFAULT '',
    snapshot_json  TEXT         NOT NULL DEFAULT '{}',
    create_time    TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_reg_timeline_time ON dwl_registry.reg_timeline_event (create_time DESC);
CREATE INDEX IF NOT EXISTS idx_reg_timeline_ns_plane ON dwl_registry.reg_timeline_event (namespace_id, plane, create_time DESC);
