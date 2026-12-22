# Quyết định kiến trúc

- [ADR-001 — Microservices từ đầu, nhưng walking skeleton](ADR-001-microservices-walking-skeleton.md)
- [ADR-002 — Database-per-service, cấm cross-DB access](ADR-002-database-per-service.md)
- [ADR-003 — PostgreSQL là source of truth của inventory](ADR-003-postgres-inventory-source-of-truth.md)
- [ADR-004 — Orchestrated saga cho checkout, choreography cho side effects](ADR-004-checkout-saga.md)
- [ADR-005 — Transactional Outbox + idempotent Inbox, không dual-write](ADR-005-transactional-outbox.md)
- [ADR-023 — Cấu trúc service Java và tách domain model khỏi persistence entity](ADR-023-java-service-structure.md)

## Phase 1 — Identity và Gateway

- [ADR-011 — Refresh token rotation và phát hiện reuse](ADR-011-refresh-token-rotation.md)
- [ADR-013 — Hash và giới hạn mật khẩu](ADR-013-password-hashing.md)
- [ADR-014 — Thời hạn access token](ADR-014-access-token-lifetime.md)
- [ADR-015 — Thời hạn refresh token và phiên](ADR-015-refresh-token-lifetime.md)
- [ADR-016 — Phạm vi refresh cookie và chống CSRF](ADR-016-refresh-cookie.md)
- [ADR-017 — Cấp role ORGANIZER khi duyệt hồ sơ](ADR-017-organizer-role.md)
- [ADR-018 — Khóa tạm theo tài khoản trong PostgreSQL](ADR-018-login-attempts.md)
- [ADR-019 — JWKS, xác minh JWT và xoay khóa](ADR-019-jwks.md)
- [ADR-020 — Phản hồi khi email đã đăng ký](ADR-020-registration-conflict.md)
- [ADR-021 — Khởi tạo ADMIN đầu tiên](ADR-021-admin-bootstrap.md)
- [ADR-022 — Phạm vi xác minh email và khôi phục tài khoản](ADR-022-account-recovery-scope.md)
