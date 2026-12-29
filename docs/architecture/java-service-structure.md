# QFlow — Java Service Structure & Naming Standard

Áp dụng cho mọi service nghiệp vụ Spring MVC trong QFlow (`identity`, `hello` và các service từ Phase 2 trở đi) dưới package gốc `com.qflow.<service>`. Mục tiêu là mở bất kỳ service nào cũng lần được một luồng nghiệp vụ theo đường thẳng, nhìn tên file là biết ngay vai trò, tầng và phạm vi sử dụng.

Lý do chọn cấu trúc này nằm ở [ADR-023](../decisions/ADR-023-java-service-structure.md). Code có trước chuẩn áp dụng theo [mục 6](#6-chuyển-tiếp-cho-code-có-trước-chuẩn).

> **Ngoại lệ ở biên:** `services/gateway` (Spring Cloud Gateway WebFlux, không có domain và database) giữ cấu trúc nhẹ gồm `routing/`, `filter/`, `security/`, `error/`, `observability/`, `config/` theo [mục 7](#7-cấu-trúc-gateway).

## 1. Cây thư mục chuẩn (4 tầng + subpackage)

```text
com.qflow.<service>/
├── <Service>Application.java
├── api/                         # Tầng giao tiếp HTTP (driving adapter)
│   ├── <feature>/               # Nhóm theo tính năng/tài nguyên: auth/, jwks/, user/, admin/, organizer/
│   │   ├── <Feature>Controller.java
│   │   ├── <Action>Request.java
│   │   ├── <Resource>Response.java
│   │   └── ...                  # Helper HTTP gắn với feature (vd: RefreshTokenCookie)
│   ├── error/                   # Problem Details và xử lý lỗi HTTP toàn service
│   │   ├── <Service>ErrorController.java
│   │   ├── <Service>ExceptionHandler.java
│   │   └── <Service>ProblemDetails.java
│   └── validation/              # Bean Validation annotation, validator và deserializer dùng chung
├── application/                 # Điều phối nghiệp vụ và ranh giới transaction (@Service, @Transactional)
│   ├── usecase/
│   │   └── <feature>/           # Nhóm cùng tên feature với api/<feature>/
│   │       ├── <Verb><Noun>UseCase.java
│   │       ├── <Verb><Noun>Tx.java          # package-private khi cần tách transaction khỏi bước ngoài DB
│   │       └── Committed<Noun>.java         # record nội bộ giữa *UseCase và *Tx (package-private)
│   ├── port/                    # Mọi outbound port ngoài repository (interface)
│   └── result/                  # Record đầu vào/đầu ra công khai qua ranh giới api ↔ usecase ↔ port
├── domain/                      # Java thuần — không phụ thuộc framework
│   ├── <aggregate>/             # Nhóm theo aggregate/khái niệm: user/, token/, organizer/
│   │   ├── <Aggregate>.java
│   │   ├── <ValueObject>.java
│   │   ├── <StateOrRole>.java
│   │   ├── <Concept>Policy.java
│   │   └── <Aggregate>Repository.java       # Repository port gắn với aggregate
│   └── exception/               # Ngoại lệ nghiệp vụ (*Exception, unchecked)
├── infrastructure/              # Chi tiết kỹ thuật và cài đặt các port
│   ├── persistence/             # Entity persistence (*Entity) và adapter (Jpa*Repository / Jdbc*Repository)
│   ├── security/                # Cài đặt crypto, JWT, JWKS, key loader
│   ├── observability/           # Correlation filter, MDC, RequestCorrelation
│   └── messaging/               # Kafka producer/consumer, outbox adapter (khi service có event)
└── config/                      # @Configuration (*Config) và @ConfigurationProperties (*Properties)
```

Quy tắc chia nhỏ trong từng tầng:

- **`api/<feature>/`**: Để controller và request/response DTO ngay cùng package của feature để đọc trọn hợp đồng HTTP tại một chỗ. Chỉ tách thêm `api/<feature>/dto/` khi một feature vượt quá 8 file; không tạo một `api/dto/` chung cho toàn service.
- **`application/usecase/<feature>/`**: Mỗi nghiệp vụ một lớp `*UseCase`. Khi một use case cần làm việc ngoài transaction (ví dụ hash mật khẩu, ký JWT, dựng lỗi sau commit) thì tách phần DB sang `*Tx` và đặt **package-private** ngay cạnh `*UseCase` trong cùng `usecase/<feature>/`.
- **`application/port/` vs `domain/<aggregate>/`**: `<Aggregate>Repository` đặt ngay trong `domain/<aggregate>/` cạnh aggregate nó lưu trữ. Mọi outbound port khác (crypto, token generator, JWT issuer, JWKS provider, HTTP client, event publisher) gom tập trung trong `application/port/`.
- **Service nhỏ / Phase 0**: Chỉ tạo subpackage khi thực sự có file; không tạo thư mục rỗng nếu chưa có lớp thuộc tầng đó.

## 2. Chiều phụ thuộc và đóng gói

```text
api            ──▶ application, domain (chỉ model, value object, enum, policy, exception)
application    ──▶ domain
infrastructure ──▶ application (port, result), domain
config ──▶ nối bean và bind properties giữa các tầng (không chứa logic nghiệp vụ)
```

- **`domain/` thuần Java**: Cấm import `org.springframework.*`, `jakarta.*`, `org.hibernate.*`, `tools.jackson.*`, `com.fasterxml.*`, `api.*`, `application.*`, `infrastructure.*`, `config.*`.
- **`application/` độc lập giao thức và hạ tầng**: Được dùng Spring core/transaction (`@Service`, `@Transactional`), `domain/*`, `config/*Properties`. Cấm import `api.*` (không biết HTTP status, header, cookie, `ResponseEntity`) và cấm import `infrastructure.*`.
- **`api/` là biên mỏng**: Gọi nghiệp vụ qua `application/usecase/*` (hoặc `application/port/*` chỉ đọc không có logic nghiệp vụ như `JwksProvider`) và bắt `domain/exception/*` để chuyển thành Problem Details.
  - Được đọc domain model, value object, enum và policy để ánh xạ response hoặc validate đầu vào, ví dụ `RegisterResponse.from(User)`, `EmailConstraintValidator` dùng `Email`. Không gọi method chuyển trạng thái của aggregate và không trả thẳng domain model làm response body.
  - Cấm dùng `*Repository`, `*Entity` và mọi lớp khác trong `infrastructure/`. Ngoại lệ duy nhất: `api/error/` được dùng `infrastructure/observability/RequestCorrelation` để đưa correlation ID vào Problem Details.
- **`infrastructure/` cài đặt port**: Triển khai interface trong `domain/<aggregate>/*Repository` và `application/port/*`. Cấm import `api.*`.
- **Mức truy cập (visibility)**: Mặc định để **package-private** cho `*Tx`, record giao tiếp nội bộ giữa `*UseCase` và `*Tx`, factory/helper nội bộ của `*Entity` và lớp test JUnit. Chỉ để `public` những gì thực sự là hợp đồng xuyên package.

**Kiểm tra tự động:** `ArchitectureTest` ở package gốc trong `src/test/java` dùng ArchUnit để chặn vi phạm chiều phụ thuộc khi chạy `mvnw verify`. Mẫu nằm ở [Identity](../../services/identity/src/test/java/com/qflow/identity/ArchitectureTest.java). Service mới thêm test này từ PR đầu tiên. Gateway có `ArchitectureTest` riêng theo [mục 7](#7-cấu-trúc-gateway). Khi đổi rule ở mục này, sửa test trong cùng PR.

## 3. Quy ước đặt tên bắt buộc

Nhìn tên file phải nhận ra ngay tầng, kiểu Java và vai trò:

| Vai trò | Package | Kiểu Java | Quy ước tên | Ví dụ chuẩn | Tránh |
| --- | --- | --- | --- | --- | --- |
| HTTP Controller | `api/<feature>` | `class` | `<Feature>Controller` | `AuthController`, `JwksController`, `AdminUserController` | `AuthApi`, `AuthEndpoint` |
| HTTP Request DTO | `api/<feature>` | `record` | `<Action>Request` | `RegisterRequest`, `LoginRequest`, `UpdateRolesRequest` | `LoginDto`, `LoginInput` |
| HTTP Response DTO | `api/<feature>` | `record` | `<Resource>Response` *(khớp schema OpenAPI)* | `RegisterResponse`, `SessionResponse`, `JwksResponse` | Dùng `LoginResponse` cho `/refresh` |
| Helper HTTP theo feature | `api/<feature>` | `final class` | Danh từ nêu rõ đối tượng | `RefreshTokenCookie` | `CookieUtil`, `AuthHelper` |
| Validation / Codec | `api/validation` | `@interface` / `class` | `Valid*`, `*ConstraintValidator`, `*Deserializer` | `ValidEmail`, `StrictStringDeserializer` | Nhét deserializer vào `dto/` |
| Xử lý lỗi HTTP | `api/error` | `class` / `record` | `<Service>ExceptionHandler`, `<Service>ErrorController`, `<Service>ProblemDetails` | `IdentityExceptionHandler` | Đặt tên không đồng bộ giữa các service |
| Use Case (entry point) | `application/usecase/<feature>` | `class` (`@Service`) | `<ĐộngTừ><DanhTừ>UseCase` | `RegisterUserUseCase`, `LoginUseCase`, `RefreshTokenUseCase`, `LogoutUseCase` | `Authenticate`, `RefreshSession`, `RegisterUser` *(thiếu hậu tố)* |
| Transaction helper nội bộ | `application/usecase/<feature>` | `class` (`@Service`, package-private) | `<NghiệpVụ>Tx` | `LoginTx`, `RefreshTx` | `LoginTransactions` *(public, dễ nhầm UseCase)* |
| Kết quả nội bộ từ `*Tx` | `application/usecase/<feature>` | `record` (package-private) | `Committed<Noun>` hoặc `<NghiệpVụ>TxResult` | `CommittedSession` | `StartedSession` public ở `application/` |
| Kết quả công khai qua tầng | `application/result` | `record` | `<Noun>Result` / `<PastParticiple><Noun>` / `<Resource>` | `AuthenticatedSession`, `IssuedAccessToken`, `GeneratedRefreshToken`, `PublicRsaKey` | Trộn lẫn với UseCase và Port |
| Outbound Port *(ngoài repo)* | `application/port` | `interface` | `<DanhTừVaiTrò>` *(không tiền tố `I*`)* | `PasswordHasher`, `RefreshTokenGenerator`, `AccessTokenIssuer`, `JwksProvider` | Rải nửa ở `domain/`, nửa ở `application/` |
| Domain Model / Aggregate | `domain/<aggregate>` | `class` hoặc `record` | Danh từ nghiệp vụ thuần | `User`, `RefreshToken`, `OrganizerProfile` | `UserModel`, `UserDomain`, `UserEntity` |
| Value Object | `domain/<aggregate>` | `record` | Danh từ nghiệp vụ | `Email` | `EmailVo`, `EmailDto` |
| Domain Enum | `domain/<aggregate>` | `enum` | Danh từ trạng thái hoặc vai trò | `UserStatus`, `Role`, `RefreshTokenState` | Thêm hậu tố `*Enum` |
| Domain Policy thuần | `domain/<aggregate>` | `final class` | `<Concept>Policy` | `PasswordPolicy` | `PasswordValidator` *(dễ nhầm Bean Validation)* |
| Repository Port | `domain/<aggregate>` | `interface` | `<Aggregate>Repository` | `UserRepository`, `RefreshTokenRepository` | `UserRepo`, `UserDao` |
| Domain Exception | `domain/exception` | `class extends RuntimeException` | `<LýDoNghiệpVụ>Exception` | `EmailAlreadyRegisteredException`, `InvalidCredentialsException`, `InvalidRefreshTokenException` | `AuthError`, `BadRequestException` |
| Persistence Entity | `infrastructure/persistence` | `class` (`@Entity` / `@Table`) | `<Aggregate>Entity` | `UserEntity`, `RefreshTokenEntity` | Đặt trùng tên `User`, `RefreshToken` |
| Repository Adapter | `infrastructure/persistence` | `class` (`@Repository`) | `Jpa<Aggregate>Repository` / `Jdbc<Aggregate>Repository` | `JpaUserRepository`, `JpaRefreshTokenRepository` | `UserRepositoryImpl` |
| Adapter kỹ thuật / bảo mật | `infrastructure/security` | `class` (`@Component`) | `<CôngNghệ><VaiTrò>` | `BcryptPasswordHasher`, `JwtIssuer`, `SecureRefreshTokenGenerator`, `RsaKeyRing` | `SecurityUtil`, `CryptoHelper` |
| Cấu hình & thuộc tính | `config` | `class` / `record` | `<Nhóm>Config`, `<Nhóm>Properties` | `AuthConfig`, `AuthProperties`, `JwtConfig`, `JwtProperties`, `TimeConfig` | Rải trong `infrastructure/` |
| Kiểm thử | `src/test/java` *(mirror 1-1)* | `class` (package-private) | Unit thuần: `<Class>Test`; Spring slice/IT: `<Feature><Layer>Tests` | `RefreshTokenTest`, `LoginUseCaseTest`, `AuthControllerTests`, `JpaRefreshTokenRepositoryTests`, `RefreshIntegrationTests` | Đặt sai package với lớp được test |

## 4. Đường đọc chuẩn cho một luồng nghiệp vụ

Mọi luồng HTTP trong service nghiệp vụ đọc theo đúng một chiều cố định từ trên xuống:

1. `api/<feature>/<Feature>Controller` — nhận request/cookie, gọi đúng một `*UseCase`, ánh xạ kết quả sang `*Response` và header/cookie.
2. `application/usecase/<feature>/*UseCase` — kiểm tra biên đầu vào ngoài DB, gọi `*Tx` để commit thay đổi, chạy bước hậu commit (ký JWT, ghi log) và trả record trong `application/result/`.
3. `domain/<aggregate>/` — chứa luật bất biến, chuyển trạng thái và định nghĩa `*Repository`; `domain/exception/` chứa lỗi nghiệp vụ.
4. `infrastructure/persistence/` và `infrastructure/security/` — cài đặt cụ thể cho repository và các port trong `application/port/`.

Ví dụ đọc luồng Refresh trong `services/identity`:
`api/auth/AuthController` → `application/usecase/auth/RefreshTokenUseCase` + `RefreshTx` → `domain/token/RefreshToken` + `RefreshTokenRepository` → `infrastructure/persistence/JpaRefreshTokenRepository` & `infrastructure/security/JwtIssuer`.

## 5. Các mẫu cần tránh

- **Xả file phẳng** vào `application/` hoặc `domain/` khiến use case, port, record nội bộ, enum và exception trộn chung một thư mục.
- **Tạo `api/dto/` chung toàn service** khiến DTO của Auth, JWKS, User, Admin, Organizer bị trộn lẫn và tách rời khỏi controller sở hữu.
- **Đặt tên use case không có hậu tố `*UseCase`** (`Authenticate`, `RefreshSession`, `RegisterUser`) làm lẫn lộn giữa use case, domain service và record.
- **Để `*Tx` hoặc record nội bộ của transaction ở mức `public`**, cho phép controller hoặc module khác gọi tắt bỏ qua `*UseCase`.
- **Gộp refactor di chuyển/đổi tên hàng loạt vào chung PR tính năng**: khi chuẩn hóa cấu trúc cho service đã có sẵn nhiều file, tách thành một PR `refactor(<service>)` riêng để giữ diff dễ review và không làm nhiễu lịch sử tính năng.

## 6. Chuyển tiếp cho code có trước chuẩn

| Phạm vi | Áp dụng |
| --- | --- |
| Service mới từ Phase 2 | Toàn bộ chuẩn ngay từ PR đầu tiên |
| `identity` | Đã áp dụng toàn bộ chuẩn (subpackage, tên, mức truy cập và chiều phụ thuộc đều được kiểm bằng `ArchitectureTest`) |
| `hello` | Giữ cấu trúc hiện có cho đến khi có PR `refactor(hello)` riêng |
| `gateway` | Đã áp dụng [mục 7](#7-cấu-trúc-gateway), kiểm bằng `ArchitectureTest` |

Trong thời gian một service cũ chưa chạy PR refactor:

- File mới đặt cạnh file cùng vai trò và theo cách đặt tên đang có trong service đó. Không trộn hai cấu trúc trong một service.
- Chiều phụ thuộc ở mục 2 vẫn bắt buộc. Các quy tắc về subpackage, tên và mức `package-private` áp dụng khi PR refactor của service đó được merge.
- Khi review, không báo lỗi các điểm chưa áp dụng ở trên.
- PR refactor chỉ di chuyển, đổi tên và chỉnh mức truy cập, không đổi hành vi hay hợp đồng HTTP. PR này bổ sung vào `ArchitectureTest` các rule về subpackage, tên và mức truy cập. Sau khi merge, cập nhật bảng trên.

## 7. Cấu trúc Gateway

`services/gateway` nằm ở biên, không có domain, use case hay database, nên không dùng bốn tầng ở mục 1. Lớp trong `com.qflow.gateway` nằm ở một trong sáu package sau, trừ `GatewayApplication`. Chỉ tạo package khi có lớp thuộc về nó.

| Package | Chứa | Được phụ thuộc vào package Gateway khác |
| --- | --- | --- |
| `routing/` | Route hoặc predicate viết bằng Java. Route hiện khai báo ở `application.yaml` nên chưa có lớp main; test route đặt ở đây | Mọi package |
| `filter/` | `GlobalFilter`, `GatewayFilter`, `WebFilter` sửa request hoặc response. Tên `*Filter` | `security`, `observability`, `config` |
| `security/` | Lấy khóa và verify token | `observability`, `config` |
| `error/` | Dựng Problem Details. Handler tên `Gateway*Handler` | `security`, `observability` |
| `observability/` | Correlation ID, log request. `WebFilter` tên `Gateway*Filter` | Không |
| `config/` | `*Config`, `*Properties` | Mọi package |

- `config` và `security` được phụ thuộc hai chiều: lớp verify token đọc `*Properties`, còn `*Config` tạo bean cho lớp đó.
- Filter báo lỗi bằng `Mono.error(...)`, không gọi thẳng lớp trong `error/`.
- Quy tắc đặt tên và mirror test ở mục 3 vẫn áp dụng cho các vai trò có trong Gateway.
