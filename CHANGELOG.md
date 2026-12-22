# Changelog

All notable changes to **XingShu Registry (星枢)** will be documented in this file.

## [2.0.0] - 2026-12-22

### Added
- **Quad-Plane Cloud & Agentic Control Plane Hub (`server/` & `sql/004_v2_hub_planes.sql`)**:
  - **AI / MCP & A2A Asset Plane (`RegistryAiAssetStore`)**: First-class registration, real JSON-RPC 2.0 MCP `tools/list` & A2A `agent-card.json` protocol probing (with cloud-metadata SSRF guard), risk-tier classification, semantic capability discovery, and tenant canary routing.
  - **Config Dual-Track Gray Release & Watcher Consistency Matrix (`RegistryConfigStore` + `RegistryWsSessionHub`)**: IP / Lane / Deterministic Percentage canary configs, one-click promote to formal, instant stop, and per-watcher live `appliedMd5` vs `serverMd5` drift detection (`SYNCED / DRIFTED`).
  - **CNCF OpenFeature Feature Flags Engine (`RegistryFeatureFlagStore`)**: Multi-variant (`BOOLEAN / STRING / NUMBER / JSON`) flags, ordered conditional rules (`EQUALS / IN / CONTAINS / PREFIX`), deterministic `SHA-256` percentage bucketing, and live evaluation sandbox.
  - **Real-Time Traffic Governance & Envoy xDS v3 Compiler (`RegistryTrafficPolicyStore`)**: Manage `ROUTE / RATE_LIMIT / CIRCUIT_BREAKER / FAULT_INJECTION` policies and live-compile standard Envoy xDS v3 (`CDS / EDS / RDS`) snapshots.
  - **4-Plane Topology Graph, Blast Radius Simulator & Control-Plane Time-Machine (`RegistryTopologyAndBlastRadiusService` + `RegistryTimelineStore`)**: Auto-linked Frontend ⇄ AI/MCP ⇄ Microservice ⇄ Config/Flag/Policy topology, BFS blast-radius risk scoring before change rollout, immutable event timeline, and CloudEvents 1.0 export.
  - **PQC-SPIFFE Workload Identity CA (`RegistryPqcSpiffeCaService`)**: Issues short-lived `spiffe://xingshu.local/ns/{ns}/{kind}/{name}` workload credentials (`XSPQC1.*`) signed with **NIST FIPS 204 `ML-DSA-65`** and cluster-wide millisecond Redis revocation.
  - **Self-Hosted Standard MCP Server (`RegistrySelfMcpController`)**: Built-in JSON-RPC 2.0 MCP endpoints (`/v1/ops/mcp` & `/v1/data/mcp`) exposing 7 read-only & simulation tools so AI SRE agents can safely inspect cluster topology and blast radius.
- **Starter SDK v2.0 (`starter/`)**:
  - True Spring Boot 4 / Spring Cloud 2025 hot reload via `DwlRegistryConfigRefresher` (in-place `PropertySource` replacement + `EnvironmentChangeEvent` driving `@RefreshScope`) and declarative `@RegistryConfigListener`.
  - Lane-aware gray config fetching (`dwl.registry.lane`), live applied-MD5 reporting over gRPC, plus SDK helpers for OpenFeature evaluation, AI asset discovery, traffic policies, and PQC-SVID issuance/verification.
- **Vue 3 Console v2.0 (`console/`) & Cloud-Native Packaging (`deploy/` & `.github/`)**:
  - Added `AiMeshTab.vue` (with built-in MCP JSON-RPC sandbox), `GovernanceHubTab.vue` (OpenFeature + Traffic + Envoy xDS v3 + PQC-SPIFFE CA), `TopologyRadarTab.vue` (interactive SVG 4-plane topology + blast-radius simulator + time-machine), and `ConfigsTab.vue` gray release & watcher MD5 consistency modals.
  - Added production Helm Chart (`deploy/helm/xingshu-registry/`), Grafana observability dashboard (`deploy/observability/grafana-dashboard.json`), multi-arch GHCR Release workflow (`.github/workflows/release.yml`), Issue/PR templates, and `docs/09-nextgen-hub-v2.md`.

## [1.0.0] - 2026-12-22

### Added
- **High-Concurrency Memory Engine & gRPC Bidi Stream (`server/`)**:
  - Lock-free service snapshot reads, pre-serialized zero-copy broadcasts, `180ms` push coalescing (`PushCoalescer`), and `30%` fail-open empty-push protection.
  - Native HTTP/2 gRPC server (`:9009`, `grpc-netty-shaded`) with `x-registry-token` authentication and instant disconnect deregistration.
- **Dynamic Multi-Node HA & Anti-Split-Brain**:
  - Adaptive `AUTO / STANDALONE / CLUSTER` modes with dedicated `5s / 45s TTL` heartbeat daemon thread, Redis Stream owner-verified event sync, double-strike orphan eviction, and `20s` anti-entropy reconciliation.
- **Post-Quantum Security & Config Center**:
  - NIST FIPS 203 `ML-KEM-768` + NIST FIPS 204 `ML-DSA-65` + `HKDF-SHA3-256` + `AES-256-GCM` control-plane tunnel with `STRICT_PQC_ONLY` (`HTTP 426` on plaintext) and 12B nonce anti-replay.
  - Encrypted-at-rest config storage (`enc:pqc1:`), version history, LCS line diff, one-click rollback, cross-namespace clone, and automatic sensitive field masking.
  - Independent PBKDF2 RBAC (`SUPER_ADMIN / OPERATOR / VIEWER`), brute-force lockout, forced initial password reset, WAF shield, audit log, and App Integration Federated SSO.
- **Unified Frontend & Micro-Frontend Registry**:
  - Registration, virtual-thread active health probing (with SSRF guard), tenant canary manifests, and upstream microservice health linking for qiankun/Web/H5/MiniApp frontends.
- **Spring Boot 4 / Spring Cloud 2025 Client SDK (`starter/`)**:
  - `DiscoveryClient`, `ReactiveDiscoveryClient`, `ConfigDataLoader`, auto cluster-node discovery, and local atomic disk snapshot failover.
- **Standalone Vue 3 Console (`console/`) & Production Deployment Templates (`deploy/`)**:
  - Full-featured Vue 3.5 + Vite 8 + `@noble/post-quantum` management console, Docker Compose (all-in-one / standalone / cluster), and Kubernetes 3-node HA manifests.
