# Changelog

All notable changes to **XingShu Registry (星枢)** will be documented in this file.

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
