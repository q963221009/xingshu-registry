-- ============================================================================
-- XingShu Registry v20261223-0012 废表幂等清理脚本（共 22 张）
-- ⚠️ 执行前必须逐表核验 COUNT(*) = 0，或经人工明确确认后方可删除！
--
-- 2026-12-23 生产执行结果（22 张已全部清理完成）：
--   - 核验 0 行后直接删除：17 张
--   - 经人工明确确认后删除的历史表：5 张（reg_timeline_event 77、
--     reg_alert_rule 6、reg_governance_policy 5、reg_api_contract 1、
--     reg_tenant_workspace 1）
-- ============================================================================

-- ---- 已核验 0 行并删除（17 张） ----
DROP TABLE IF EXISTS dwl_registry.reg_webhook_delivery_log;
DROP TABLE IF EXISTS dwl_registry.reg_webhook_subscription;
DROP TABLE IF EXISTS dwl_registry.reg_change_request;
DROP TABLE IF EXISTS dwl_registry.reg_federation_peer;
DROP TABLE IF EXISTS dwl_registry.reg_secret_lease;
DROP TABLE IF EXISTS dwl_registry.reg_secret_vault;
DROP TABLE IF EXISTS dwl_registry.reg_chaos_drill;
DROP TABLE IF EXISTS dwl_registry.reg_service_quota;
DROP TABLE IF EXISTS dwl_registry.reg_rollout_plan;
DROP TABLE IF EXISTS dwl_registry.reg_data_api_key;
DROP TABLE IF EXISTS dwl_registry.reg_prompt_eval_feedback;
DROP TABLE IF EXISTS dwl_registry.reg_prompt_eval_run;
DROP TABLE IF EXISTS dwl_registry.reg_prompt_history;
DROP TABLE IF EXISTS dwl_registry.reg_prompt_template;
DROP TABLE IF EXISTS dwl_registry.reg_service_catalog;
DROP TABLE IF EXISTS dwl_registry.reg_change_freeze;
DROP TABLE IF EXISTS dwl_registry.reg_tenant_usage_daily;

-- ---- 经人工确认后已删除的历史表（5 张，原行数见注释） ----
DROP TABLE IF EXISTS dwl_registry.reg_timeline_event;    -- 原 77 rows
DROP TABLE IF EXISTS dwl_registry.reg_alert_rule;        -- 原 6 rows
DROP TABLE IF EXISTS dwl_registry.reg_governance_policy; -- 原 5 rows
DROP TABLE IF EXISTS dwl_registry.reg_api_contract;      -- 原 1 row
DROP TABLE IF EXISTS dwl_registry.reg_tenant_workspace;  -- 原 1 row
