# 05 · 安全架构与严格抗量子单轨模式

## 1. 全链路纵深防御体系

星枢在保持**零外部认证服务依赖**（避免循环依赖）的前提下，内置端到端企业级安全基线：

```mermaid
flowchart LR
    B["浏览器 / 外部请求"] --> NGINX["Nginx 独立入口\n阻断 /v1/data/** & /v1/integration/** (403)\n隐藏 Server 头 + CSP"]
    NGINX --> PQC["RegistryPqcTransportFilter\n(HIGHEST_PRECEDENCE)\nSTRICT_PQC_ONLY 明文拒 426\nML-KEM-768 + ML-DSA-65 + AES-GCM\n12B Nonce 防重放"]
    PQC --> AUTH["RegistryAuthWebFilter\n(HIGHEST_PRECEDENCE + 10)\nWAF 护盾 (SQLi/XSS/穿越 403)\nHMAC-SHA256 令牌 + Redis 吊销\n首登强改密硬拦截 40301\nRBAC 角色 + 命名空间作用域"]
    AUTH --> BIZ["业务控制器 + reg_audit_log 全量审计"]
```

## 2. NIST 后量子双向报文加密隧道与严格单轨（`STRICT_PQC_ONLY`）

### 握手与加解密协议（`pqc-v1`）

1. **双公钥与背书验签（`GET /v1/ops/pqc/public-key`）**：
   - 下发 **ML-KEM-768（1184B 公钥）** + **ML-DSA-65（1952B 公钥）** 及 ML-DSA-65 对 KEM 公钥的 3309B 背书签名；
   - 前端（`@noble/post-quantum`）强制执行 `ml_dsa65.verify()` 验签，失败立即安全阻断，**严禁静默降级明文**。
2. **量子会话建立（`POST /v1/ops/pqc/session`）**：
   - 前端 `ml_kem768.encapsulate(kemPub)` 生成 1088B `kemCt` 与 32B 共享秘密；
   - 服务端解封后将 `sid -> sharedSecret` 存入 Redis（TTL 3600s，跨全部集群节点共享），并用 ML-DSA-65 签章 `(sid | kemKid | expireAt)` 返回；前端再次验签。
3. **逐次双向密文传输**：
   - 每次请求生成随机 12B Nonce，经 RFC 5869 **`HKDF-SHA3-256(sharedSecret, nonce, "dwl-reg-req|" + sid)`** 派生独立 256-bit 密钥 + `AES-256-GCM`（AAD=`req|<sid>`）加密请求体；服务端校验 Nonce 一次性缓存防重放；
   - 服务端响应采用反向派生上下文 `"dwl-reg-resp|" + sid` + 新 12B Nonce 加密返回 `{"v":"pqc-v1","ciphertext":"..."}`，响应头标注 `X-Pqc-Transport-Verified: true` 与 `X-Pqc-Policy`。

### 单轨 vs 双轨切换策略

| 环境变量 `DWL_REGISTRY_PQC_MODE` | 传输层行为 | 存储层行为 |
| :--- | :--- | :--- |
| **`STRICT_PQC_ONLY`（生产推荐）** | 除 `/v1/ops/pqc/**` 外，任何明文请求均硬拒绝返回 **`HTTP 426` (`code=42601`)** | 强制全部新发布配置以 `enc:pqc1:` 落库，显式拒绝经典 `enc:v1:` |
| **`DUAL_TRACK`（本地调试兼容）** | 优先支持 `pqc-v1` 双向密文，同时兼容命令行明文调试 | 支持按需加密与历史 `enc:v1:` 读取 |

## 3. 独立用户管理、RBAC 与防爆破守卫

- **口令存储**：`PBKDF2WithHmacSHA256`（120,000 次迭代 + 16B 随机盐）+ 强密码策略（≥ 8 位且含大小写/数字/符号至少 3 类）；
- **三级角色与命名空间隔离**：
  - `SUPER_ADMIN`：全量权限（含用户管理、权限编辑、重置密码、强制踢下线与审计查阅；内置保护禁止停用或删除最后一名活跃超管）；
  - `OPERATOR`：在 `allowed_namespaces` 范围内执行服务治理、配置发布回滚与前端应用管理；
  - `VIEWER`：只读与脱敏查看，服务端拦截一切非 GET 变更操作（`403`）。
- **登录防爆破锁定**：按 `username + clientIp` 在 Redis 跨节点统计连续失败次数，**5 次失败锁定 15 分钟**（返回 `429`）；
- **首次登录强制改密守卫**：`pwd_reset_required = TRUE` 的账号在完成自主改密前，除 `/v1/ops/auth/{me,change-password,logout}` 外，服务端对一切业务接口硬拦截 **`403` (`code=40301`)**；
- **令牌实时吊销**：登出写 Redis 黑名单，改密/停用/降权/管理员踢下线自增 `token_version`，旧令牌毫秒级失效；
- **WAF 与全量审计**：URL 解码后实时检测 SQL 注入 / XSS / 路径穿越（返回 `403` + `X-Dwl-Waf-Alert`）；全部安全与变更事件落入 `dwl_registry.reg_audit_log`。

## 4. 企业应用集成授权与联邦免密 SSO（App Integration）

星枢支持通过标准企业级 **应用集成授权（App Integration / Federated SSO）** 无缝嵌入统一运维门户，同时保持独立部署零循环依赖：

1. **受信任应用登记表（`dwl_registry.reg_integrated_app`）**：应用密钥 `app_secret_enc` 经 NIST ML-KEM-768 信封加密落库；超管可在「用户与安全中心 → 应用集成授权」完成 CRUD 与密钥轮换。
2. **双阶段零密码联邦鉴权**：
   - **Stage 1（内网 M2M 签发）**：统一运维平台后端以 `HMAC-SHA256 + Timestamp(±5m) + Nonce(6m 防重放)` 签名调用内网 `POST /v1/integration/sso/ticket`（公网 Nginx 对 `/v1/integration/**` 返回 `403`），签发 60s 一次性票据 `DWLSST_...` 写入 Redis 跨节点共享；
   - **Stage 2（后量子隧道原子换票）**：嵌入式控制台（`?embed=1`）经严格 `origin` 校验（可通过 `VITE_TRUSTED_PARENT_ORIGINS` 配置）接收票据，走 `pqc-v1` 隧道调用 `POST /v1/ops/auth/integration-login` 原子换取 `DWLINT1.` 联邦会话令牌；
   - **瞬时吊销与双向网关授权**：停用某 `appKey` 时其签发令牌实时失效；可选开启双向网关校验，绑定网关 `AppId` 与 `AppKey` 实现双向熔断。
