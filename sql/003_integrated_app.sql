-- ============================================================================
-- XingShu Registry v1.0 增量表结构：应用集成授权与联邦免密 SSO（PostgreSQL 幂等脚本）
-- ============================================================================

CREATE SCHEMA IF NOT EXISTS dwl_registry;

CREATE TABLE IF NOT EXISTS dwl_registry.reg_integrated_app (
    id                    BIGSERIAL    PRIMARY KEY,
    app_key               VARCHAR(64)  NOT NULL UNIQUE,
    app_name              VARCHAR(128) NOT NULL,
    app_secret_enc        TEXT         NOT NULL,
    secret_prefix         VARCHAR(24)  NOT NULL DEFAULT '',
    sign_alg              VARCHAR(32)  NOT NULL DEFAULT 'HMAC-SHA256',
    allowed_roles         VARCHAR(128) NOT NULL DEFAULT 'SUPER_ADMIN,OPERATOR,VIEWER',
    allowed_namespaces    VARCHAR(512) NOT NULL DEFAULT '*',
    allowed_origins       VARCHAR(512) NOT NULL DEFAULT '',
    status                SMALLINT     NOT NULL DEFAULT 1,
    call_count            BIGINT       NOT NULL DEFAULT 0,
    last_used_at          TIMESTAMP(6),
    remark                VARCHAR(500) NOT NULL DEFAULT '',
    bidirectional_enabled BOOLEAN      NOT NULL DEFAULT FALSE,
    gateway_base_url      VARCHAR(256) NOT NULL DEFAULT '',
    gateway_route_prefix  VARCHAR(128) NOT NULL DEFAULT '/admin-api/registry-ops',
    gateway_app_id        VARCHAR(64)  NOT NULL DEFAULT '',
    gateway_app_key_enc   TEXT         NOT NULL DEFAULT '',
    gateway_key_prefix    VARCHAR(24)  NOT NULL DEFAULT '',
    create_by             VARCHAR(64)  NOT NULL DEFAULT 'system',
    create_time           TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by             VARCHAR(64)  NOT NULL DEFAULT 'system',
    update_time           TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_reg_int_app_status ON dwl_registry.reg_integrated_app (status);
