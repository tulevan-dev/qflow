# P1-T11 — Gateway verify JWT bằng JWKS, route công khai/bảo vệ, role thô: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Gateway từ chối request không có access JWT hợp lệ trước khi gọi service, chặn người không phải ADMIN khỏi `/api/v1/admin/**`, và mở đường tới Identity cho 13 endpoint của Phase 1.

**Architecture:** Hai `SecurityWebFilterChain`: chain công khai bỏ qua header `Authorization`, chain còn lại bắt buộc Bearer JWT. Khóa công khai lấy từ JWKS của Identity qua `JwksCache`: cache 5 phút, gộp các lần tải đồng thời, giới hạn tải lại khi gặp `kid` lạ. Mọi lỗi 401, 403, 400, 503 đi qua `GatewayProblemHandler` có sẵn.

**Tech Stack:** Java 21, Spring Boot 4.1.2, Spring Cloud Gateway 5.0.4 (WebFlux), Spring Security 7.1.2, Nimbus JOSE 10.9.1, Reactor Netty, JUnit 6, `StepVerifier`, `WebTestClient`, Bruno CLI 4.4.

**Spec:**
- [T11 trong 04-implementation-tasks](../../diagrams/phase-1-identity-gateway/04-implementation-tasks.md)
- [PH1-D2, PH1-D3](../../diagrams/phase-1-identity-gateway/01-scope-architecture.md) · [Bảng endpoint 12.1, lỗi 12.3, timeout 12.4](../../diagrams/phase-1-identity-gateway/03-data-api.md)
- [Thiết kế P1-T01](../../diagrams/phase-1-identity-gateway/07-t01-design.md): ràng buộc T05 và T11
- [ADR-014](../../decisions/ADR-014-access-token-lifetime.md) · [ADR-019](../../decisions/ADR-019-jwks.md)
- UT-11, IT-10, IT-11, SEC-01…08, NEG-05, NEG-12 trong [05-testing](../../diagrams/phase-1-identity-gateway/05-testing.md)
- `InvalidBearer`, `Forbidden`, `UpstreamUnavailable`, `GatewayTimeout` trong [OpenAPI Phase 1](../../api/openapi-phase1.yaml)

**Nhánh:** `phase01/feature/gateway-jwt`, tạo từ `develop` **sau khi** PR T10 được merge. Code không phụ thuộc T10, nhưng Task 5 sửa cùng tài liệu và chạy bộ Bruno 71 request của T10.

## Quyết định của plan

### Lấy từ tài liệu

| Vấn đề | Chọn | Nguồn |
|---|---|---|
| Route công khai | `register`, `login`, `refresh`, `logout`, JWKS | Mục 12.1 |
| Còn lại | Cần JWT, **kể cả `/hello`** | Mục 12.1, PH1-D2 |
| Role thô | Chỉ `/api/v1/admin/**` cần `ADMIN`. `ATTENDEE` cho nộp hồ sơ do Identity kiểm | T11, mục 12.1 |
| Verify | Ép RS256; `iss`, `aud`, `sub`, `exp`; khóa theo `kid`; clock skew 30 giây | ADR-014, ADR-019 |
| Cache JWKS | 5 phút | ADR-019 |
| Timeout tới Identity | Kết nối 1 giây, phản hồi 3 giây, cấu hình được | Thiết kế T01 |
| Retry | Không | Thiết kế T01 |

### Tài liệu chưa nói, plan chọn

| Vấn đề | Chọn | Lý do |
|---|---|---|
| Nguồn khóa | Tự viết `JwksCache`, cắm vào `NimbusReactiveJwtDecoder.withJwkSource` | `withJwkSetUri` không có TTL cấu hình được và không giới hạn tải lại theo `kid` lạ. `JWKSourceBuilder` của Nimbus có đủ nhưng gọi HTTP kiểu blocking, không hợp với event loop của Gateway. |
| Giới hạn tải lại do `kid` lạ | Tối đa một lần mỗi 30 giây, tính từ lần tải gần nhất | Quy trình xoay khóa công bố khóa mới trước ít nhất một TTL, nên `kid` hợp lệ gần như luôn có sẵn trong cache. |
| Cache hết hạn và Identity không trả JWKS | **503** `service-unavailable`, không dùng khóa quá hạn | ADR-019 không cho request qua khi không có khóa. Trả 401 sẽ khiến client tưởng phiên hỏng và đăng xuất. |
| `kid` lạ, tải lại thất bại, cache còn hạn | 401 `invalid-token` | Cache còn hạn là câu trả lời có thẩm quyền; `kid` giả không được biến thành 503. |
| `alg` khác RS256 hoặc thiếu `kid` | 401, **không** gọi JWKS | Spring gọi nguồn khóa trước khi kiểm `alg`, nên nguồn khóa phải tự kiểm. |
| Bearer hỏng trên route công khai | Bỏ qua, chuyển tiếp bình thường | Client gửi kèm token hết hạn vẫn phải refresh được. Giống Identity (T09). |
| Đường dẫn không khai báo | Không token → **401**; có token → 404 | Chặn mặc định, giống Identity. Đổi hành vi 404 hiện tại của Gateway. |
| Sai method trên route công khai | Chuyển tới Identity, nhận 405 | Matcher chỉ theo path (NEG-12). |
| Đường dẫn bất thường (`//`, `;`, `%2F`, `..`) | 400 Problem Details | Firewall của Spring Security chặn sẵn nhưng trả body rỗng. |
| Route công khai của chính Gateway | `/actuator/health/**`, Swagger UI, `/openapi-phase0.yaml` | Health check của Compose và Swagger đang dùng. |
| Vị trí code | Package mới `security/`, bổ sung vào chuẩn cấu trúc | Năm package hiện có không chỗ nào hợp với cache khóa và verifier. |
| Quy tắc verify trùng với Identity | Viết lại ở Gateway | Service không chia sẻ code; `libs/common-web` chỉ dành cho error model và correlation. Bộ Bruno chạy qua cả hai cổng sẽ bắt sai lệch. |

### Đã đo trên bản thử

Bản thử của Gateway chạy trước Identity thật ngày 2026-12-28:

- 66/71 request Bruno của Identity pass qua Gateway. 5 ca trượt chỉ vì bản thử trả `type` là `unauthorized`; Task 3 sửa đúng điểm này.
- Header bảo mật do Identity trả về không bị nhân đôi khi đi qua Gateway.
- Khi upstream ngắt kết nối giữa chừng, `POST` chỉ được gửi **một** lần. Không cần tắt retry của Reactor Netty, nhưng Task 4 có test giữ hành vi này.
- `Authorization` dài 20 KB nhận 431 từ Netty, không phải 500.

### Rủi ro chấp nhận

- **`refresh` và `logout` đi qua Gateway trước khi có kiểm CSRF (T14).** Cookie `SameSite=Strict` là lớp chặn duy nhất trong lúc đó.
- **`login` và `register` chưa có rate limit theo IP (T13).** Khóa tạm theo tài khoản vẫn hoạt động. Không triển khai Gateway ra ngoài máy local trước khi xong T13 và T14.
- **Preflight CORS nhận 401** cho đến T14, nên trình duyệt khác origin chưa gọi được.
- **`X-User-Id` do client gửi vẫn đi tới service** cho đến T12. Chưa service nào đọc header này.

## Global Constraints

- Không blocking trong đường xử lý request. `synchronized` trong `JwksCache` chỉ bao thao tác bộ nhớ, không bao I/O.
- Không log access token, `kid` do client gửi, hay nội dung JWKS.
- Lỗi là `application/problem+json`, có `X-Correlation-Id` khớp `correlationId`, `type` bắt đầu bằng `https://qflow.local/problems/`.
- `detail` và challenge của 401 giống Identity:

| Trường hợp | `type` | `detail` | `WWW-Authenticate` |
|---|---|---|---|
| Không có Bearer | `invalid-token` | `Access token is missing or invalid.` | `Bearer` |
| Bearer hỏng, sai chữ ký, `alg`, `iss`, `aud`, `kid` | `invalid-token` | `Access token is missing or invalid.` | `Bearer error="invalid_token"` |
| Hết hạn là lỗi **duy nhất** | `token-expired` | `Access token has expired.` | `Bearer error="invalid_token"` |
| Thiếu role | `forbidden` (403) | `You do not have permission to perform this operation.` | không có |

- Thời gian lấy từ bean `Clock`. Test TTL và clock skew dùng đồng hồ điều khiển được, không `sleep`.
- Mỗi lệnh `-Dtest=...` chạy từ root với `-pl services/gateway`. Test của Gateway không cần Docker.

## Review Focus

1. Client gửi kèm access token hết hạn khi gọi `login` hoặc `refresh`: vẫn được xử lý, không nhận 401 từ Gateway (Task 3, `publicRoutesIgnoreInvalidBearer`).
2. Gateway vừa khởi động, 50 request đầu tiên đến cùng lúc: JWKS chỉ được gọi một lần và mọi request đều qua (Task 1, `concurrentLookupsShareOneFetch`).
3. Người đầu tiên kích hoạt việc tải JWKS ngắt kết nối giữa chừng: các request đang chờ chung không bị hỏng (Task 1, `cancelledCallerDoesNotBreakOthers`).
4. Identity trả 200 với JWKS rỗng, hoặc body rỗng: 503 và giữ khóa cũ còn hạn, không xóa sạch khóa rồi trả 401 cho mọi người (Task 2, `unusableJwksIsUnavailable`).
5. Refresh thất bại qua Gateway: `Set-Cookie` xóa cookie vẫn tới client (Task 4, `refreshFailureKeepsClearingCookie`).

## File Structure

Gốc `services/gateway/src/main/java/com/qflow/gateway/`. **(S)** là sửa file có sẵn.

| File | Trách nhiệm |
|---|---|
| `security/JwksSource.java` | Port: tải bộ khóa hiện tại |
| `security/JwksCache.java` | TTL, gộp lần tải, giới hạn tải lại |
| `security/JwksClient.java` | Gọi HTTP, lọc khóa dùng được |
| `security/JwksUnavailableException.java` | 503 khi không lấy được khóa |
| `security/JwtVerifier.java` | `ReactiveJwtDecoder`: RS256 và kiểm claim |
| `config/JwtProperties.java` | Cấu hình `qflow.jwt` |
| `config/JwtConfig.java` | Bean `Clock`, `JwksCache`, `JwtVerifier` |
| `config/SecurityConfig.java` | Hai chain, bảng route công khai, role thô |
| `error/SecurityProblemHandler.java` | Đổi lỗi bảo mật thành Problem Details |
| `error/GatewayProblemHandler.java` **(S)** | Tôn trọng `type` riêng của lỗi |
| `resources/application.yaml` **(S)** | Route Identity, timeout, `qflow.jwt` |

Test dùng chung trong `src/test/java/com/qflow/gateway/support/`: `TestTokens`, `StubIdentity`, `MutableClock`.

---

### Task 1: Cache JWKS

**Files:**
- Create: `security/{JwksSource,JwksCache}.java`
- Modify: `services/gateway/pom.xml`
- Test: `security/JwksCacheTest.java`, `support/{MutableClock,TestTokens}.java`

**Interfaces — Produces:**

```java
@FunctionalInterface
public interface JwksSource {
    /** Emits the usable signing keys by kid, or fails. Never completes empty. */
    Mono<Map<String, RSAKey>> fetch();
}

public final class JwksCache {
    public JwksCache(JwksSource source, Clock clock, Duration ttl, Duration refetchInterval);
    /** Empty when the kid is unknown. Fails when no unexpired key set can be obtained. */
    public Mono<RSAKey> find(String kid);
}

// test support
final class MutableClock extends Clock { MutableClock(Instant start); void advance(Duration d); }
public final class TestTokens {
    public static final String ISSUER = "https://identity.qflow.test";
    public static final String AUDIENCE = "qflow-api";
    public static final RSAKey KEY;        // kid "test-key-1", 2048 bit, sinh lúc nạp lớp
    public static final RSAKey OTHER_KEY;  // kid "test-key-2"
    public static JWTClaimsSet.Builder claims(Instant now, String... roles); // hợp lệ, hết hạn sau 10 phút
    public static String sign(RSAKey key, JWTClaimsSet claims);              // RS256, kid lấy từ key
    public static String valid(String... roles);                             // ký bằng KEY, theo giờ thật
}
```

- [ ] **Step 1: Thêm dependency** `org.springframework.security:spring-security-oauth2-jose` vào POM của Gateway

Chưa thêm starter resource server ở bước này: starter bật bảo mật mặc định và làm đỏ test hiện có. Task 3 thêm.

- [ ] **Step 2: Viết `JwksCacheTest`** (UT-11). TTL 5 phút, `refetchInterval` 30 giây, `source` giả đếm số lần gọi

| Test | Khẳng định |
|---|---|
| `firstLookupFetchesThenServesFromCache` | Hai lần `find("test-key-1")` → cùng khóa, 1 lần tải |
| `refetchesWhenTtlElapses` | Đồng hồ `+4m59s` → vẫn 1 lần; đúng `+5m` → 2 lần |
| `unknownKidRefetchesAtMostOncePerInterval` | Sau lần tải đầu: `kid` lạ ngay lập tức → rỗng, 1 lần tải. `+30s` rồi gọi 100 `kid` lạ khác nhau → đều rỗng, tổng 2 lần tải |
| `unknownKidIsFoundAfterRotation` | `+30s`, nguồn trả thêm `test-key-2` → `find("test-key-2")` có khóa |
| `freshCacheSurvivesSourceFailure` | Nguồn lỗi, `+1m` → khóa đã biết vẫn trả về, không tải |
| `unknownKidWithFailingSourceIsEmpty` | Nguồn lỗi, `+30s`, `kid` lạ → rỗng, không phải lỗi; khóa đã biết vẫn dùng được |
| `expiredCacheWithFailingSourceFails` | Nguồn lỗi, `+5m` → `find` trả đúng lỗi của nguồn |
| `recoversOnNextLookupAfterFailure` | Lần đầu lỗi, nguồn sống lại → lần `find` kế tiếp có khóa mà không phải chờ |
| `concurrentLookupsShareOneFetch` | Nguồn dùng `Sinks.One`, 50 `find` cùng chờ → 1 lần tải, cả 50 có khóa |
| `cancelledCallerDoesNotBreakOthers` | Hai `find` cùng chờ, hủy cái đầu, rồi nguồn trả khóa → cái thứ hai có khóa, 1 lần tải |

- [ ] **Step 3: Chạy, xác nhận đỏ**

Run: `.\mvnw.cmd -B -pl services/gateway test "-Dtest=JwksCacheTest"`
Expected: lỗi biên dịch vì `JwksCache` chưa tồn tại.

- [ ] **Step 4: Viết `JwksCache`**

Trạng thái được bảo vệ bằng một khóa nội bộ: `keys` cùng `fetchedAt`, `lastFetchAt`, `inFlight`. Trong `Mono.defer`, đọc `clock.instant()` một lần rồi quyết định theo thứ tự:

1. Cache còn hạn (`now < fetchedAt + ttl`) và có `kid` → trả khóa.
2. Cache còn hạn, không có lần tải nào đang chạy, và `now < lastFetchAt + refetchInterval` → rỗng.
3. Còn lại → dùng chung `inFlight`, hoặc tạo mới và ghi `lastFetchAt = now`.

`inFlight` là `source.fetch()` ghi kết quả vào trạng thái, xóa `inFlight` trong `doFinally`, rồi `.cache()`. Nhờ `.cache()`, một subscriber hủy không hủy lần tải chung. Chỉ dựng `Mono` trong khóa; subscribe ở ngoài. `fetchedAt` là thời điểm **bắt đầu** tải. Nếu cache còn hạn ở bước 3, lỗi của lần tải đổi thành rỗng.

- [ ] **Step 5: Chạy lại lệnh Step 3**

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add services/gateway
git commit -m "feat(gateway): add JWKS cache with bounded refetch"
```

---

### Task 2: Tải JWKS và verify token

**Files:**
- Create: `security/{JwksClient,JwksUnavailableException,JwtVerifier}.java`, `config/{JwtProperties,JwtConfig}.java`
- Modify: `resources/application.yaml`
- Test: `security/{JwksClientTest,JwtVerifierTest}.java`, `config/JwtPropertiesTest.java`, `support/StubIdentity.java`

**Interfaces:**
- Consumes: Task 1
- Produces:

```java
@ConfigurationProperties("qflow.jwt") @Validated
public record JwtProperties(
        @NotBlank String issuer, @NotBlank String audience, @NotNull URI jwksUri,
        @NotNull Duration jwksCacheTtl, @NotNull Duration jwksRefetchInterval,
        @NotNull Duration jwksConnectTimeout, @NotNull Duration jwksResponseTimeout) {}

public final class JwksClient implements JwksSource { public JwksClient(JwtProperties properties); }
public final class JwksUnavailableException extends ErrorResponseException { // 503
    public JwksUnavailableException(Throwable cause);
}
public final class JwtVerifier implements ReactiveJwtDecoder {
    public static final String TOKEN_EXPIRED_ERROR = "token_expired";
    public JwtVerifier(JwksCache keys, JwtProperties properties, Clock clock);
}

// test support: Reactor Netty server, cổng ngẫu nhiên
public final class StubIdentity {
    public static StubIdentity start();             // công bố TestTokens.KEY
    public String baseUrl();
    public int jwksRequests();
    public int requests(String path);
    public void serveKeys(RSAKey... keys);
    public void serveJwks(int status, String body);
    public void hangJwks();
    public void reset();                            // về mặc định, xóa bộ đếm
    public void stop();
}
```

Ngoài JWKS, `StubIdentity` trả 200 `ok` cho mọi path và đếm request theo path.

- [ ] **Step 1: Thêm cấu hình vào `application.yaml`**

```yaml
qflow:
  jwt:
    issuer: ${JWT_ISSUER:https://identity.qflow.local}
    audience: ${JWT_AUDIENCE:qflow-api}
    jwks-uri: ${JWKS_URI:${IDENTITY_SERVICE_URL:http://localhost:8082}/.well-known/jwks.json}
    jwks-cache-ttl: ${JWKS_CACHE_TTL:PT5M}
    jwks-refetch-interval: ${JWKS_REFETCH_INTERVAL:PT30S}
    jwks-connect-timeout: ${GATEWAY_CONNECT_TIMEOUT_MS:1000}
    jwks-response-timeout: ${GATEWAY_RESPONSE_TIMEOUT:PT3S}
```

- [ ] **Step 2: Viết `JwtPropertiesTest`** bằng `ApplicationContextRunner`

| Test | Khẳng định |
|---|---|
| `bindsValues` | `jwksConnectTimeout` từ `1000` là 1 giây, `jwksCacheTtl` từ `PT5M` là 5 phút |
| `rejectsInvalidValues` | Context không khởi động khi `issuer` rỗng, `audience` rỗng, thiếu `jwks-uri`, hoặc một `Duration` bằng 0 hay âm |

- [ ] **Step 3: Viết `JwksClientTest`** với `StubIdentity`, timeout phản hồi 300 ms

| Test | Khẳng định |
|---|---|
| `returnsPublishedKeysByKid` | Hai khóa → map có đúng hai `kid`; giá trị không có phần private |
| `ignoresUnusableKeys` | Bỏ khóa EC, khóa thiếu `kid`, `use=enc`, `alg=RS512`; giữ khóa RSA hợp lệ còn lại |
| `unusableJwksIsUnavailable` | `JwksUnavailableException` cho: 500; 302; 200 body rỗng; 200 `not json`; 200 `{"keys":[]}`; chỉ có khóa không dùng được |
| `slowOrOfflineIdentityIsUnavailable` | JWKS treo → `JwksUnavailableException` trong dưới 1 giây; cổng đã đóng → `JwksUnavailableException` |

- [ ] **Step 4: Viết `JwtVerifierTest`** với đồng hồ cố định `2026-12-28T12:00:00Z`, theo mẫu `JwtVerifierTest` của Identity

| Test | Khẳng định |
|---|---|
| `acceptsValidToken` | `sub`, `roles` đúng |
| `allowsThirtySecondsOfClockSkew` | `exp + 29s` → qua; `exp + 30s` → `JwtValidationException` với đúng một mã `token_expired` |
| `expiredWithWrongAudienceIsNotExpiredOnly` | Có `token_expired` **và** một mã khác |
| `rejectsInvalidTokens` | `BadJwtException` cho: khóa khác cùng `kid`; `kid` lạ; sửa `roles` giữ chữ ký; sai `iss`; sai `aud`; thiếu `exp`; thiếu `sub`; `sub` không phải UUID; `nbf` sau 31 giây; `not-a-jwt` |
| `unsupportedAlgorithmNeverFetchesKeys` | `alg=none`; HS256 ký bằng khóa public (SEC-04); RS512; RS256 thiếu `kid` → `BadJwtException`, số lần tải JWKS bằng 0 |
| `keyFailureIsNotAnInvalidToken` | Nguồn khóa lỗi → `JwksUnavailableException`, không phải `JwtException` |

- [ ] **Step 5: Chạy, xác nhận đỏ**

Run: `.\mvnw.cmd -B -pl services/gateway test "-Dtest=Jwks*Test,Jwt*Test"`
Expected: lỗi biên dịch.

- [ ] **Step 6: Viết các lớp theo Interfaces**

- `JwksClient`: `WebClient` trên Reactor Netty với hai timeout; `.timeout(jwksResponseTimeout)` bao cả lần gọi; `switchIfEmpty` thành lỗi; mọi lỗi bọc trong `JwksUnavailableException`. Khóa dùng được: RSA, có `kid`, `use` vắng hoặc `sig`, `alg` vắng hoặc `RS256`.
- `JwtVerifier`: `NimbusReactiveJwtDecoder.withJwkSource(...).jwsAlgorithm(RS256)`. Nguồn khóa trả `Flux.empty()` khi `alg` khác RS256 hoặc `kid` vắng.
- Spring bọc lỗi của nguồn khóa trong `IllegalStateException`; `JwtVerifier` gỡ ra khi `cause` là `JwksUnavailableException`. Không gỡ thì client nhận 500.
- Validator giống `JwtVerifier` của Identity: `JwtIssuerValidator`, `JwtAudienceValidator`, `sub` là UUID chuẩn, `exp` bắt buộc và `nbf` với skew 30 giây theo `Clock`.
- `JwtProperties` kiểm mọi `Duration` dương bằng `@AssertTrue`, như `JwtProperties` của Identity.

- [ ] **Step 7: Chạy lại lệnh Step 5**

Expected: PASS.

- [ ] **Step 8: Commit**

```bash
git add services/gateway
git commit -m "feat(gateway): verify access tokens against Identity JWKS"
```

---

### Task 3: Chain bảo mật và Problem Details

**Files:**
- Create: `config/SecurityConfig.java`, `error/SecurityProblemHandler.java`
- Modify: `services/gateway/pom.xml`, `error/GatewayProblemHandler.java`, `docs/architecture/java-service-structure.md:7`
- Test: `config/GatewaySecurityTests.java`; sửa `error/GatewayProblemDetailsTests.java`

**Interfaces:**
- Consumes: `JwtVerifier`, `TestTokens`, `StubIdentity`
- Produces:

```java
@Component
public class SecurityProblemHandler
        implements ServerAuthenticationEntryPoint,
                ServerAccessDeniedHandler,
                ServerExchangeRejectedHandler {
    public SecurityProblemHandler(GatewayProblemHandler problems);
}
// SecurityConfig: @Bean @Order(1) publicRoutes(...), @Bean @Order(2) protectedRoutes(...)
```

- [ ] **Step 1: Viết `GatewaySecurityTests`** (`RANDOM_PORT`, `StubIdentity`). Khai báo route thử bằng `@DynamicPropertySource`, trỏ mọi path của mục 12.1 và `/hello` tới stub

| Test | Khẳng định |
|---|---|
| `validTokenPasses` (IT-10) | `GET /api/v1/users/me`, `GET /hello` → 200; stub nhận nguyên header `Authorization` |
| `missingTokenReturns401` | `/api/v1/users/me`, `/hello`, `/api/v1/admin/organizers` → 401 `invalid-token`, challenge `Bearer`; stub không nhận request |
| `expiredTokenReturnsTokenExpired` (SEC-01) | 401 `token-expired`, `Access token has expired.`, `Bearer error="invalid_token"` |
| `invalidTokensReturn401` (SEC-02…07) | Sai chữ ký, `none`, HS256, sai `iss`, sai `aud`, `kid` lạ, sửa `roles` → 401 `invalid-token`, `Bearer error="invalid_token"`; stub không nhận request |
| `malformedAuthorizationReturns401` (NEG-05) | `Basic abc` → challenge `Bearer`; `Bearer a b`, `Bearer ` → `Bearer error="invalid_token"` |
| `oversizedAuthorizationIsClientError` | 20 KB → 4xx, không phải 5xx |
| `attendeeCannotReachAdmin` (SEC-08) | ATTENDEE gọi `/api/v1/admin/organizers` và `/api/v1/%61dmin/organizers` → 403 `forbidden`, không có `WWW-Authenticate`; stub không nhận request |
| `adminReachesAdmin` | ADMIN → 200 |
| `tokenWithoutRolesIsAuthenticatedOnly` | Token không có claim `roles`: `/users/me` → 200, `/admin/organizers` → 403 |
| `publicRoutesIgnoreInvalidBearer` | Năm route công khai với token hết hạn và `Bearer garbage` → stub nhận request. Bộ đếm JWKS chỉ tăng bởi chính request tới `/.well-known/jwks.json` |
| `unknownPathRequiresToken` | `/nope`: không token → 401; có token → 404 `not-found` |
| `suspiciousPathsReturn400Problem` | `//api/v1/users/me`, `/api/v1/auth/login;x=1`, `/api/v1/auth/login%2F..%2Fadmin` → 400 Problem Details. Gửi bằng `URI.create` để client không mã hóa lại |
| `unknownKidFloodIsBounded` (SEC-06) | Làm ấm cache, gửi 50 token có `kid` ngẫu nhiên → đều 401; tổng số lần gọi JWKS vẫn là 1, của lần làm ấm (chưa qua 30 giây) |
| `cachedKeysSurviveIdentityOutage` (IT-11) | Làm ấm cache, JWKS trả 500 → token hợp lệ vẫn 200 |
| `coldStartWithoutJwksReturns503` | Cache trống, JWKS trả 500 → 503 `service-unavailable`, không có `WWW-Authenticate`; JWKS sống lại → 200 ngay |
| `gatewayPagesStayPublic` | Không token: `/actuator/health`, `/swagger-ui/index.html`, `/v3/api-docs/swagger-config`, `/openapi-phase0.yaml` → 200 |
| `securityErrorsCarryCorrelationId` | 400, 401, 403, 503: header khớp `correlationId`; `instance` là path |
| `doesNotLogTokens` | `CapturedOutput` không chứa token đã gửi, không có `Using generated security password` |

Mỗi test cần cache trống dùng `JwksCache` mới. Tách nhóm "cache trống" sang lớp lồng có `@DirtiesContext` thay vì thêm hàm xóa cache vào code chính.

- [ ] **Step 2: Sửa `GatewayProblemDetailsTests`**

- `connect()` gắn mặc định `Authorization: Bearer <TestTokens.valid("ATTENDEE")>`; `@DynamicPropertySource` trỏ `qflow.jwt.jwks-uri`, `issuer`, `audience` tới `StubIdentity` và `TestTokens`.
- Không đổi khẳng định nào có sẵn. Nếu một khẳng định cũ đỏ thì sửa code chính.

- [ ] **Step 3: Thêm `spring-boot-starter-security-oauth2-resource-server` vào POM, chạy, xác nhận đỏ**

Run: `.\mvnw.cmd -B -pl services/gateway test "-Dtest=GatewaySecurityTests,GatewayProblemDetailsTests"`
Expected: lỗi biên dịch hoặc test đỏ vì chưa có chain.

- [ ] **Step 4: Viết code**

- `SecurityConfig.publicRoutes`: `securityMatcher` theo path, không theo method: năm route công khai của mục 12.1, `/actuator/health/**`, `/swagger-ui.html`, `/swagger-ui/**`, `/webjars/**`, `/v3/api-docs/**`, `/openapi-phase0.yaml`; `anyExchange().permitAll()`; không cấu hình resource server.
- `SecurityConfig.protectedRoutes`: `/api/v1/admin/**` cần `hasRole("ADMIN")`, còn lại `authenticated()`. Claim `roles` ánh xạ sang `ROLE_<tên>`.
- Cả hai chain tắt `csrf`, `httpBasic`, `formLogin`, `logout`, `requestCache`. Quên tắt `csrf` thì mọi `POST` nhận 403.
- Đăng ký `SecurityProblemHandler` cho resource server **và** `exceptionHandling`. Bean `ServerExchangeRejectedHandler` được Spring tự nhận.
- `SecurityProblemHandler` dựng `ErrorResponseException` với `type`, `detail`, header theo bảng ở Global Constraints rồi gọi `GatewayProblemHandler.handle`. `token-expired` chỉ khi mọi lỗi trong `JwtValidationException` là `TOKEN_EXPIRED_ERROR`. Challenge có `error="invalid_token"` khi exception là `OAuth2AuthenticationException`. Đường dẫn bị firewall chặn dùng `ErrorResponseException(BAD_REQUEST)` không đặt `type`, nên nhận `bad-request`.
- `GatewayProblemHandler`: nếu `failure` là `ErrorResponse` có `type` khác `null` và khác `about:blank`, dùng `type` và `detail` của nó. Các trường hợp khác giữ nguyên, để không lộ `detail` do framework sinh ra.
- `java-service-structure.md` dòng 7: thêm `security/` vào danh sách package của Gateway.

- [ ] **Step 5: Chạy lại toàn bộ test của Gateway**

Run: `.\mvnw.cmd -B -pl services/gateway test`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add services/gateway docs/architecture/java-service-structure.md
git commit -m "feat(gateway): require valid tokens and ADMIN on protected routes"
```

---

### Task 4: Route tới Identity và timeout

**Files:**
- Modify: `resources/application.yaml`
- Test: `routing/IdentityRoutingTests.java`; sửa `GatewayApplicationTests.java`

**Interfaces — Consumes:** `StubIdentity`, `TestTokens`, các chain ở Task 3. Test dùng **route thật** trong `application.yaml`, chỉ đặt `IDENTITY_SERVICE_URL` và `HELLO_SERVICE_URL`.

- [ ] **Step 1: Viết `IdentityRoutingTests`**, `GATEWAY_RESPONSE_TIMEOUT=PT0.5S`

| Test | Khẳng định |
|---|---|
| `routesEveryPhase1Endpoint` | 13 endpoint của mục 12.1 với token ADMIN: stub nhận đúng method, path và query (`?status=PENDING&page=1`) |
| `wrongMethodReachesIdentity` (NEG-12) | `GET /api/v1/auth/login` không token, stub trả 405 kèm `Allow: POST` → client nhận 405 và `Allow` |
| `refreshFailureKeepsClearingCookie` | Stub trả 401 `refresh-token-invalid` kèm `Set-Cookie` có `Max-Age=0` → client nhận nguyên `type` và `Set-Cookie` |
| `loginSuccessKeepsCookieAndNoStore` | `Set-Cookie`, `Cache-Control` của stub tới client; mỗi header bảo mật chỉ có một giá trị |
| `slowIdentityReturns504` | Stub treo ở `/api/v1/users/me` → 504 `gateway-timeout` |
| `writesAreNeverRetried` | Upstream đọc xong `POST` rồi reset kết nối đang dùng lại → 502, upstream nhận đúng 1 `POST`. Dùng `ServerSocket`: phục vụ request đầu với keep-alive, reset ở request thứ hai |
| `offlineIdentityReturns503` | Cổng đã đóng, gọi `login` → 503 `service-unavailable` |

`GatewayApplicationTests.defaultTimeouts`: bean `HttpClientProperties` có `connectTimeout = 1000`, `responseTimeout = PT3S`.

- [ ] **Step 2: Chạy, xác nhận đỏ**

Run: `.\mvnw.cmd -B -pl services/gateway test "-Dtest=IdentityRoutingTests,GatewayApplicationTests"`
Expected: FAIL, 404 cho các route Identity và timeout `null`.

- [ ] **Step 3: Sửa `application.yaml`** dưới `spring.cloud.gateway.server.webflux`

```yaml
httpclient:
  connect-timeout: ${GATEWAY_CONNECT_TIMEOUT_MS:1000}
  response-timeout: ${GATEWAY_RESPONSE_TIMEOUT:PT3S}
routes:
  - id: hello-route          # giữ nguyên
  - id: identity-route
    uri: ${IDENTITY_SERVICE_URL:http://localhost:8082}
    predicates:
      - Path=/.well-known/jwks.json,/api/v1/auth/**,/api/v1/users/**,/api/v1/organizers/**,/api/v1/admin/**
```

- [ ] **Step 4: Chạy toàn bộ test của Gateway**

Run: `.\mvnw.cmd -B -pl services/gateway test`
Expected: PASS.

- [ ] **Step 5: Thử phá code để chắc test bắt được lỗi**

Mỗi lần sửa một chỗ, chạy lại lệnh Step 4, rồi hoàn tác. `git diff -- services/gateway/src/main` chỉ còn thay đổi của Step 3 khi xong.

| Phá thử | Phải đỏ |
|---|---|
| Bỏ kiểm `alg` trong nguồn khóa của `JwtVerifier` | `unsupportedAlgorithmNeverFetchesKeys` |
| Bỏ điều kiện `refetchInterval` trong `JwksCache` | `unknownKidRefetchesAtMostOncePerInterval`, `unknownKidFloodIsBounded` |
| Gộp hai chain thành một, dùng `permitAll` cho route công khai | `publicRoutesIgnoreInvalidBearer` |
| Bỏ `hasRole("ADMIN")` | `attendeeCannotReachAdmin` |

- [ ] **Step 6: Commit**

```bash
git add services/gateway
git commit -m "feat(gateway): route Phase 1 endpoints to Identity with timeouts"
```

---

### Task 5: Compose, CI, tài liệu và kiểm chứng cuối

**Files:**
- Modify: `infra/compose/compose.yml`, `.env.example`, `.github/workflows/ci.yml`, `docs/api/{openapi-phase0.yaml,README.md,error-model.md}`, `docs/architecture/overview.md`, `docs/deployment/local-compose.md`, `docs/troubleshooting/common-issues.md`, `README.md`, `api-tests/README.md`

- [ ] **Step 1: Compose và `.env.example`**

- Service `gateway`: thêm `IDENTITY_SERVICE_URL: http://identity:8082`, `JWT_ISSUER` và `JWT_AUDIENCE` với **cùng biểu thức** đang dùng ở `identity`, và `depends_on.identity: service_healthy`.
- `.env.example`: thêm `GATEWAY_CONNECT_TIMEOUT_MS=1000`, `GATEWAY_RESPONSE_TIMEOUT=PT3S`; truyền cả hai vào `gateway` với giá trị mặc định đó.

- [ ] **Step 2: CI chạy bộ Bruno lần hai qua Gateway**

Sau bước "Run Bruno API tests":

- Bước "Start Gateway for Bruno": chạy `services/gateway/target/gateway-*.jar` với `SERVER_ADDRESS=127.0.0.1`, log vào `$RUNNER_TEMP/qflow-bruno/gateway.log`, chờ `http://127.0.0.1:8080/actuator/health` bằng cùng tùy chọn `curl` như Identity.
- Bước "Run Bruno API tests through Gateway": cùng action đã ghim, lệnh như bước trước, thêm `--env-var identityBaseUrl=http://127.0.0.1:8080` và ghi báo cáo vào `junit-gateway.xml`.
- Artifact `bruno-reports`: thêm `gateway.log` và `junit-gateway.xml`.

Đây là bằng chứng IT-10 với Identity và JWKS thật, đồng thời giữ lỗi 401/403 của Gateway và Identity giống nhau.

- [ ] **Step 3: OpenAPI Phase 0**

`GET /hello`: thêm `security: [bearerAuth: []]`, response 401 (kèm header `WWW-Authenticate`) và 504. Thêm `components.securitySchemes.bearerAuth` (`type: http`, `scheme: bearer`, `bearerFormat: JWT`) để nút **Authorize** hiện trong Swagger UI. `/actuator/health` giữ công khai. Mô tả `NotFound`: Gateway trả 404 cho path lạ khi token hợp lệ. OpenAPI Phase 1 đã có đủ response, không sửa.

- [ ] **Step 4: Tài liệu**

| File | Sửa |
|---|---|
| `README.md`, `local-compose.md` | Thay `curl /hello` bằng: gọi `/actuator/health`, rồi đăng ký, đăng nhập qua `:8080` và gọi `/hello` với `accessToken`. Có cả bản Bash và PowerShell. Bảng cấu trúc repo thêm `services/identity`. |
| `error-model.md` | Ví dụ path lạ không token trả 401 `invalid-token`; thêm bảng 401/403/503 của Gateway |
| `docs/api/README.md` | Gateway đã có route tới Identity; `/hello` cần token; nêu T13 và T14 còn thiếu |
| `overview.md` | Sơ đồ thêm Client → Gateway → Identity và đường lấy JWKS; bỏ câu "Identity hiện có DB được khởi tạo để chuẩn bị cho Phase 1" |
| `common-issues.md` | Gateway trả 503 cho mọi route cần token → kiểm Identity và `JWKS_URI`. Mọi token bị 401 → so `JWT_ISSUER`, `JWT_AUDIENCE` ở hai service và đồng hồ máy |
| `api-tests/README.md` | Cách chạy bộ Identity qua Gateway bằng `--env-var identityBaseUrl=http://127.0.0.1:8080`; sửa câu "Gateway chưa có route tới Identity" |

- [ ] **Step 5: Kiểm chứng trên Compose**

Run: `docker compose --env-file .env -f infra/compose/compose.yml up -d --build --wait`, rồi từ `api-tests/QFlow API Tests`: `bru run -r identity --env local --exclude-tags planned --env-var identityBaseUrl=http://127.0.0.1:8080`
Expected: mọi service healthy; 71/71 request pass.

Sau đó `docker compose ... stop identity`: `/hello` với token còn hạn vẫn 200 trong thời gian cache (IT-11); `/api/v1/users/me` → 503. Chạy `start identity` khi xong.

- [ ] **Step 6: Kiểm chứng như CI từ root**

| Run | Expected |
|---|---|
| `.\mvnw.cmd -B spotless:check verify` | `BUILD SUCCESS` |
| `python tools/migrations/migration.py check --base origin/develop` | Pass, không có migration mới |
| `npx --yes @redocly/cli@2.12.0 lint --extends spec docs/api/openapi-phase0.yaml docs/api/openapi-phase1.yaml` | Không có lỗi |

- [ ] **Step 7: Commit**

```bash
git add infra .env.example .github docs README.md api-tests
git commit -m "ci(gateway): run Identity API tests through Gateway and update docs"
```

---

## Tiêu chí hoàn thành

| Tiêu chí T11 | Bằng chứng |
|---|---|
| Token hợp lệ đi qua | Task 3 `validTokenPasses`; Bruno qua Gateway (Task 5) |
| Hết hạn, sai chữ ký, `alg` khác RS256 → 401 | Task 3 `expiredTokenReturnsTokenExpired`, `invalidTokensReturn401` |
| `kid` lạ → tải lại rồi 401 | Task 1 `unknownKidRefetchesAtMostOncePerInterval`, Task 3 `unknownKidFloodIsBounded` |
| Thiếu role cho route admin → 403 | Task 3 `attendeeCannotReachAdmin`; Bruno `admin/20`, `21`, `23`…`25` |
| Identity không trả JWKS → vẫn dùng cache còn hạn | Task 1 `freshCacheSurvivesSourceFailure`, Task 3 `cachedKeysSurviveIdentityOutage` |
| Không gọi JWKS ở mỗi request | Task 1 `firstLookupFetchesThenServesFromCache`, `concurrentLookupsShareOneFetch` |
| Timeout 1 giây và 3 giây, không retry | Task 4 `defaultTimeouts`, `slowIdentityReturns504`, `writesAreNeverRetried` |

## Ngoài phạm vi T11

- Xóa `X-User-Id` giả, gắn user context, Hello tự verify JWT (T12).
- Rate limit và Redis (T13); CORS, `Origin`, `X-QFlow-CSRF` (T14).
- Swagger UI cho Phase 1 và contract test (T15); metric của cache JWKS (T17).
- Thu hồi access token trước hạn: ADR-014 chấp nhận không có denylist.
