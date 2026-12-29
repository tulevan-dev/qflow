# Refactor cấu trúc package Gateway: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Gateway có chuẩn package, tên và chiều phụ thuộc rõ ràng, được `ArchitectureTest` kiểm tự động như Identity, trước khi T11–T14 thêm nhiều file mới.

**Architecture:** Giữ cấu trúc nhẹ ở biên, không áp dụng 4 tầng. Chuẩn hóa sáu package `routing/`, `filter/`, `security/`, `error/`, `observability/`, `config/`. Chỉ di chuyển một lớp và đổi tên hai lớp, không đổi hành vi.

**Tech Stack:** Java 21, Spring Boot 4.1.2, Spring Cloud Gateway WebFlux, ArchUnit 1.5.1 (phiên bản đã có ở parent POM), Spotless.

**Spec:** [Chuẩn cấu trúc service Java](../../architecture/java-service-structure.md) · [ADR-023](../../decisions/ADR-023-java-service-structure.md) · mẫu [ArchitectureTest của Identity](../../../services/identity/src/test/java/com/qflow/identity/ArchitectureTest.java)

## Đối chiếu với đợt refactor Identity (PR 17)

| Identity đã làm | Gateway |
|---|---|
| Viết chuẩn, ADR và skill trước | Bổ sung mục Gateway vào chuẩn, ADR và skill (Task 1) |
| Thêm ArchUnit và `ArchitectureTest` | Có, bộ quy tắc riêng cho biên (Task 2) |
| Chia `application/`, `domain/` thành subpackage | **Không áp dụng**: Gateway không có domain, use case hay database |
| Chia `api/` theo feature | **Không áp dụng**: Gateway không có controller |
| Đổi tên theo quy ước | Hai lớp (Task 2) |
| Tách PR `refactor(...)` riêng, không đổi hành vi | Có |
| Cập nhật tài liệu nhắc tên cũ | Có, gồm cả plan T11 (Task 1 và 3) |

## Quyết định

### Di chuyển và đổi tên

| Hiện tại | Sau refactor | Lý do |
|---|---|---|
| `routing/UpstreamErrorFilter` | `filter/UpstreamErrorFilter` | Là `GlobalFilter`. T12 sẽ đặt các filter khác ở `filter/`, không để filter nằm hai nơi |
| `error/GatewayProblemHandler` | `error/GatewayExceptionHandler` | Theo `<Service>ExceptionHandler`, giống Identity và Hello |
| `observability/CorrelationFilter` | `observability/GatewayCorrelationFilter` | Giống `IdentityCorrelationFilter`, `HelloCorrelationFilter` |

Giữ nguyên: `GatewayApplication`, `RequestCorrelation`, `JwksCache`, `JwksSource` và mọi lớp test hiện có.

### Chuẩn package của Gateway

| Package | Chứa | Được phụ thuộc vào package Gateway khác |
|---|---|---|
| `routing/` | Route hoặc predicate viết bằng Java. Route hiện ở YAML nên chưa có lớp main; test route đặt ở đây | Mọi package |
| `filter/` | `GlobalFilter`, `GatewayFilter`, `WebFilter` sửa request/response. Tên `*Filter` | `security`, `observability`, `config` |
| `security/` | Lấy khóa và verify token | `observability`, `config` |
| `error/` | Dựng Problem Details. Handler tên `Gateway*Handler` | `security`, `observability` |
| `observability/` | Correlation ID, log request. `WebFilter` tên `Gateway*Filter` | Không |
| `config/` | `*Config`, `*Properties` | Mọi package |

`config` và `security` được phụ thuộc hai chiều, như Identity: `JwtVerifier` đọc `JwtProperties`, `JwtConfig` tạo `JwtVerifier`. Filter báo lỗi bằng `Mono.error(...)`, không gọi thẳng `error/`.

### Không làm

- Không tách nhỏ `UpstreamErrorFilter` hay `GatewayExceptionHandler`: đó là thay đổi thiết kế, không phải cấu trúc.
- Không tạo thư mục rỗng, không thêm `application/`, `domain/`, `infrastructure/`.

### Đã đo trên bản sao ngày 2026-12-29

| Bản | Kết quả |
|---|---|
| `develop`, chỉ thêm `ArchitectureTest` | 9 test, 4 đỏ đúng như Task 2 Step 3 |
| `develop` sau refactor | `spotless:check verify` của Gateway pass, 24 test |
| `phase01/feature/gateway-jwt` sau refactor | Pass, 36 test |

## Global Constraints

- Không đổi hành vi, hợp đồng HTTP, thứ tự filter hay cấu hình. Không sửa khẳng định nào trong test có sẵn.
- Nhánh `phase01/refactor/gateway-package-structure`, tạo từ `origin/develop`, PR riêng vào `develop`. Không gộp với T11.
- Dùng `git mv` để giữ lịch sử file.
- Chạy lệnh từ root bằng PowerShell. Test của Gateway không cần Docker; `verify` toàn repo thì cần.

## Review Focus

1. Lỗi 404, 502, 503, 504 vẫn là Problem Details sau khi đổi tên handler: `GatewayProblemDetailsTests` phải pass mà không sửa.
2. `UpstreamErrorFilter` vẫn được component scan sau khi chuyển package: các ca chuẩn hóa lỗi upstream trong cùng lớp test đó.
3. `GatewayCorrelationFilter` vẫn chạy đầu tiên: giữ `@Order(Ordered.HIGHEST_PRECEDENCE)`; các ca correlation trong cùng lớp test đó.
4. Quy tắc không chặn nhầm code T11: Task 3 chạy lại `ArchitectureTest` trên nhánh có `security/`.
5. Tên logger đổi theo tên lớp. Repo không có cấu hình nào lọc theo tên cũ; nếu mày có bộ lọc log bên ngoài thì phải sửa.

---

### Task 1: Chuẩn, ADR và skill

**Files:**
- Modify: `docs/architecture/java-service-structure.md`, `docs/decisions/ADR-023-java-service-structure.md`
- Modify: `docs/diagrams/phase-1-identity-gateway/04-implementation-tasks.md:279`
- Modify: `.agents/skills/qflow-service-structure/SKILL.md`, bản sao trong `.claude/skills/`

- [ ] **Step 1: Tạo nhánh.** File plan này chưa commit nên đi theo sang nhánh mới

```powershell
git fetch origin
git switch --no-track -c phase01/refactor/gateway-package-structure origin/develop
```

- [ ] **Step 2: Sửa `java-service-structure.md`**

- Dòng 7: ghi đủ sáu package và trỏ tới mục 7.
- Thêm "## 7. Cấu trúc Gateway": chép bảng "Chuẩn package của Gateway" và đoạn giải thích ngay dưới bảng.
- Mục 2, đoạn "Kiểm tra tự động": thêm rằng Gateway có `ArchitectureTest` riêng theo mục 7.
- Bảng mục 6: thêm dòng `gateway` | Đã áp dụng mục 7, kiểm bằng `ArchitectureTest`.

- [ ] **Step 3: Sửa ADR-023**, phần Consequences, thêm: "Gateway giữ cấu trúc nhẹ ở biên với bộ quy tắc ArchUnit riêng vì không có domain và database."

- [ ] **Step 4: Sửa dòng 279 của `04-implementation-tasks.md`** thành: `services/gateway: security/{JwksCache,JwksClient,JwtVerifier}, config/{JwtConfig,SecurityConfig}, error/GatewaySecurityErrorHandler`

- [ ] **Step 5: Sửa bước 1 của skill** trong `.agents/skills/`: danh sách package Gateway thêm `security/`, trỏ tới mục 7 của chuẩn. Đồng bộ bản sao:

```powershell
python tools/skills/sync_skills.py
```

Máy này hiện không có Python thật, chỉ có alias của Microsoft Store. Nếu chưa cài thì chép tay, CI vẫn kiểm bằng `--check`:

```powershell
Copy-Item .agents/skills/qflow-service-structure/SKILL.md .claude/skills/qflow-service-structure/SKILL.md
```

- [ ] **Step 6: Kiểm tra**

Run: `git diff --no-index --stat .agents/skills/qflow-service-structure .claude/skills/qflow-service-structure`
Expected: không có output.

- [ ] **Step 7: Commit**

```powershell
git add docs .agents/skills/qflow-service-structure .claude/skills/qflow-service-structure
git commit -m "docs(architecture): define gateway package structure"
```

---

### Task 2: `ArchitectureTest`, di chuyển và đổi tên

**Files** (gốc `services/gateway/`):
- Modify: `pom.xml`, `src/main/resources/application.yaml:18` (comment)
- Create: `src/test/java/com/qflow/gateway/ArchitectureTest.java`
- Move: ba lớp trong bảng "Di chuyển và đổi tên"

**Interfaces — Produces:** `com.qflow.gateway.filter.UpstreamErrorFilter`, `com.qflow.gateway.error.GatewayExceptionHandler`, `com.qflow.gateway.observability.GatewayCorrelationFilter`. Constructor và method giữ nguyên.

- [ ] **Step 1: Thêm `com.tngtech.archunit:archunit`, scope `test`**, vào **cuối** `<dependencies>`, sau `reactor-test`. Không ghi version. Đặt ở cuối để không đụng dependency mà T11 thêm

- [ ] **Step 2: Viết `ArchitectureTest`** theo mẫu Identity: lớp package-private, `ClassFileImporter` bỏ qua test, mỗi package một hằng `ROOT + ".<package>.."`

| Test | Khẳng định |
|---|---|
| `classesResideInStandardPackages` | Lớp top-level, trừ `GatewayApplication`, nằm trong sáu package |
| `observabilityDependsOnNoOtherGatewayPackage` | `observability` không phụ thuộc năm package còn lại |
| `securityDoesNotDependOnRequestHandling` | `security` không phụ thuộc `routing`, `filter`, `error` |
| `filtersSignalErrorsInsteadOfRenderingThem` | `filter` không phụ thuộc `routing`, `error` |
| `errorDoesNotDependOnRoutingFiltersOrConfig` | `error` không phụ thuộc `routing`, `filter`, `config` |
| `filtersFollowPackageAndNaming` | `GlobalFilter` hoặc `GatewayFilter` nằm trong `filter`; `WebFilter` nằm trong `filter` hoặc `observability`; tất cả có đuôi `Filter` |
| `exceptionHandlersResideInErrorAndCarryServiceName` | Lớp cài `ErrorWebExceptionHandler` nằm trong `error`, tên khớp `.*\.Gateway[^.]*ExceptionHandler` |
| `observabilityFiltersCarryServiceName` | `WebFilter` trong `observability` bắt đầu bằng `Gateway` |
| `configurationClassesResideInConfigAndFollowNaming` | `@Configuration` ở `config`, đuôi `Config`; `@ConfigurationProperties` ở `config`, đuôi `Properties` |

Thêm `.allowEmptyShould(true)` **chỉ** cho quy tắc `security` và hai quy tắc `config`. Nhánh này chưa có lớp nào ở đó, mà ArchUnit mặc định báo đỏ khi quy tắc không khớp lớp nào.

- [ ] **Step 3: Chạy, xác nhận đỏ**

Run: `.\mvnw.cmd -B -pl services/gateway test "-Dtest=ArchitectureTest"`
Expected: 9 test, 4 đỏ: `filtersFollowPackageAndNaming`, `filtersSignalErrorsInsteadOfRenderingThem` (`filter/` chưa có lớp), `exceptionHandlersResideInErrorAndCarryServiceName`, `observabilityFiltersCarryServiceName`.

- [ ] **Step 4: Di chuyển và đổi tên**

```powershell
$g = "services/gateway/src/main/java/com/qflow/gateway"
New-Item -ItemType Directory -Force "$g/filter" | Out-Null
git mv "$g/routing/UpstreamErrorFilter.java" "$g/filter/UpstreamErrorFilter.java"
git mv "$g/error/GatewayProblemHandler.java" "$g/error/GatewayExceptionHandler.java"
git mv "$g/observability/CorrelationFilter.java" "$g/observability/GatewayCorrelationFilter.java"
```

Sửa dòng `package` của `UpstreamErrorFilter`; tên lớp, constructor và `LoggerFactory.getLogger(...)` trong hai lớp đổi tên; comment ở `application.yaml:18`. Không sửa gì khác.

- [ ] **Step 5: Kiểm không còn tên cũ**

Run: `git grep -nwE "GatewayProblemHandler|CorrelationFilter|com\.qflow\.gateway\.routing" -- services/gateway`
Expected: không có output.

- [ ] **Step 6: Chạy toàn bộ kiểm tra của Gateway**

Run: `.\mvnw.cmd -B -pl services/gateway spotless:check verify`
Expected: `BUILD SUCCESS`, 24 test pass. Nếu Spotless báo lỗi, chạy `spotless:apply` rồi chạy lại.

- [ ] **Step 7: Xem diff chỉ có đổi tên**

Run: `git diff HEAD -M --stat -- services/gateway/src/main`
Expected: ba dòng rename và `application.yaml`, mỗi file chỉ vài dòng đổi.

- [ ] **Step 8: Commit**

```powershell
git add services/gateway
git commit -m "refactor(gateway): align packages and names, enforce with ArchUnit"
```

- [ ] **Step 9: Kiểm chứng như CI, commit plan, mở PR vào `develop`**

Run: `.\mvnw.cmd -B spotless:check verify`
Expected: `BUILD SUCCESS` cho mọi module. Cần Docker đang chạy.

```powershell
git add docs/superpowers/plans/2026-12-29-gateway-package-structure.md
git commit -m "docs(gateway): add package structure refactor plan"
```

---

### Task 3: Đưa refactor vào nhánh T11

Làm sau khi PR được merge vào `develop`, trước Task 2 của plan T11.

**Files:**
- Modify: `docs/superpowers/plans/2026-12-28-p1-t11-gateway-jwt.md`

- [ ] **Step 1: Merge `develop`.** Dùng merge, không rebase, vì nhánh đã push

```powershell
git switch phase01/feature/gateway-jwt
git fetch origin
git merge origin/develop
```

Expected: không conflict. T11 mới thêm dependency ở vị trí khác trong POM và các file `security/`.

- [ ] **Step 2: Sửa plan T11**

| Chỗ | Sửa |
|---|---|
| Mọi `GatewayProblemHandler` | `GatewayExceptionHandler` |
| Mọi `SecurityProblemHandler` | `GatewaySecurityErrorHandler`, theo `IdentitySecurityErrorHandler` |
| Bảng "Tài liệu chưa nói", dòng "Vị trí code" | `security/` đã có trong chuẩn, mục 7 |
| Task 3: Files, dòng cuối Step 4, `git add` ở Step 6 | Bỏ phần sửa `java-service-structure.md` |

`routing/IdentityRoutingTests.java` giữ nguyên vị trí.

- [ ] **Step 3: Kiểm tra**

Run: `git grep -nE "GatewayProblemHandler|SecurityProblemHandler" -- docs/superpowers/plans/2026-12-28-p1-t11-gateway-jwt.md`
Expected: không có output.

Run: `.\mvnw.cmd -B -pl services/gateway spotless:check verify`
Expected: `BUILD SUCCESS`, 36 test pass.

- [ ] **Step 4: Commit**

```powershell
git add docs/superpowers/plans/2026-12-28-p1-t11-gateway-jwt.md
git commit -m "docs(gateway): align P1-T11 plan with package structure"
```

## Tiêu chí hoàn thành

| Tiêu chí | Bằng chứng |
|---|---|
| Hành vi không đổi | `GatewayProblemDetailsTests` pass, không sửa |
| Cấu trúc được kiểm tự động | `ArchitectureTest` đỏ trước, xanh sau (Task 2) |
| Chuẩn, ADR và skill khớp nhau | Task 1; bước kiểm skill trong CI |
| T11 làm tiếp được | Task 3, 36 test pass |
