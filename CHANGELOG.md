# Changelog

All notable changes to **XingShu Registry (星枢)** will be documented in this file.

## [2.1.1] - 2026-12-24

### Added & Changed
- **Maven Central SDK `1.1.1` Release**:
  - Published `cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.1` to Maven Central (Deployment ID: `22e10820-b553-482d-b008-b426f2e84069`) including all 10 deep-audit stability, security, and correctness fixes below.
  - Updated Maven parent coordinates to `cn.duowanglian:xingshu-registry-parent:2.1.1`.

### Fixed (10 Full-Stack Audit Fixes)
- **Server (`server/`)**:
  - `RegistryConfigStore`: Re-seal encrypted config on delete into history, remove orphan gray rows on delete, shallow-copy L1 cache items, invalidate L1 on gray publish/stop, switch to atomic `ON CONFLICT DO UPDATE`, and bound in-memory history (`CopyOnWriteArrayList`, cap 200).
  - `RegistryAuthWebFilter`: Constant-time token comparison via `MessageDigest.isEqual` and safe JSON fallback escaping.
  - `RegistryInstanceStore`: Clean stale `sessionIndex` references/empty sets and use immutable replacement in `updateGovernance`.
- **Starter SDK (`starter/`)**:
  - `DwlConfigPropertySourceParser`: Removed bare `"content"` key collision for `html`/`text` configs (kept `dwl.registry.raw.<dataId>`) and indexed TOML `[[array-of-tables]]`.
  - `DwlTrafficGovernanceEngine`: Precompiled `CompiledRouteRule` sorted by `priority` and added `hasRouteRules()`.
  - `DwlLaneServletFilter`: Invokes `governanceEngine` when no explicit lane header is present.
  - `DwlTraceEdgeReporter`: Bounded trace edge aggregation (`MAX_BUCKETS = 2048`).
  - `DwlRegistryHttpClient`: Log `WARN` and stop retrying on HTTP `401`/`403`.
- **Console & Docs (`console/`, `docs/`)**:
  - `OverviewTab.vue`: Protect `dev` namespace from accidental deletion, clamp `nsBarWidths` sum to ≤100%, and bind dialog to reactive `selectedNodeId` computed state.
  - Synced live protocol headers and gRPC method names (`X-Registry-Token`, `x-registry-token`, `/dwl.registry.v1.RegistryStreamService/Connect`, `X-Xingshu-Caller`) across `SdkGuideDrawer.vue` and docs.

## [2.1.0] - 2026-12-24

### Added
- **Maven Central Official Release (`starter/` SDK `1.1.0`)**:
  - Published standalone zero-internal-dependency starter to **Maven Central**: `cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.0` (with `-sources.jar`, `-javadoc.jar`, `spring-configuration-metadata.json`, and PGP signatures).
  - Added standalone `starter/pom-central.xml` and Apache 2.0 `starter/LICENSE`.
- **8-Format Config Support End-to-End (`server/`, `starter/`, `console/`)**:
  - Added unified `DwlConfigPropertySourceParser` supporting `yaml`, `properties`, `json`, `xml` (XXE-disabled DOM), `toml`, `ini`, `html`, and `text` across both startup `ConfigDataLoader` and live gRPC hot-refresh.
  - Integrated **CodeMirror 6** syntax-highlighted editor (`ConfigCodeEditor.vue`) with pre-publish lint validation and clickable `L<n>` jump-to-line diagnostics.
- **Streamlined 6-Menu Console Redesign (`console/`)**:
  - Redesigned `OverviewTab.vue` with SVG health ring gauge, control-plane telemetry chips, 4 Bento KPI cards with live mini-charts, cluster node heap/gRPC stream meters, recent audit timeline, namespace distribution bars, and engine specs.
  - Added interactive **`SdkGuideDrawer.vue`** in the top bar with live parameter substitution and one-click copy snippets.
  - Enhanced `ServicesTab.vue` with inline health progress bars and unified `ServiceContextDrawer.vue` (instances, linked configs, lane routing, trace edges & flags).
- **Complete Integration Manual**:
  - Added 11-chapter `docs/10-integration-manual.md` covering Maven Central quickstart, full 24-property reference, Gateway 5 note, 8 formats, OpenFeature, lane propagation, Python/curl/gRPC multi-language examples, Nacos migration table, and production troubleshooting.

### Changed
- Streamlined control plane back to **6 core production planes** (removed unused experimental Envoy xDS, PQC-SPIFFE CA, Self-MCP, Chaos Drill, and Vault modules) and updated `sql/004_v2_hub_planes.sql` + added idempotent `sql/013_slim_cleanup.sql`.
- Sanitized open-source console (`VITE_TRUSTED_PARENT_ORIGINS` and `VITE_SSO_PORTAL_URL` env config).
- Updated Maven parent coordinates to `cn.duowanglian:xingshu-registry-parent:2.1.0`.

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
  - Added `AiMeshTab.vue`, `GovernanceHubTab.vue`, `TopologyRadarTab.vue`, and `ConfigsTab.vue` gray release & watcher MD5 consistency modals.
  - Added production Helm Chart (`deploy/helm/xingshu-registry/`), Grafana observability dashboard (`deploy/observability/grafana-dashboard.json`), multi-arch GHCR Release workflow (`.github/workflows/release.yml`), Issue/PR templates, and `docs/09-nextgen-hub-v2.md`.

## [1.0.0] - 2026-12-22

### Added
- **High-Concurrency Memory Engine & gRPC Bidi Stream (`server/`)**: Lock-free service snapshot reads, `180ms` push coalescing, `30%` fail-open empty-push protection, and native HTTP/2 gRPC server (`:9009`).
- **Dynamic Multi-Node HA & Anti-Split-Brain**: Adaptive `AUTO / STANDALONE / CLUSTER` modes with Redis Stream owner-verified sync and `20s` anti-entropy reconciliation.
- **Post-Quantum Security & Config Center**: NIST FIPS 203 `ML-KEM-768` + FIPS 204 `ML-DSA-65` + `AES-256-GCM` tunnel, `enc:pqc1:` config encryption, RBAC, WAF shield, and federated SSO.
- **Unified Frontend Registry, Starter SDK, Vue 3 Console & Deployment Templates**.
