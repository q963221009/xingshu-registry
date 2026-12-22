-- ============================================================
-- DWL Registry v2.0 增量表结构（PostgreSQL 幂等脚本）
-- 1. 独立用户与 RBAC 权限管理（reg_user）
-- 2. 全量安全审计日志（reg_audit_log）
-- 3. 前端微应用与独立端服务注册发现与健康巡检（reg_frontend_app）
-- ============================================================

CREATE SCHEMA IF NOT EXISTS dwl_registry;

CREATE TABLE IF NOT EXISTS dwl_registry.reg_user (
    id                 BIGSERIAL PRIMARY KEY,
    username           VARCHAR(64)  NOT NULL UNIQUE,
    display_name       VARCHAR(128) NOT NULL DEFAULT '',
    password_hash      VARCHAR(256) NOT NULL,
    role_code          VARCHAR(32)  NOT NULL DEFAULT 'VIEWER',
    allowed_namespaces VARCHAR(500) NOT NULL DEFAULT '*',
    status             SMALLINT     NOT NULL DEFAULT 1,
    pwd_reset_required BOOLEAN      NOT NULL DEFAULT FALSE,
    token_version      BIGINT       NOT NULL DEFAULT 1,
    last_login_at      TIMESTAMP(6),
    last_login_ip      VARCHAR(64)  NOT NULL DEFAULT '',
    create_by          VARCHAR(64)  NOT NULL DEFAULT 'system',
    create_time        TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by          VARCHAR(64)  NOT NULL DEFAULT 'system',
    update_time        TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_reg_user_role ON dwl_registry.reg_user (role_code, status);

CREATE TABLE IF NOT EXISTS dwl_registry.reg_audit_log (
    id          BIGSERIAL PRIMARY KEY,
    operator    VARCHAR(64)  NOT NULL DEFAULT '',
    role_code   VARCHAR(32)  NOT NULL DEFAULT '',
    client_ip   VARCHAR(64)  NOT NULL DEFAULT '',
    category    VARCHAR(32)  NOT NULL DEFAULT 'SYSTEM',
    action      VARCHAR(64)  NOT NULL DEFAULT '',
    target      VARCHAR(256) NOT NULL DEFAULT '',
    risk_level  VARCHAR(16)  NOT NULL DEFAULT 'LOW',
    result      VARCHAR(16)  NOT NULL DEFAULT 'SUCCESS',
    detail      VARCHAR(1000) NOT NULL DEFAULT '',
    create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_reg_audit_time ON dwl_registry.reg_audit_log (create_time DESC);
CREATE INDEX IF NOT EXISTS idx_reg_audit_cat  ON dwl_registry.reg_audit_log (category, risk_level);

CREATE TABLE IF NOT EXISTS dwl_registry.reg_frontend_app (
    id                BIGSERIAL PRIMARY KEY,
    namespace_id      VARCHAR(64)  NOT NULL DEFAULT 'prod',
    app_code          VARCHAR(64)  NOT NULL,
    app_name          VARCHAR(128) NOT NULL,
    app_type          VARCHAR(32)  NOT NULL DEFAULT 'QIANKUN_MICRO_APP',
    entry_url         VARCHAR(512) NOT NULL DEFAULT '',
    active_rule       VARCHAR(256) NOT NULL DEFAULT '',
    health_url        VARCHAR(512) NOT NULL DEFAULT '',
    version           VARCHAR(64)  NOT NULL DEFAULT 'v1.0.0',
    gray_version      VARCHAR(64)  NOT NULL DEFAULT '',
    gray_entry_url    VARCHAR(512) NOT NULL DEFAULT '',
    gray_rules        TEXT         NOT NULL DEFAULT '',
    upstream_services VARCHAR(512) NOT NULL DEFAULT '',
    enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    health_status     VARCHAR(24)  NOT NULL DEFAULT 'UNKNOWN',
    last_latency_ms   INT          NOT NULL DEFAULT 0,
    last_http_status  INT          NOT NULL DEFAULT 0,
    last_check_time   TIMESTAMP(6),
    last_error        VARCHAR(500) NOT NULL DEFAULT '',
    description       VARCHAR(500) NOT NULL DEFAULT '',
    update_by         VARCHAR(64)  NOT NULL DEFAULT 'system',
    update_time       TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (namespace_id, app_code)
);

CREATE INDEX IF NOT EXISTS idx_reg_fe_ns_type ON dwl_registry.reg_frontend_app (namespace_id, app_type, enabled);
