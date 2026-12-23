# 04 · 配置中心与抗量子加密存储

## 1. 存储分层与数据模型

配置中心采用 **PostgreSQL (`dwl_registry` Schema) 强一致持久化 + Caffeine L1 热点缓存（最大 10,000 条、10 分钟过期）+ Redis Stream 跨节点缓存失效广播** 三级结构：

| 数据表 | 核心字段 | 说明 |
| :--- | :--- | :--- |
| `dwl_registry.reg_namespace` | `namespace_id` (UNIQUE), `namespace_name`, `description`, `status` | 环境隔离域，启动自动初始化 `public` / `dev` / `prod` |
| `dwl_registry.reg_config` | `(namespace_id, group_name, data_id)` (UNIQUE), `content`, `content_type`, `md5`, `revision`, `encrypted` | 现行生效配置；开启抗量子加密后 `content` 仅存 `enc:pqc1:...` 密文 |
| `dwl_registry.reg_config_history` | `config_id`, `revision`, `op_type` (`PUBLISH`/`DELETE`), `change_summary`, `operator`, `create_time` | 全量变更审计与历史版本快照，支持任意版本行级 Diff 与一键回滚 |

> **离线/单测平滑降级**：若启动时未配置 PostgreSQL 或数据库暂不可达，`RegistryConfigStore` 自动平滑降级至并发内存存储，保证开发测试与极端容灾下核心功能不阻塞。

## 2. NIST FIPS 203 抗量子混合加密落库（`RegistryPqcEnvelope`）

确保数据库与 SQL 备份泄露后仍能抵御「先截获、后量子解密（HNDL）」威胁：

- **密文格式（5 段）**：`enc:pqc1:<kemCtBase64>:<nonceBase64>:<cipherBase64>`
- **加密流程**：
  1. 使用集群主密钥种子 `DWL_REGISTRY_ADMIN_SECRET` 经 `SHA3-256` 确定性派生全集群一致的 **NIST FIPS 203 `ML-KEM-768`** 公私钥对；
  2. 每次落库调用 `MLKEMGenerator` 封装生成一次性 1088B 格密码密文与 32B 量子共享秘密；
  3. 将 `pqSecret || masterKey || AAD`（AAD 强制绑定 `namespaceId@@groupName@@dataId`，防跨命名空间密文替换）经 `SHA3-256` 派生 256-bit DEK；
  4. 使用随机 96-bit Nonce + **`AES-256-GCM`** 完成认证加密落库。
- **单轨策略联动**：当运行于 `STRICT_PQC_ONLY` 模式时，新发布配置**强制自动加密落库**，且读取侧显式拒绝经典 `enc:v1:` 历史密文。

## 3. 配置推送、对账与脱敏预览

1. **毫秒级 gRPC 推送**：发布/回滚/删除配置后，本节点通过 `RegistryWsSessionHub.broadcastConfigChanged()` 向监听该 DataId 的客户端下发 ~120B `PUSH_CONFIG` 信号，并经 Redis Stream 通知其余节点失效 L1 缓存并同步推送；
2. **60s 兜底 MD5 对账**：客户端每 60 秒调用 `POST /v1/data/configs/check` 批量比对本地与服务端 MD5，弥补极端断网窗口可能遗漏的推送；
3. **敏感字段自动脱敏预览**：控制台列表页及只读观察者（`VIEWER`）默认启用 `maskSensitiveText()`，自动识别 `password`/`secret`/`token`/`private-key`/`master-key` 及 JDBC/Redis URI 内嵌口令并替换为 `<REDACTED_BY_DWL_REGISTRY>`；
4. **批量导入导出与跨命名空间克隆**：支持批量导入本地 YAML/Properties/JSON 备份归档、一键导出 JSON 归档、以及跨命名空间批量克隆（`POST /v1/ops/configs/clone`，支持 `SKIP`/`OVERWRITE` 冲突策略）与批量删除（`POST /v1/ops/configs/batch-delete`）。

## 4. 控制台高阶治理能力与 8 种配置格式

- **8 种原生配置格式**：`yaml`、`properties`、`json`、`xml`（禁用 DOCTYPE / 外部实体防 XXE）、`toml`、`ini`、`html`、`text`，服务端校验器、控制台 **CodeMirror 6** 编辑器与 Java SDK `DwlConfigPropertySourceParser` 完全对齐。
- **发前校验与点击跳转行号**：支持 YAML/JSON/XML/TOML/INI/HTML 语法检查及敏感明文密钥扫描，问题列表支持点击 `L<n>` 直接跳转编辑器对应行号。
- **双轨灰度与监听者一致性矩阵**：支持按 IP/泳道（`lane:canary,ip:...`）或百分比（`percentage:20`）灰度下发、一键转全量，实时比对每个长连客户端上报的 `appliedMd5` 与服务端 `serverMd5`。

- **全局命名空间与 `Ctrl+K` 快捷检索**：顶栏集成全局命名空间上下文、`Ctrl+K` 命令面板直达、三档列表密度（紧凑/标准/舒适）与可调轮询周期；
- **专业配置编辑器与真 LCS Diff**：内置实时行号、YAML/JSON/Properties 语法实时校验、JSON 格式化、发前变更 Diff 预览以及支持「仅看差异行」的历史版本 LCS 行级对比；配置列表同步透出实时 `watcherCount` 监听数；
- **服务原地展开与元数据治理**：支持在服务列表原地展开实例卡片（一键上线/摘流、心跳耗时、元数据 KV 在线编辑）、实例批量治理（`POST /v1/ops/services/instances/batch-govern`）与自定义空命名空间删除（`DELETE /v1/ops/namespaces`）。
