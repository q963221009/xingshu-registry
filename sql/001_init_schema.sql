-- ============================================================================
-- DWL 自主可控万级高并发注册与配置中心（dwl-registry）PostgreSQL 初始化脚本
-- 独立 Schema：dwl_registry（可落于 dwl_system 主库或独立 dwl_registry 库，全程幂等）
-- ============================================================================

CREATE SCHEMA IF NOT EXISTS dwl_registry;

-- 1. 命名空间表（默认内置 public / dev / prod）
CREATE TABLE IF NOT EXISTS dwl_registry.reg_namespace (
    id              BIGSERIAL PRIMARY KEY,
    namespace_id    VARCHAR(64)  NOT NULL,
    namespace_name  VARCHAR(128) NOT NULL,
    description     VARCHAR(500) NOT NULL DEFAULT '',
    status          SMALLINT     NOT NULL DEFAULT 1,
    create_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    create_time     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    update_time     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_reg_namespace_id UNIQUE (namespace_id)
);

-- 2. 配置主表（支持 YAML/PROPERTIES/JSON/TEXT、抗量子加密标记、灰度规则、乐观版本 revision）
CREATE TABLE IF NOT EXISTS dwl_registry.reg_config (
    id              BIGSERIAL PRIMARY KEY,
    namespace_id    VARCHAR(64)  NOT NULL DEFAULT 'public',
    group_name      VARCHAR(128) NOT NULL DEFAULT 'DEFAULT_GROUP',
    data_id         VARCHAR(256) NOT NULL,
    content         TEXT         NOT NULL DEFAULT '',
    content_type    VARCHAR(32)  NOT NULL DEFAULT 'yaml',
    md5             VARCHAR(64)  NOT NULL DEFAULT '',
    revision        BIGINT       NOT NULL DEFAULT 1,
    encrypted       BOOLEAN      NOT NULL DEFAULT FALSE,
    description     VARCHAR(500) NOT NULL DEFAULT '',
    gray_rules      TEXT         NOT NULL DEFAULT '',
    create_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    create_time     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by       VARCHAR(64)  NOT NULL DEFAULT 'system',
    update_time     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_reg_config_key UNIQUE (namespace_id, group_name, data_id)
);

CREATE INDEX IF NOT EXISTS idx_reg_config_ns_group
    ON dwl_registry.reg_config (namespace_id, group_name);

-- 3. 配置版本历史表（全量保留每次发布/修改/回滚/删除快照，支持 Diff 对比与一键回滚）
CREATE TABLE IF NOT EXISTS dwl_registry.reg_config_history (
    id              BIGSERIAL PRIMARY KEY,
    config_id       BIGINT       NOT NULL DEFAULT 0,
    namespace_id    VARCHAR(64)  NOT NULL DEFAULT 'public',
    group_name      VARCHAR(128) NOT NULL DEFAULT 'DEFAULT_GROUP',
    data_id         VARCHAR(256) NOT NULL,
    content         TEXT         NOT NULL DEFAULT '',
    content_type    VARCHAR(32)  NOT NULL DEFAULT 'yaml',
    md5             VARCHAR(64)  NOT NULL DEFAULT '',
    revision        BIGINT       NOT NULL DEFAULT 1,
    encrypted       BOOLEAN      NOT NULL DEFAULT FALSE,
    op_type         VARCHAR(32)  NOT NULL DEFAULT 'PUBLISH',
    change_summary  VARCHAR(500) NOT NULL DEFAULT '',
    operator        VARCHAR(64)  NOT NULL DEFAULT 'system',
    create_time     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_reg_config_history_key_rev
    ON dwl_registry.reg_config_history (namespace_id, group_name, data_id, revision DESC);

-- 4. 服务治理元数据表（保护阈值 protect_threshold、服务说明、默认分组与静态标签）
CREATE TABLE IF NOT EXISTS dwl_registry.reg_service_meta (
    id                BIGSERIAL PRIMARY KEY,
    namespace_id      VARCHAR(64)   NOT NULL DEFAULT 'public',
    group_name        VARCHAR(128)  NOT NULL DEFAULT 'DEFAULT_GROUP',
    service_name      VARCHAR(128)  NOT NULL,
    protect_threshold NUMERIC(5, 4) NOT NULL DEFAULT 0.3000,
    metadata_json     TEXT          NOT NULL DEFAULT '{}',
    description       VARCHAR(500)  NOT NULL DEFAULT '',
    create_by         VARCHAR(64)   NOT NULL DEFAULT 'system',
    create_time       TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_by         VARCHAR(64)   NOT NULL DEFAULT 'system',
    update_time       TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_reg_service_meta UNIQUE (namespace_id, group_name, service_name),
    CONSTRAINT ck_reg_service_protect CHECK (protect_threshold >= 0 AND protect_threshold <= 1)
);

-- 初始化默认命名空间（幂等）
INSERT INTO dwl_registry.reg_namespace (namespace_id, namespace_name, description)
VALUES
    ('public', '公共空间 (public)', '默认公共命名空间，兼容历史无命名空间配置'),
    ('dev',    '开发环境 (dev)',    '开发与联调环境隔离命名空间'),
    ('prod',   '生产环境 (prod)',   '生产集群隔离命名空间')
ON CONFLICT (namespace_id) DO NOTHING;
