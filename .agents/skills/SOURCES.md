# Nguồn skill vendored

Thư mục này là nguồn chuẩn cho mọi skill của repo. `.claude/skills/` là bản sao cho Claude Code, tạo bằng `python tools/skills/sync_skills.py`. Đừng sửa trực tiếp bản sao.

Skill `qflow-*` do dự án viết. Các skill còn lại được chép nguyên văn từ các bộ dưới đây. Mỗi skill vendored có file `LICENSE` của bộ gốc.

Danh sách chọn theo roadmap Phase 0–12 trong [S16](../../docs/diagrams/16-roadmap/S16-roadmap-overview.md) và stack trong [S14](../../docs/diagrams/14-tech-stack/S14-technology-stack.md).

## Superpowers v7.0.2

- Nguồn: [obra/superpowers@v7.0.2](https://github.com/obra/superpowers/tree/22f0b463e7a5e579904dd6211a520321035526f7/skills) (`skills/`), giấy phép MIT.
- Skill: `brainstorming`, `diagnosing-superpowers`, `dispatching-parallel-agents`, `executing-plans`, `finishing-a-development-branch`, `receiving-code-review`, `requesting-code-review`, `subagent-driven-development`, `systematic-debugging`, `test-driven-development`, `using-git-worktrees`, `using-superpowers`, `verification-before-completion`, `writing-plans`, `writing-skills`.

## Spring Boot 4 skills

- Nguồn: [rrezartprebreza/spring-boot-skills@b90c3db](https://github.com/rrezartprebreza/spring-boot-skills/tree/b90c3dbd9699c0d0bfb81660c857ef58262168e6/skills/spring-boot-4) (`skills/spring-boot-4/`), giấy phép MIT.
- Skill theo phase:
  - Phase 1 (Identity, Gateway): `spring-security-jwt`, `oauth2-resource-server`, `spring-security-review`, `spring-cloud-gateway`, `webflux-reactive-patterns`, `problem-details-rfc9457`, `openapi-first`, `rest-api-conventions`, `api-versioning`, `configuration-properties`, `null-safety`.
  - Phase 2, 4 (Catalog, Inventory): `domain-driven-design`, `hexagonal-architecture`, `transactional-patterns`, `scheduled-tasks`.
  - Phase 5 (Order, saga): `http-interface-clients`, `idempotency-patterns`, `resilience-retry`, `async-execution`.
  - Phase 6, 7 (Kafka, outbox, audit): `event-driven-messaging`, `security-audit-logging`.
  - Phase 8 (Waiting room, rate limit): `spring-data-redis`.
  - Phase 9, 10 (Observability, debugging): `production-observability`, `jvm-diagnostics`, `spring-incident-response`.
  - Phase 11 (Deploy): `container-native-deployment`, `java-supply-chain-security`.
  - Dùng chung: `multi-module-maven`, `spring-boot-scaffolding`, `spring-boot-verification`, `testing-pyramid`.
- Không lấy: `spring-data-jpa`, `flyway-migrations`, `layered-architecture`, `spring-modulith`, `spring-boot-migration`, `hateoas`, `multi-tenancy`, `spring-batch`, `spring-ai-*`, `mcp-server`, `ai-observability`, `agent-qa-browser-regression`. Lý do: trái với quy ước QFlow (JDBC, `qflow-flyway`, microservices) hoặc ngoài roadmap.

## Agent Skills (Addy Osmani)

- Nguồn: [addyosmani/agent-skills@57d90c8](https://github.com/addyosmani/agent-skills/tree/57d90c8b288b6d87787e6451f24af6e095ef4488/skills), giấy phép MIT.
- Skill: `observability-and-instrumentation` (Phase 9), `performance-optimization` (Phase 10), `ci-cd-and-automation` (Phase 11), `frontend-ui-engineering` (Phase 3).

## ECC

- Nguồn: [affaan-m/ECC@4adeee6](https://github.com/affaan-m/ECC/tree/4adeee6732a12d1540f49a4d50a38ce8c97f9a53/skills), giấy phép MIT.
- Skill: `java-coding-standards`, `postgres-patterns`.
- Đã bỏ `springboot-patterns` và `springboot-tdd`: viết cho Spring Boot 3 (`@MockBean`, JPA). Bộ Spring Boot 4 ở trên thay thế.

## Cập nhật một bộ

1. Tải bản mới của bộ gốc vào một thư mục tạm, đọc phần thay đổi.
2. Thay thư mục skill tương ứng ở đây, giữ file `LICENSE`.
3. Cập nhật phiên bản và commit trong file này.
4. Chạy `python tools/skills/sync_skills.py`, rồi `python tools/skills/sync_skills.py --check`.
