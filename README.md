<div align="center">

# 星枢 · XingShu Registry v2.1

**轻量级抗量子云原生与 AI 统一服务注册与配置中心（微服务 · 微前端 · AI MCP/A2A · 8 格式抗量子配置 · OpenFeature · 泳道路由与实测拓扑）**

[![Maven Central](https://img.shields.io/maven-central/v/cn.duowanglian/xingshu-registry-spring-boot-starter?label=Maven%20Central&color=2b45c5)](https://central.sonatype.com/artifact/cn.duowanglian/xingshu-registry-spring-boot-starter)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Version](https://img.shields.io/badge/Release-v2.1.0-0f766e.svg)](CHANGELOG.md)
[![Java](https://img.shields.io/badge/Java-21%2B%20%7C%20JDK%2025%20LTS-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.3-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![gRPC](https://img.shields.io/badge/gRPC-HTTP%2F2%20Bidi%20Stream-244c5a.svg)](https://grpc.io/)
[![Post-Quantum](https://img.shields.io/badge/NIST%20PQC-ML--KEM--768%20%2B%20ML--DSA--65-6f42c1.svg)](docs/05-security-and-strict-pqc.md)
[![Vue 3](https://img.shields.io/badge/Console-Vue%203.5%20%2B%20Vite%208%20%2B%20CM6-42b883.svg)](console/)

[English](README.en.md) · **[详细接入手册](docs/10-integration-manual.md)** · [Java SDK 指南](docs/07-java-sdk-guide.md) · [全景架构](docs/01-architecture.md) · [安全架构](docs/05-security-and-strict-pqc.md) · [部署运维](docs/08-deployment-and-troubleshooting.md)

</div>

---

## ✨ 为什么选择星枢（XingShu Registry v2.1）？

传统注册配置中心停留在「后端微服务 + 静态配置」时代。**星枢 v2.1** 回归轻量、克制、实用的产品定位，聚焦真实线上最核心的 **6 大控制面平面**，基于 **Spring Boot 4 WebFlux + 原生 gRPC HTTP/2 双向流 + NIST 后量子密码学（ML-KEM-768 / ML-DSA-65）** 打造，零外部业务耦合：

| 核心平面 | 能力亮点 |
| :--- | :--- |
| **1. 微服务注册与发现** | gRPC HTTP/2 双向长连接毫秒推送、`180ms` 合并防抖、`30%` 推空保护、自动发现集群节点、实例上下线/调权与统一对象上下文抽屉 |
| **2. 8 格式动态配置与开关** | 原生支持 **`yaml` / `properties` / `json` / `xml`（禁用 XXE）/ `toml` / `ini` / `html` / `text`**；内置 **CodeMirror 6** 语法高亮编辑器与跳转行号校验；`enc:pqc1:` 抗量子密文落库、双轨灰度、历史 Diff 回滚、监听者 MD5 矩阵与 **OpenFeature** 开关 |
| **3. 前端微应用与 AI/MCP 资产** | 微前端 Manifest 灰度下发与并发探活；AI MCP Server / A2A Agent / 模型端点注册、真实协议探活与上游服务关联 |
| **4. 轻量泳道与流量路由** | 按 Header / 泳道 / 权重路由内嵌至服务上下文抽屉，SDK 自动完成全链路 `X-Xingshu-Lane` 染色透传 |
| **5. 实时调用拓扑与爆炸半径** | 支持依赖声明 + 实测调用链边采集上报；星团总览 / 节点聚焦 / 全量明细三视图与变更前 BFS 爆炸半径推演 |
| **6. 命名空间、RBAC 与审计** | 命名空间隔离、PBKDF2 RBAC、应用集成免密 SSO、WAF 护盾、操作审计与 **`STRICT_PQC_ONLY` 抗量子单轨隧道** |

---

## 📦 1 分钟引入 SDK（Maven 中央仓库已正式上架）

`cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.0` 已正式发布至 **Maven Central** 与阿里云公共镜像，零私有仓库配置、直接引用：

### Maven

```xml
<dependency>
    <groupId>cn.duowanglian</groupId>
    <artifactId>xingshu-registry-spring-boot-starter</artifactId>
    <version>1.1.0</version>
</dependency>
```

### Gradle（Kotlin DSL）

```kotlin
dependencies {
    implementation("cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.0")
}
```

### 最小 `application.yml`

```yaml
spring:
  application:
    name: order-service
  config:
    import:
      - optional:dwl-registry:order-service.yml

dwl:
  registry:
    enabled: true
    server-http-addr: http://127.0.0.1:9008
    grpc-host: 127.0.0.1
    grpc-port: 9009
    token: ${DWL_REGISTRY_TOKEN:<YOUR_TOKEN>}
    namespace-id: prod
```

完整 11 章实战配置、8 格式解析、热刷新、OpenFeature、泳道染色、多语言示例与 Nacos 迁移指南请参阅：**[《星枢全栈详细接入手册》](docs/10-integration-manual.md)**。

---

## 🖥 极简 6 菜单控制台（v2.1 全新视觉）

- **总览**：SVG 环形健康度仪表盘、协议遥测芯片、4 卡 Bento KPI、集群高可用节点水位/长连分布、近期变更动态、命名空间隔离分布与引擎参数；
- **服务**：健康状态过滤、服务健康进度条与统一右侧服务上下文抽屉；
- **配置**：CodeMirror 6 八格式语法高亮编辑器、发前校验点击跳转行号、灰度发布、历史 Diff 回滚、监听者矩阵、特性开关与跨环境对比；
- **应用与 AI**：前端微应用清单与灰度 Manifest、AI & MCP 资产注册与协议探活；
- **拓扑**：星团总览 / 节点聚焦 / 全量明细、实时流光边与爆炸半径模拟；
- **安全**：抗量子态势、RBAC 用户、应用集成授权与审计日志；
- **顶栏内置「接入指南」抽屉**：支持实时替换地址/命名空间/服务名并一键复制全部代码片段。

---

## 🚀 快速开始

### 方式一：Docker Compose 一键全栈启动（推荐）

```bash
cd deploy/docker-compose
cp .env.example .env
# 修改 .env 中的管理员密码与 32 字节以上主密钥
docker compose up -d --build
```

- **管理控制台**：`http://localhost:9088`（默认账号 `dwladmin`，密码见 `.env` 中 `DWL_REGISTRY_ADMIN_PASSWORD`）
- **健康检查**：`http://localhost:9008/actuator/health`
- **gRPC 端口**：`localhost:9009`

> 纯内存轻量体验（无需 PostgreSQL / Redis）：`docker compose -f docker-compose.standalone.yml up -d --build`。

### 方式二：源码本地构建与测试

环境要求：**JDK 21+**（推荐 Temurin JDK 25 LTS）、**Maven 3.9+**、**Node.js 22+**。

```bash
mvn -B clean test package -DskipTests=false
cd console && npm ci && npm run build
```

---

## 📚 文档导航

| 文档 | 内容说明 |
| :--- | :--- |
| **[10 · 全栈详细接入手册](docs/10-integration-manual.md)** | Maven Central 直连、24 项参数表、8 格式热更新、灰度/开关/泳道/拓扑、多语言与 Nacos 迁移 |
| [07 · Java SDK 快速指南](docs/07-java-sdk-guide.md) | Spring Boot 4 Starter 核心 API 与编程式用法 |
| [01 · 全景架构](docs/01-architecture.md) | 分层架构与核心数据流 |
| [02 · 内存引擎与 gRPC 双向流](docs/02-memory-engine-and-grpc.md) | 无锁快照、推送防抖与推空保护 |
| [03 · 高可用集群与防脑裂](docs/03-ha-cluster-and-failover.md) | 自适应 HA、Redis Stream 与反熵对账 |
| [04 · 配置中心与 8 格式/抗量子存储](docs/04-config-center-and-pqc-storage.md) | 8 种格式校验解析、`enc:pqc1:` 信封加密与 Diff 回滚 |
| [05 · 安全架构与严格 PQC 单轨](docs/05-security-and-strict-pqc.md) | `ML-KEM-768` + `ML-DSA-65` 双向隧道、RBAC 与 WAF |
| [06 · 前端微应用注册中心](docs/06-frontend-app-registry.md) | qiankun/Web/H5 探活与灰度 Manifest |
| [08 · 部署与排错运维](docs/08-deployment-and-troubleshooting.md) | Docker / K8s / Helm 与 Grafana 监控 |
| [09 · v2.1 控制面枢纽说明](docs/09-nextgen-hub-v2.md) | 六大核心平面接口一览 |

## 📁 仓库结构

```text
xingshu-registry/
├── pom.xml                       # Maven 父工程 (cn.duowanglian:xingshu-registry-parent:2.1.0)
├── server/                       # 控制面服务端 (HTTP :9008 / gRPC :9009)
├── starter/                      # 客户端 Starter SDK (含独立 pom-central.xml)
├── console/                      # Vue 3.5 + Vite 8 + CodeMirror 6 控制台
├── sql/                          # PostgreSQL 幂等 DDL 与 v2.1 瘦身脚本 (001~004, 013)
├── deploy/                       # Docker Compose / Kubernetes / Helm / Grafana
└── docs/                         # 10 篇架构、安全、详细接入手册与运维文档
```

## License

基于 [MIT License](LICENSE) 开源（SDK `starter/` 独立发布包基于 Apache License 2.0 协议发布至 Maven Central）。
