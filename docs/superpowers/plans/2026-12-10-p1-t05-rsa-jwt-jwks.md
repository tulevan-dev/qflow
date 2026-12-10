# P1-T05 — Quản lý khóa RSA, phát hành JWT, JWKS: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Nạp khóa RSA (hỗ trợ `>= 2` khóa theo `kid`) từ cấu hình ngoài Git, phát hành access JWT ký `RS256` với đầy đủ claim chuẩn, và công bố khóa public qua `GET /.well-known/jwks.json`.

**Architecture:** `JwtProperties` (package `config`) bind cấu hình `qflow.jwt` từ biến môi trường và validate fail-fast lúc khởi động. `PemKeyLoader` và `RsaKeyRing` (package `infrastructure/security`) nạp khóa private PKCS#8 hiện hành, suy ra khóa public tương ứng, nạp thêm các khóa public xác minh theo `kid`, và hiện thực hai port `AccessTokenIssuer` và `JwksProvider` (package `application`). `JwtIssuer` ký `RS256` bằng `NimbusJwtEncoder` với `Clock` tiêm vào, còn `JwksController` (package `api`) trả DTO chỉ chứa đúng 6 trường public JWK (`kty`, `use`, `alg`, `kid`, `n`, `e`).

**Tech Stack:** Java 21, Spring Boot 4.1.2 (webmvc, validation, actuator), `spring-security-oauth2-jose` (Spring Security 7.1.2 BOM / `nimbus-jose-jwt`), PostgreSQL 16 (Testcontainers), JUnit 5, AssertJ, Mockito (`@MockitoBean`), Bruno CLI.

**Spec:**
- [T05 trong 04-implementation-tasks](../../diagrams/phase-1-identity-gateway/04-implementation-tasks.md#t05--quản-lý-khóa-rsa-phát-hành-jwt-jwks)
- [Mục 4 & PH1-D7 trong 02-flows](../../diagrams/phase-1-identity-gateway/02-flows.md#mục-4-jwt-rs256-và-jwks-verification)
- [Thiết kế P1-T01](../../diagrams/phase-1-identity-gateway/07-t01-design.md)
- [ADR-014](../../decisions/ADR-014-access-token-lifetime.md) · [ADR-019](../../decisions/ADR-019-jwks.md)
- `getJwks`, `Jwks`, `RsaPublicJwk` trong [OpenAPI Phase 1](../../api/openapi-phase1.yaml)
- UT-03, UT-04, SEC-20 trong [05-testing](../../diagrams/phase-1-identity-gateway/05-testing.md)

**Nhánh:** `phase01/feature/identity-jwt-jwks`, tạo từ `develop`.

## Global Constraints

- Access token ký bằng thuật toán `RS256` duy nhất, JWS header luôn có `alg: "RS256"` và `kid` khớp khóa ký hiện hành.
- Payload access token gồm đủ: `sub` (UUID user), `roles` (mảng tên `Role`, không rỗng, sắp xếp ổn định), `jti` (UUID duy nhất mỗi token), `iat` (giây UTC), `exp` (`iat + accessTokenTtl`), `iss`, `aud`.
- TTL access token mặc định `PT10M` (600 giây), cấu hình được bằng `JWT_ACCESS_TOKEN_TTL`; giá trị phải là số giây nguyên trong khoảng `[PT1S, PT15M]` (`nano == 0`) để `expiresIn` (giây) khớp chính xác `exp - iat` và chặn lỗi "đặt TTL quá dài" trong spec T05 (ADR-014 chọn 10 phút, phương án 15 phút là trần đã cân nhắc). Verifier (T09/T11) cho phép clock skew tối đa 30 giây.
- `issuer` và `audience` bắt buộc, không được rỗng hoặc chỉ có khoảng trắng.
- Endpoint `GET /.well-known/jwks.json` trả `200 application/json`, header `X-Correlation-Id`, body `{ "keys": [ ... ] }`. Mỗi phần tử khớp `RsaPublicJwk` trong OpenAPI (`additionalProperties: false`): chỉ có đúng 6 trường `kty` (`"RSA"`), `use` (`"sig"`), `alg` (`"RS256"`), `kid`, `n`, `e` — tuyệt đối không có `d`, `p`, `q`, `dp`, `dq`, `qi`.
- Hỗ trợ `>= 2` khóa theo `kid`: một khóa ký hiện hành (`signing.kid` + `signing.private-key`) và danh sách tùy chọn `verification-keys` (`kid` + `public-key`) phục vụ giai đoạn chuyển tiếp xoay khóa.
- Độ dài khóa RSA tối thiểu 2048 bit; khóa private dùng chuẩn PKCS#8 (`-----BEGIN PRIVATE KEY-----`), khóa public dùng X.509 SPKI (`-----BEGIN PUBLIC KEY-----`). Chấp nhận chuỗi PEM trực tiếp hoặc đường dẫn file (`file:/...` hoặc path hệ thống).
- Không commit file `.pem`/private key vào Git (kể cả trong `src/test/resources`). Test tự sinh cặp khóa RSA tạm thời bằng `KeyPairGenerator`.
- Không lộ private key, chuỗi PEM hay access token trong `toString()`, exception message hoặc log.
- Chưa thêm `spring-boot-starter-security` trong T05 (filter chain thuộc T09) để `/api/v1/auth/register`, `/.well-known/jwks.json` và `/actuator/health` tiếp tục mở cho Bruno và test hiện tại.
- Thời điểm lấy từ `Clock` được tiêm (`Clock.systemUTC()`), đọc một lần cho mỗi lần phát hành token ([chuẩn thời gian](../../architecture/date-time-standard.md)).
- Mỗi task phải để toàn bộ test module `identity` xanh (`.\mvnw.cmd -B -pl services/identity test`), không chỉ lớp test mới. Vì `JwtConfig` (Task 1) và `RsaKeyRing` (Task 2) tham gia mọi `@SpringBootTest`, khóa test phải được cấp cho các `@SpringBootTest` hiện có ngay từ Task 1.
- Test dùng `Clock.fixed(...)` khi verify token bằng `NimbusJwtDecoder` phải thay validator mặc định bằng `JwtTimestampValidator` gắn cùng clock cố định. Nếu không, decoder so `exp` với đồng hồ hệ thống, test hỏng theo thời gian, còn test âm (sai khóa, `alg=none`) pass vì lý do sai (token hết hạn).
- Kiểm chứng cuối: `.\mvnw.cmd -B spotless:check verify` từ root.

## Review Focus

1. **Rò rỉ khóa private hoặc token qua `toString()`, exception, log hay JWKS:** `JwtProperties.toString()` che `privateKey`; lỗi parse PEM không in nội dung PEM; `JwtIssuer` không log chuỗi JWT; `RsaPublicJwk` chỉ có 6 trường public và `GET /.well-known/jwks.json` không chứa `d`, `p`, `q`, `dp`, `dq`, `qi`. *(Task 1, Task 2, Task 3, Task 4)*
2. **Khởi động khi thiếu khóa, khóa yếu (< 2048 bit), sai loại khóa hoặc trùng `kid` xung đột:** Ứng dụng fail-fast lúc boot với thông báo rõ nguyên nhân (`kid`, định dạng/kích thước khóa), không tự sinh khóa ngẫu nhiên làm mặc định. *(Task 1, Task 2)*
3. **Lệch giây giữa `iat`/`exp` và `expiresInSeconds` khi `Clock` có nano giây hoặc TTL có phần lẻ:** `JwtIssuer` cắt `iat` về `ChronoUnit.SECONDS` và `JwtProperties` từ chối TTL `<= 0`, `> PT15M` hoặc có `nano != 0` để `exp.epochSecond - iat.epochSecond == expiresInSeconds`. *(Task 1, Task 3)*
4. **Tấn công nhầm thuật toán (`alg=none`, `HS256` bằng khóa public) hoặc sai khóa:** `NimbusJwtDecoder` ép RSA theo khóa public từ JWKS sẽ từ chối token `alg=none`, `HS256` ký bằng bytes của public key, và token ký bằng khóa A khi verify với khóa B (UT-04). Test âm phải chứng minh lý do từ chối là chữ ký/thuật toán, không phải `exp` (xem ràng buộc về `JwtTimestampValidator`). Các test này kiểm hành vi của Nimbus và giữ làm hồi quy cho cấu hình verifier ở T09/T11. *(Task 3)*
5. **Xoay khóa với `>= 2` khóa theo `kid`:** Trùng `kid` giống nhau (ví dụ khóa đang ký cũng nằm trong `verification-keys`) được khử trùng lặp sạch sẽ; hai khóa khác nhau trong JWKS (`key-2` đang ký + `key-1` đã nghỉ hưu) cùng verify thành công qua `/.well-known/jwks.json`. *(Task 2, Task 4)*

---

### Task 1: Dependency `spring-security-oauth2-jose` và `JwtProperties`

**Files:**
- Modify: `services/identity/pom.xml`
- Create: `services/identity/src/main/java/com/qflow/identity/config/JwtProperties.java`
- Create: `services/identity/src/main/java/com/qflow/identity/config/JwtConfig.java`
- Modify: `services/identity/src/main/resources/application.yaml`
- Create: `services/identity/src/test/java/com/qflow/identity/support/TestRsaKeys.java`
- Create: `services/identity/src/test/java/com/qflow/identity/support/TestJwtProperties.java`
- Modify: `services/identity/src/test/java/com/qflow/identity/IdentityApplicationTests.java`
- Modify: `services/identity/src/test/java/com/qflow/identity/api/RegisterIntegrationTests.java`
- Test: `services/identity/src/test/java/com/qflow/identity/config/JwtPropertiesTests.java`

**Interfaces:**
- Produces:
  - `@ConfigurationProperties(prefix = "qflow.jwt") @Validated public record JwtProperties(@NotBlank String issuer, @NotBlank String audience, @NotNull Duration accessTokenTtl, @Valid @NotNull SigningKey signing, List<@Valid VerificationKey> verificationKeys)`
  - Nested records `SigningKey(@NotBlank String kid, @NotBlank String privateKey)` (override `toString()` che `privateKey` thành `"[REDACTED]"`) và `VerificationKey(@NotBlank String kid, @NotBlank String publicKey)` (override `toString()` che `publicKey` thành `"[REDACTED]"`).
  - Compact constructor chuẩn hóa `verificationKeys` thành `List.of()` nếu `null`, sao chép bất biến `List.copyOf(...)`.
  - Hằng số `Duration MAX_ACCESS_TOKEN_TTL = Duration.ofMinutes(15)`.
  - Validation `@AssertTrue(message = "accessTokenTtl must be a whole number of seconds between PT1S and PT15M") boolean isAccessTokenTtlValid()`.
  - `@Configuration(proxyBeanMethods = false) @EnableConfigurationProperties(JwtProperties.class) public class JwtConfig`
  - Test helper `public final class TestRsaKeys` (package `support`): `generate2048()`, `generate(int bits)`, `toPrivatePem(PrivateKey)`, `toPublicPem(PublicKey)`.
  - Test helper `public final class TestJwtProperties` (package `support`): `static void register(DynamicPropertyRegistry registry)` gán `qflow.jwt.signing.kid=test-key` và `qflow.jwt.signing.private-key=<PEM inline>` từ một cặp khóa 2048-bit sinh một lần cho mỗi JVM (giữ giá trị ổn định để không phá cache context của Spring Test).

- [ ] **Step 1: Thêm dependency `spring-security-oauth2-jose` vào `services/identity/pom.xml`**

Thêm `org.springframework.security:spring-security-oauth2-jose` ngay dưới `spring-security-crypto` (không ghi `<version>`, dùng version từ Spring Boot 4.1.2 / Spring Security 7.1.2 BOM). Không thêm `spring-boot-starter-security`.

- [ ] **Step 2: Tạo `TestRsaKeys`, `TestJwtProperties` và cấp khóa test cho các `@SpringBootTest` hiện có**

- `TestRsaKeys` dùng `KeyPairGenerator.getInstance("RSA")` sinh cặp khóa trong RAM, encode PKCS#8 (`-----BEGIN PRIVATE KEY-----`) / X.509 SPKI (`-----BEGIN PUBLIC KEY-----`) bằng `Base64.getMimeEncoder(64, "\n")`. Không lưu file `.pem` nào trong repo.
- Thêm vào `IdentityApplicationTests` và `RegisterIntegrationTests`:
  ```java
  @DynamicPropertySource
  static void jwtProperties(DynamicPropertyRegistry registry) {
      TestJwtProperties.register(registry);
  }
  ```
- Không đặt khóa trong `application-test.yaml` (không commit vật liệu khóa).

- [ ] **Step 3: Viết test thất bại `JwtPropertiesTests`**

Dùng `ApplicationContextRunner` với `UserConfigurations.of(JwtConfig.class)` và `ValidationAutoConfiguration.class`:

```java
@Test
void bindsDefaultsAndSigningProperties() {
    // qflow.jwt.issuer=https://identity.qflow.local, audience=qflow-api, access-token-ttl=PT10M,
    // signing.kid=key-1, signing.private-key=canary-private-material
    // assertThat(props.accessTokenTtl()).isEqualTo(Duration.ofMinutes(10));
    // assertThat(props.verificationKeys()).isEmpty();
    // assertThat(props.toString()).doesNotContain("canary-private-material");
}

@Test
void bindsVerificationKeysForRotation() {
    // qflow.jwt.verification-keys[0].kid=key-0, public-key=canary-public-material
    // assertThat(props.verificationKeys()).hasSize(1);
    // assertThat(props.toString()).doesNotContain("canary-public-material");
}

@ParameterizedTest
@ValueSource(strings = {"PT0S", "PT-5S", "PT1.5S", "PT15M1S", "PT1H"})
void rejectsTtlOutsideWholeSecondRange(String ttl) {
    // assert context fails to start with BindValidationException / ConstraintViolationException
}

@ParameterizedTest
@ValueSource(strings = {"PT1S", "PT15M"})
void acceptsTtlAtBounds(String ttl) {
    // context khởi động được, accessTokenTtl() khớp giá trị
}

@ParameterizedTest
@ValueSource(strings = {"issuer", "audience", "signing.kid", "signing.private-key"})
void failsStartupWhenRequiredValueBlank(String property) {
    // gán qflow.jwt.<property>="  " (hoặc bỏ trống) -> context startup fails, message nêu tên thuộc tính
    // và không chứa giá trị private key
}
```

- [ ] **Step 4: Chạy test và xác nhận thất bại**

Run: `.\mvnw.cmd -B -pl services/identity test -Dtest=JwtPropertiesTests`
Expected: COMPILATION ERROR vì chưa có `JwtProperties` và `JwtConfig`.

- [ ] **Step 5: Cài đặt `JwtProperties`, `JwtConfig` và cấu hình `application.yaml`**

Thêm vào `services/identity/src/main/resources/application.yaml` dưới khối `qflow.jwt`:
```yaml
qflow:
  jwt:
    issuer: ${JWT_ISSUER:https://identity.qflow.local}
    audience: ${JWT_AUDIENCE:qflow-api}
    access-token-ttl: ${JWT_ACCESS_TOKEN_TTL:PT10M}
    signing:
      kid: ${JWT_SIGNING_KEY_ID:}
      private-key: ${JWT_SIGNING_PRIVATE_KEY:}
```
Không đặt giá trị mặc định cho `JWT_SIGNING_KEY_ID` và `JWT_SIGNING_PRIVATE_KEY` để môi trường thiếu khóa fail ngay lúc khởi động.

- [ ] **Step 6: Chạy toàn bộ test module và xác nhận không hồi quy**

Run: `.\mvnw.cmd -B -pl services/identity test`
Expected: PASS toàn bộ, gồm `JwtPropertiesTests`, `AuthControllerTests` (không bị Spring Security chặn), `IdentityApplicationTests` và `RegisterIntegrationTests` (khởi động được nhờ `TestJwtProperties`).

- [ ] **Step 7: Commit**

```bash
git add services/identity/pom.xml services/identity/src/main/resources/application.yaml services/identity/src/main/java/com/qflow/identity/config services/identity/src/test/java/com/qflow/identity/config services/identity/src/test/java/com/qflow/identity/support services/identity/src/test/java/com/qflow/identity/IdentityApplicationTests.java services/identity/src/test/java/com/qflow/identity/api/RegisterIntegrationTests.java
git commit -m "feat(identity): add JWT configuration properties and jose dependency"
```

---

### Task 2: Nạp khóa RSA (`PemKeyLoader`), `RsaKeyRing` (hỗ trợ `>= 2` khóa) và port `JwksProvider`

**Files:**
- Create: `services/identity/src/main/java/com/qflow/identity/application/PublicRsaKey.java`
- Create: `services/identity/src/main/java/com/qflow/identity/application/JwksProvider.java`
- Create: `services/identity/src/main/java/com/qflow/identity/infrastructure/security/PemKeyLoader.java`
- Create: `services/identity/src/main/java/com/qflow/identity/infrastructure/security/RsaKeyRing.java`
- Test: `services/identity/src/test/java/com/qflow/identity/infrastructure/security/RsaKeyRingTests.java`

**Interfaces:**
- Consumes: `JwtProperties` (`signing()`, `verificationKeys()`), `TestRsaKeys` (Task 1).
- Produces:
  - `public record PublicRsaKey(String kid, RSAPublicKey publicKey)` (package `application`).
  - `public interface JwksProvider { List<PublicRsaKey> publicKeys(); }` (package `application`).
  - `@Component public class RsaKeyRing implements JwksProvider` (package `infrastructure/security`), thêm các method nội bộ cho `JwtIssuer`: `String activeKeyId()`, `RSAPrivateKey activePrivateKey()`, `RSAPublicKey activePublicKey()`.

- [ ] **Step 1: Viết test thất bại `RsaKeyRingTests`**

Trong `RsaKeyRingTests` (dùng `@TempDir Path tempDir`):
```java
@Test
void loadsSigningKeyFromFilePathAndDerivesMatchingPublicKey() {
    // ghi private PEM ra tempDir.resolve("signing.pem"), truyền path thường -> activeKeyId(), activePublicKey() khớp modulus/exponent của KeyPair
}

@Test
void loadsSigningKeyFromFileUriAndInlinePem() {
    // kiểm cả "file:" URI và chuỗi PEM inline
}

@Test
void publishesActiveKeyAndAdditionalVerificationKeysWithoutDuplicates() {
    // signing = key-2, verificationKeys = [key-1, key-2 (trùng key-2)]
    // assertThat(ring.publicKeys()).extracting(PublicRsaKey::kid).containsExactly("key-2", "key-1");
}

@Test
void rejectsConflictingDuplicateKid() {
    // signing = key-1 (pairA), verificationKeys = [key-1 (pairB.public)]
    // assertThatThrownBy(...).isInstanceOf(IllegalStateException.class);
}

@Test
void rejectsWeakRsaKeyBelow2048Bits() {
    // key 1024 bit -> IllegalStateException
}

@Test
void rejectsMalformedOrPublicKeyWherePrivateExpectedWithoutLeakingPemContent() {
    // truyền public PEM hoặc chuỗi "BEGIN-CANARY-SECRET" vào signing.privateKey
    // assertThatThrownBy(...) có message không chứa nội dung PEM/canary
}

@Test
void rejectsPkcs1PrivateKeyWithConversionHint() {
    // truyền PEM "-----BEGIN RSA PRIVATE KEY-----" (header PKCS#1 bọc base64 bất kỳ)
    // message chứa kid, nói rõ cần PKCS#8 và gợi ý "openssl pkcs8 -topk8 -nocrypt",
    // không chứa nội dung base64
}
```

- [ ] **Step 2: Chạy test và xác nhận thất bại**

Run: `.\mvnw.cmd -B -pl services/identity test -Dtest=RsaKeyRingTests`
Expected: COMPILATION ERROR vì chưa có `RsaKeyRing`, `PemKeyLoader`, `JwksProvider`.

- [ ] **Step 3: Viết `PublicRsaKey`, `JwksProvider`, `PemKeyLoader`, và `RsaKeyRing`**

- `PemKeyLoader`:
  - `readSource(String kid, String location)`: nếu `location.strip().startsWith("-----BEGIN")` dùng trực tiếp; nếu bắt đầu `"file:"` dùng `Files.readString(Path.of(URI.create(location.strip())), UTF_8)`; ngược lại đọc `Files.readString(Path.of(location.strip()), UTF_8)`. Lỗi IO ném `IllegalStateException("Failed to load RSA key for kid=" + kid, ex)` (không in nội dung key).
  - `loadPrivateKey(String kid, String source)`: nếu nguồn chứa `-----BEGIN RSA PRIVATE KEY-----` thì ném `IllegalStateException("RSA key for kid=" + kid + " is PKCS#1; convert it to PKCS#8 with: openssl pkcs8 -topk8 -nocrypt -in <in> -out <out>")`. Ngược lại tách phần base64 giữa `-----BEGIN PRIVATE KEY-----` và `-----END PRIVATE KEY-----`, dùng `PKCS8EncodedKeySpec` + `KeyFactory.getInstance("RSA")`, kiểm `RSAPrivateCrtKey` và `modulus.bitLength() >= 2048`. Suy `RSAPublicKey` bằng `RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent())`.
  - `loadPublicKey(String kid, String source)`: tách base64 giữa `-----BEGIN PUBLIC KEY-----` và `-----END PUBLIC KEY-----`, dùng `X509EncodedKeySpec`, kiểm `RSAPublicKey` và `modulus.bitLength() >= 2048`.
- `RsaKeyRing`:
  - Lưu một `LinkedHashMap<String, PublicRsaKey>` giữ thứ tự: khóa ký hiện hành đứng đầu, theo sau là các `verificationKeys`.
  - Nếu `verificationKeys` chứa `kid` đã tồn tại: so sánh `(modulus, publicExponent)`; giống thì bỏ qua (deduplicate), khác thì ném `IllegalStateException`.

- [ ] **Step 4: Chạy test và xác nhận đạt**

Run: `.\mvnw.cmd -B -pl services/identity test`
Expected: PASS toàn bộ module, gồm `RsaKeyRingTests` và các `@SpringBootTest` (giờ `RsaKeyRing` parse PEM thật từ `TestJwtProperties`).

- [ ] **Step 5: Commit**

```bash
git add services/identity/src/main/java/com/qflow/identity/application/PublicRsaKey.java services/identity/src/main/java/com/qflow/identity/application/JwksProvider.java services/identity/src/main/java/com/qflow/identity/infrastructure/security/PemKeyLoader.java services/identity/src/main/java/com/qflow/identity/infrastructure/security/RsaKeyRing.java services/identity/src/test/java/com/qflow/identity/infrastructure/security/RsaKeyRingTests.java
git commit -m "feat(identity): load RSA signing and verification key ring from PEM"
```

---

### Task 3: Port `AccessTokenIssuer` và `JwtIssuer` (`RS256`, claims, `Clock`)

**Files:**
- Create: `services/identity/src/main/java/com/qflow/identity/application/IssuedAccessToken.java`
- Create: `services/identity/src/main/java/com/qflow/identity/application/AccessTokenIssuer.java`
- Create: `services/identity/src/main/java/com/qflow/identity/infrastructure/security/JwtIssuer.java`
- Test: `services/identity/src/test/java/com/qflow/identity/infrastructure/security/JwtIssuerTests.java`

**Interfaces:**
- Consumes: `RsaKeyRing`, `JwtProperties`, `Clock`.
- Produces:
  - `public record IssuedAccessToken(String token, String keyId, UUID tokenId, Instant issuedAt, Instant expiresAt, long expiresInSeconds)` (package `application`).
  - `public interface AccessTokenIssuer { IssuedAccessToken issue(UUID userId, Set<Role> roles); }` (package `application`).
  - `@Component public class JwtIssuer implements AccessTokenIssuer` (package `infrastructure/security`).

- [ ] **Step 1: Viết test thất bại `JwtIssuerTests`** (unit test, không Spring, dùng `OutputCaptureExtension`)

Dùng `Clock.fixed(Instant.parse("2026-12-10T10:00:00.789Z"), ZoneOffset.UTC)` để kiểm luôn ca sub-second truncation.

Mọi decoder trong lớp test tạo qua helper để `exp` được so với clock cố định thay vì đồng hồ hệ thống:
```java
private static NimbusJwtDecoder decoderFor(RSAPublicKey key) {
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(key)
            .signatureAlgorithm(SignatureAlgorithm.RS256)
            .build();
    JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
    timestamps.setClock(CLOCK);
    decoder.setJwtValidator(timestamps);
    return decoder;
}
```

```java
@Test
void issuesRs256TokenWithRequiredClaimsAndExactTtl(CapturedOutput output) { // UT-03, Review Focus 1 & 3
    // issue(userId, Set.of(Role.ORGANIZER, Role.ATTENDEE))
    // assertThat(issued.keyId()).isEqualTo("key-a");
    // assertThat(issued.expiresInSeconds()).isEqualTo(600L);
    // assertThat(issued.issuedAt()).isEqualTo(Instant.parse("2026-12-10T10:00:00Z"));
    // assertThat(issued.expiresAt()).isEqualTo(Instant.parse("2026-12-10T10:10:00Z"));
    // verify bằng decoderFor(keyA.publicKey())
    // kiểm headers: alg == "RS256", kid == "key-a"
    // kiểm claims: sub == userId.toString(), iss, aud == ["qflow-api"], jti == issued.tokenId().toString(),
    // iat == 2026-12-10T10:00:00Z, exp == 2026-12-10T10:10:00Z, roles == ["ATTENDEE", "ORGANIZER"]
    // assertThat(output.getAll()).doesNotContain(issued.token());
}

@Test
void generatesUniqueJtiPerToken() {
    // phát hành 2 token liên tiếp -> jti và chuỗi token khác nhau
}

@Test
void tokenSignedWithKeyACannotBeVerifiedWithKeyB() { // UT-04
    // decoderFor(keyA.publicKey()).decode(issued.token()) thành công (đối chứng: token còn hạn theo CLOCK)
    // decoderFor(keyB.publicKey()).decode(issued.token()) -> throws BadJwtException,
    // message chứa "signature" và không chứa "expired"
}

@Test
void rejectsAlgNoneAndHs256ConfusionTokensAgainstPublicKeyVerifier() { // Review Focus 4
    // tạo JWT với header {"alg":"none"} và JWT HS256 ký bằng keyA.publicKey().getEncoded(),
    // cả hai có iat/exp hợp lệ theo CLOCK
    // decoderFor(keyA.publicKey()).decode(...) -> throws JwtException, message không chứa "expired"
}

@Test
void rejectsNullUserIdOrEmptyRoles() {
    // null userId -> NullPointerException; empty roles -> IllegalArgumentException
}
```

- [ ] **Step 2: Chạy test và xác nhận thất bại**

Run: `.\mvnw.cmd -B -pl services/identity test -Dtest=JwtIssuerTests`
Expected: COMPILATION ERROR vì chưa có `JwtIssuer` và `AccessTokenIssuer`.

- [ ] **Step 3: Cài đặt `IssuedAccessToken`, `AccessTokenIssuer` và `JwtIssuer`**

Trong `JwtIssuer`:
- Tạo `NimbusJwtEncoder` từ `RSAKey` (chứa `publicKey`, `privateKey`, `keyID(kid)`, `KeyUse.SIGNATURE`, `JWSAlgorithm.RS256`) bọc trong `ImmutableJWKSet`.
- Trong `issue(UUID userId, Set<Role> roles)`:
  - Kiểm `userId != null`, `roles != null && !roles.isEmpty()`.
  - `Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);`
  - `Instant expiresAt = issuedAt.plus(properties.accessTokenTtl());`
  - `UUID jti = UUID.randomUUID();`
  - `List<String> roleNames = roles.stream().map(Role::name).sorted().toList();`
  - Ký với `JwsHeader.with(SignatureAlgorithm.RS256).keyId(keyRing.activeKeyId()).type("JWT").build()` và `JwtClaimsSet` (`issuer`, `audience`, `subject`, `id`, `issuedAt`, `expiresAt`, `claim("roles", roleNames)`).
  - Không log chuỗi token.

- [ ] **Step 4: Chạy test và xác nhận đạt**

Run: `.\mvnw.cmd -B -pl services/identity test`
Expected: PASS toàn bộ module, gồm `JwtIssuerTests`.

- [ ] **Step 5: Commit**

```bash
git add services/identity/src/main/java/com/qflow/identity/application/IssuedAccessToken.java services/identity/src/main/java/com/qflow/identity/application/AccessTokenIssuer.java services/identity/src/main/java/com/qflow/identity/infrastructure/security/JwtIssuer.java services/identity/src/test/java/com/qflow/identity/infrastructure/security/JwtIssuerTests.java
git commit -m "feat(identity): issue RS256 access tokens with kid and standard claims"
```

---

### Task 4: Endpoint `GET /.well-known/jwks.json`, `JwksControllerTests` và Integration Tests

**Files:**
- Create: `services/identity/src/main/java/com/qflow/identity/api/dto/RsaPublicJwk.java`
- Create: `services/identity/src/main/java/com/qflow/identity/api/dto/JwksResponse.java`
- Create: `services/identity/src/main/java/com/qflow/identity/api/JwksController.java`
- Create: `services/identity/src/test/java/com/qflow/identity/api/JwksControllerTests.java`
- Create: `services/identity/src/test/java/com/qflow/identity/api/JwksIntegrationTests.java`

**Interfaces:**
- Consumes: `JwksProvider.publicKeys()`.
- Produces:
  - `public record RsaPublicJwk(String kty, String use, String alg, String kid, String n, String e)` với `static RsaPublicJwk from(PublicRsaKey key)` dùng `Base64URL.encode(key.publicKey().getModulus()).toString()` và `Base64URL.encode(key.publicKey().getPublicExponent()).toString()`.
  - `public record JwksResponse(List<RsaPublicJwk> keys)` với `static JwksResponse from(List<PublicRsaKey> keys)`.
  - `@RestController public class JwksController` ánh xạ `@GetMapping(path = "/.well-known/jwks.json", produces = APPLICATION_JSON_VALUE)`.

- [ ] **Step 1: Viết test thất bại `JwksControllerTests` (`@WebMvcTest(JwksController.class)`)**

Import `IdentityExceptionHandler`, `IdentityErrorController`, `IdentityCorrelationFilter` và `@MockitoBean JwksProvider`.
```java
@Test
void returnsPublicKeysMatchingOpenApiRsaPublicJwkShape() throws Exception {
    // stub jwksProvider.publicKeys() trả 2 khóa ("key-2", "key-1")
    // GET /.well-known/jwks.json -> 200, application/json, header X-Correlation-Id
    // $.keys.length() == 2
    // $.keys[0] chỉ chứa đúng 6 key: kty="RSA", use="sig", alg="RS256", kid="key-2", n, e
    // $.keys[0].d, p, q, dp, dq, qi đều doesNotExist()
}
```

- [ ] **Step 2: Chạy `JwksControllerTests` và xác nhận thất bại**

Run: `.\mvnw.cmd -B -pl services/identity test -Dtest=JwksControllerTests`
Expected: COMPILATION ERROR vì chưa có `JwksController` và DTO.

- [ ] **Step 3: Cài đặt `RsaPublicJwk`, `JwksResponse`, `JwksController`**

`RsaPublicJwk` là Java `record` chỉ gồm 6 trường (`kty`, `use`, `alg`, `kid`, `n`, `e`), đảm bảo về mặt cấu trúc không bao giờ serialize thuộc tính private hay thừa trường so với `additionalProperties: false` trong OpenAPI.

- [ ] **Step 4: Chạy `JwksControllerTests` và xác nhận đạt**

Run: `.\mvnw.cmd -B -pl services/identity test -Dtest=JwksControllerTests`
Expected: PASS.

- [ ] **Step 5: Viết `JwksIntegrationTests`**

- Tạo `JwksIntegrationTests` (`@SpringBootTest(webEnvironment = RANDOM_PORT)`, `@ActiveProfiles("test")`, `@Testcontainers`, `postgres:16`). Lớp này không dùng `TestJwtProperties` mà tự cấp khóa:
  - Cấu hình qua `@DynamicPropertySource` hai cặp khóa `key-2` (active signing) và `key-1` (verification key):
    1. `jwksEndpointExposesOnlyPublicParametersAndExpectedKids` (SEC-20): gọi `GET /.well-known/jwks.json`, kiểm `200`, `X-Correlation-Id`, đúng `kid` `["key-2", "key-1"]`, mỗi JWK chỉ có `[kty, use, alg, kid, n, e]`, không có `d`/`p`/`q`/`dp`/`dq`/`qi`.
    2. `issuedAccessTokenVerifiesAgainstLiveJwksEndpointAndSupportsRetiredKey` (IT + Review Focus 5): gọi `accessTokenIssuer.issue(...)` cho user, xác minh JWT bằng `NimbusJwtDecoder.withJwkSetUri("http://localhost:" + port + "/.well-known/jwks.json").jwsAlgorithm(SignatureAlgorithm.RS256).build()` thành công và giữ nguyên `sub`, `roles`, `iss`, `aud`, `jti`; đồng thời ký một token bằng `key-1` (khóa cũ còn trong `verification-keys`) và xác nhận decoder qua endpoint live vẫn verify thành công.

- [ ] **Step 6: Chạy toàn bộ test module `identity`**

Run: `.\mvnw.cmd -B -pl services/identity test`
Expected: PASS toàn bộ UT và IT của `identity`.

- [ ] **Step 7: Commit**

```bash
git add services/identity/src
git commit -m "feat(identity): expose /.well-known/jwks.json and verify multi-key rotation"
```

---

### Task 5: Script tạo khóa dev, cấu hình local/CI/Compose, Bruno test và kiểm chứng cuối

**Files:**
- Create: `tools/keys/GenerateDevRsaKey.java`
- Modify: `.gitignore`
- Modify: `.env.example`
- Modify: `infra/compose/compose.yml`
- Modify: `docs/deployment/local-compose.md`
- Modify: `.github/workflows/ci.yml`
- Create: `api-tests/QFlow API Tests/identity/jwks/folder.yml`
- Create: `api-tests/QFlow API Tests/identity/jwks/01-jwks-public-keys.yml`

**Interfaces:**
- Produces:
  - Script `java tools/keys/GenerateDevRsaKey.java [--out-dir <dir>] [--kid <kid>] [--force]` (mặc định `--out-dir .local/keys`, tính từ thư mục hiện tại, chạy từ root repo) sinh `<dir>/jwt-signing.pem` (PKCS#8 2048-bit) và `<dir>/jwt-signing.pub.pem` (X.509 SPKI), đặt permission owner-only (`0600` trên POSIX), và từ chối ghi đè nếu không có `--force`.

- [ ] **Step 1: Tạo `tools/keys/GenerateDevRsaKey.java` và cập nhật `.gitignore`, `.env.example`**

- `tools/keys/GenerateDevRsaKey.java` dùng JDK 21 chuẩn (không cần `openssl` hay thư viện ngoài), mặc định ghi vào `.local/keys` (cùng thư mục với `.env.example`, Compose và tài liệu). Sau khi sinh, script in **đường dẫn tuyệt đối** của file private key cùng gợi ý gán `JWT_SIGNING_KEY_ID` và `JWT_SIGNING_PRIVATE_KEY` cho PowerShell và Bash, **không** in nội dung private key ra stdout.
- `.gitignore`: thêm `.local/`, `*.pem`, `*.key` (đã xác nhận repo hiện chưa có file `.pem`/`.key` nào trong Git).
- `.env.example`: thêm `JWT_ISSUER=https://identity.qflow.local`, `JWT_AUDIENCE=qflow-api`, `JWT_ACCESS_TOKEN_TTL=PT10M`, `JWT_SIGNING_KEY_ID=dev-rsa-1` và `IDENTITY_JWT_KEYS_DIR=../../.local/keys` (tính từ `infra/compose/compose.yml`, chỉ đường dẫn mẫu, không chứa bí mật). Không đặt `JWT_SIGNING_PRIVATE_KEY` dạng đường dẫn tương đối trong `.env.example`: Compose tự gán đường dẫn trong container, còn `.env` không được Spring đọc khi chạy `mvnw`, và `spring-boot:run` lấy thư mục làm việc là `services/identity` nên đường dẫn tương đối từ root sẽ sai. Ghi chú trong file rằng chạy local bằng `mvnw` cần export biến này với đường dẫn tuyệt đối.

- [ ] **Step 2: Cập nhật `infra/compose/compose.yml`, `docs/deployment/local-compose.md`, và `.github/workflows/ci.yml`**

- `infra/compose/compose.yml` (service `identity`): thêm env `JWT_ISSUER`, `JWT_AUDIENCE`, `JWT_ACCESS_TOKEN_TTL`, `JWT_SIGNING_KEY_ID`, `JWT_SIGNING_PRIVATE_KEY: /run/secrets/jwt/jwt-signing.pem` và mount `${IDENTITY_JWT_KEYS_DIR:-../../.local/keys}:/run/secrets/jwt:ro`.
- `docs/deployment/local-compose.md`:
  - Thêm bước chạy `java tools/keys/GenerateDevRsaKey.java` từ root trước `docker compose up` (nếu thiếu thư mục khóa, Docker tạo thư mục rỗng và `identity` fail-fast lúc khởi động).
  - Với `spring-boot:run`, thêm ví dụ PowerShell dùng đường dẫn tuyệt đối:
    ```powershell
    $env:JWT_SIGNING_KEY_ID = "dev-rsa-1"
    $env:JWT_SIGNING_PRIVATE_KEY = (Resolve-Path .local/keys/jwt-signing.pem).Path
    ```
  - Thêm đoạn ngắn về xoay khóa theo ADR-019: đưa public key mới vào `verification-keys` trước ít nhất một TTL cache JWKS, rồi mới chuyển khóa ký; giữ public key cũ trong `verification-keys` đến khi token cuối ký bằng nó hết hạn cộng clock skew.
- `.github/workflows/ci.yml` (bước `"Start PostgreSQL and Identity for Bruno"`): sinh khóa RSA 2048-bit tạm trong `$RUNNER_TEMP/qflow-bruno/jwt-signing.pem` bằng `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$RUNNER_TEMP/qflow-bruno/jwt-signing.pem"`, export `JWT_SIGNING_KEY_ID=ci-key-1` và `JWT_SIGNING_PRIVATE_KEY="$RUNNER_TEMP/qflow-bruno/jwt-signing.pem"` trước khi khởi chạy `identity-*.jar`.

- [ ] **Step 3: Thêm Bruno API test cho JWKS**

Tạo `api-tests/QFlow API Tests/identity/jwks/folder.yml` và `01-jwks-public-keys.yml`: gọi `GET {{identityBaseUrl}}/.well-known/jwks.json`, kiểm `200`, `body.keys` không rỗng, `keys[0]` có đúng 6 keys `[kty, use, alg, kid, n, e]`, `kty === 'RSA'`, `use === 'sig'`, `alg === 'RS256'`, và không có `d`, `p`, `q`, `dp`, `dq`, `qi` (collection script sẵn có kiểm `X-Correlation-Id`).

- [ ] **Step 4: Thử nghiệm script tạo khóa và kiểm tra không có private key trong Git**

Run:
1. `java tools/keys/GenerateDevRsaKey.java --out-dir "$env:TEMP\qflow-t05-key-test"`; chạy lại lệnh không có `--force` phải bị từ chối ghi đè; stdout không chứa `BEGIN PRIVATE KEY`.
2. Kiểm file `jwt-signing.pem` bắt đầu bằng `-----BEGIN PRIVATE KEY-----` và `jwt-signing.pub.pem` bắt đầu bằng `-----BEGIN PUBLIC KEY-----`, sau đó xóa thư mục `$env:TEMP\qflow-t05-key-test`.
3. `git ls-files "*.pem" "*.key"` -> rỗng; `git grep -n "BEGIN PRIVATE KEY"` -> không tìm thấy trong code hay config.

- [ ] **Step 5: Đối chiếu OpenAPI và chạy kiểm chứng toàn bộ như CI**

1. Đối chiếu `JwksResponse` / `RsaPublicJwk` và headers của `GET /.well-known/jwks.json` với `docs/api/openapi-phase1.yaml` (nếu khớp hoàn toàn thì không sửa spec).
2. Run: `.\mvnw.cmd -B spotless:check verify` -> Expected: `BUILD SUCCESS`.
3. Run: `python tools/skills/sync_skills.py --check` -> Expected: pass.

- [ ] **Step 6: Commit**

```bash
git add .gitignore .env.example tools/keys infra/compose/compose.yml docs/deployment/local-compose.md .github/workflows/ci.yml "api-tests/QFlow API Tests/identity/jwks"
git commit -m "chore(identity): add dev RSA key generator, compose/CI wiring, and JWKS Bruno test"
```

---

## Ngoài phạm vi T05

- `POST /api/v1/auth/login`, `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout` thuộc T06–T08.
- Spring Security filter chain (`spring-boot-starter-security` / `oauth2-resource-server`), tự verify JWT trong Identity, ánh xạ `ROLE_`, `/api/v1/users/me` và `@PreAuthorize` thuộc T09.
- Gateway JWKS client, cache TTL, giới hạn refetch khi `kid` lạ và verify JWT ở biên thuộc T11.
- Quét secret tự động toàn lịch sử Git trong CI (gitleaks) thuộc T16.
