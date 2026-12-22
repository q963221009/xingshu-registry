# Contributing to XingShu Registry

Thank you for your interest in contributing to **XingShu Registry (星枢)**!

## Development Prerequisites

- **JDK 21+** (Temurin JDK 25 LTS recommended; bytecode target is Java 21)
- **Maven 3.9+**
- **Node.js 20+** (for `console/`)
- Optional: PostgreSQL 16+ & Redis 7+ (or run via `deploy/docker-compose/docker-compose.yml`)

## Local Verification Before Submitting a PR

1. Run all Java unit & integration tests:
   ```bash
   mvn test
   ```
2. Verify the console builds cleanly:
   ```bash
   cd console
   npm ci
   npm run build
   ```
3. Ensure zero hardcoded secrets, private IPs, or personal paths exist in your diff.

## Commit Message Convention

We follow [Conventional Commits](https://www.conventionalcommits.org/):

```text
<type>(<scope>): <concise description>
```

Allowed types: `feat`, `fix`, `docs`, `refactor`, `perf`, `test`, `build`, `ci`, `chore`.

Examples:
- `feat(grpc): add service metadata watch filter`
- `fix(cluster): prevent stale owner eviction during rolling restart`
- `docs(sdk): add Spring Cloud Gateway integration notes`

## Pull Request Process

1. Fork the repository and create a feature branch from `main`.
2. Add or update unit tests covering your changes.
3. Update relevant documentation in `docs/` if public APIs, configs, or architecture changed.
4. Open a Pull Request describing the motivation, changes, and verification results.
