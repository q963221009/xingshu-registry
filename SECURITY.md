# Security Policy

## Post-Quantum & Defense-in-Depth Architecture

XingShu Registry is built with a defense-in-depth security model:

1. **Control-Plane Post-Quantum Tunnel (`pqc-v1`)**: NIST FIPS 203 `ML-KEM-768` key encapsulation + NIST FIPS 204 `ML-DSA-65` server key endorsement + `HKDF-SHA3-256` + `AES-256-GCM` with 12-byte one-time nonce anti-replay. Production deployments are strongly recommended to set `DWL_REGISTRY_PQC_MODE=STRICT_PQC_ONLY`.
2. **Encrypted Configuration Storage (`enc:pqc1:`)**: Sensitive configurations are encrypted at rest with ML-KEM-768 + AES-256-GCM bound to `(namespaceId, groupName, dataId)` AAD.
3. **Network Surface Separation**: Console Nginx explicitly blocks `/v1/data/**` and `/v1/integration/**` with `HTTP 403`. Data-plane HTTP (`X-Registry-Token`) and gRPC (`x-registry-token`) must only be exposed inside private/VPC networks.
4. **Built-in Auth & Hardening**: PBKDF2-HMAC-SHA256 (120,000 iterations), 5-attempt brute-force lockout, forced password change on initial login, Redis-backed instant token revocation, RBAC with namespace scoping, SSRF metadata blocking, and WAF filtering.

## Production Deployment Checklist

- Always inject `DWL_REGISTRY_ADMIN_PASSWORD`, `DWL_REGISTRY_ADMIN_SECRET` (≥ 32 random bytes, identical across all cluster nodes), and `DWL_REGISTRY_CLIENT_TOKEN` via Kubernetes Secrets or a secret manager — **never commit credentials to Git**.
- Enable TLS (`HTTPS`) at Ingress / Reverse Proxy in front of the console.
- Restrict `Content-Security-Policy: frame-ancestors` in `console/nginx.conf` to `'self'` plus explicitly trusted origins only.

## Reporting a Vulnerability

If you discover a security vulnerability, **please do not open a public GitHub issue**. Instead, report it privately via **GitHub Security Advisories** ("Security" → "Report a vulnerability") with reproduction steps and impact assessment. We will acknowledge receipt within 48 hours and coordinate a fix before public disclosure.
