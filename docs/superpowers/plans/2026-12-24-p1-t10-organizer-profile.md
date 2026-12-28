# P1-T10 — Organizer profile: nộp hồ sơ, ADMIN duyệt và từ chối: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** ATTENDEE nộp được hồ sơ organizer, ADMIN khác duyệt hoặc từ chối, và role `ORGANIZER` chỉ xuất hiện cùng transaction với trạng thái `VERIFIED`.

**Architecture:** Thêm aggregate `OrganizerProfile` giữ state machine PH1-D16. Mọi thao tác ghi hồ sơ khóa hàng `users` của chủ hồ sơ trước, nên nộp, duyệt và từ chối cùng một hồ sơ luôn chạy lần lượt. Riêng duyệt lấy thêm advisory lock của T09 ở đầu transaction để hai ADMIN duyệt chéo nhau không deadlock.

**Tech Stack:** Java 21, Spring Boot 4.1.2, Spring Security 7 (đã cấu hình ở T09), JPA/Hibernate, PostgreSQL 16 (Testcontainers), JUnit 6, Mockito, ArchUnit, Bruno CLI 4.4.

**Spec:**
- [T10 trong 04-implementation-tasks](../../diagrams/phase-1-identity-gateway/04-implementation-tasks.md)
- [PH1-D16, PH1-D17](../../diagrams/phase-1-identity-gateway/02-flows.md) · [Data model và API, mục 11, 12](../../diagrams/phase-1-identity-gateway/03-data-api.md)
- [ADR-017](../../decisions/ADR-017-organizer-role.md)
- Operation `submitOrganizerProfile`, `getMyOrganizerProfile`, `listOrganizerProfiles`, `approveOrganizerProfile`, `rejectOrganizerProfile` trong [OpenAPI Phase 1](../../api/openapi-phase1.yaml)
- UT-09, IT-09, SEC-08, NEG-03, NEG-06, NEG-07, NEG-11 trong [05-testing](../../diagrams/phase-1-identity-gateway/05-testing.md)
- [Chuẩn cấu trúc service Java](../../architecture/java-service-structure.md) · [Chuẩn thời gian](../../architecture/date-time-standard.md)

**Nhánh:** `phase01/feature/organizer-profile`, tạo từ `develop` **sau khi** PR T09 được merge. Plan dùng `SecurityConfig`, `@SecuredWebSlice`, `lockAdminInvariant()`, `updateAccess()` và `UserNotFoundException` của T09.

## Quyết định của plan

### Theo tài liệu

| Vấn đề | Chọn | Nguồn |
|---|---|---|
| Thời điểm cấp `ORGANIZER` | Chỉ khi approve, cùng transaction với `VERIFIED` | ADR-017 |
| Nộp khi đang `PENDING` hoặc `VERIFIED` | 409 `invalid-state-transition` | NEG-06, bảng 12.3 |
| Nộp khi `REJECTED` | Cập nhật cùng hàng về `PENDING`, nhận `orgName` mới, xóa `rejection_reason` | PH1-D16 |
| Approve, reject khi không `PENDING` | 409 `invalid-state-transition` | NEG-07 |
| Nộp lần đầu và nộp lại | Đều 201 | OpenAPI |
| Danh sách | Mặc định `PENDING`, xếp theo `userId` tăng dần, `size` 1–100 | OpenAPI |

### Tài liệu chưa nói, plan chọn

| Vấn đề | Chọn | Lý do |
|---|---|---|
| ADMIN tự duyệt | **403** `forbidden`, kể cả khi hồ sơ không còn `PENDING` | ADR-017 cấm nhưng không nêu mã. OpenAPI mô tả 403 là "authenticated user cannot perform the operation"; 409 dành cho trạng thái hồ sơ. |
| ADMIN tự từ chối hồ sơ của mình | Cho phép | ADR-017 chỉ cấm duyệt. Tự từ chối không đem lại quyền gì. |
| Hai ADMIN duyệt chéo hồ sơ của nhau | Gọi `lockAdminInvariant()` trước khi khóa user | Ghi `verified_by` buộc PostgreSQL lấy khóa `KEY SHARE` trên hàng của ADMIN duyệt, trong khi lượt kia đang giữ `FOR UPDATE` hàng đó. Đã tái hiện `deadlock detected` trên PostgreSQL 16 với schema V1; có advisory lock thì cả hai commit. |
| Reject có cần advisory lock | Không | Không ghi `verified_by`, chỉ khóa một hàng user. |
| Hai request nộp đầu tiên cùng lúc | Khóa hàng `users` rồi mới đọc hồ sơ | Lượt sau thấy `PENDING` và nhận 409, không phải lỗi trùng khóa chính thành 500. |
| User không còn hoặc `DELETED` | Phía chủ tài khoản: 401 `invalid-token`. Phía ADMIN: 404 `not-found` | Giống `/users/me` và API admin của T09. |
| User `LOCKED` | Vẫn nộp được đến khi access token hết hạn, và vẫn được duyệt | Giống T09: quyền lấy từ token, và ADMIN đổi được role của user `LOCKED`. |
| Hồ sơ của user `DELETED` trong danh sách | Không hiện | Approve trả 404 nên ADMIN không thể xử lý dòng đó. |
| Kiểm quyền nộp hồ sơ | Filter chain và `@PreAuthorize("hasRole('ATTENDEE')")` | Như API admin ở T09: thiếu role phải nhận 403 trước khi body được validate. |
| Độ dài `orgName`, `reason` | Đếm theo Unicode code point trên giá trị gốc, lưu giá trị đã `strip()` | `maxLength` của OpenAPI và `VARCHAR(n)` của PostgreSQL đều đếm ký tự. `@Size` đếm UTF-16 nên sẽ từ chối nhầm 61–120 emoji. |
| Ký tự NUL và surrogate lẻ | 400 | PostgreSQL không lưu được NUL, không chặn thì thành 500. |
| HTML trong `orgName` | Lưu nguyên văn | Escape là việc của nơi hiển thị; sửa dữ liệu lúc lưu sẽ làm hỏng tên hợp lệ như `A & B`. |
| `verifiedAt` | Cắt tới microsecond trước khi lưu | Response approve phải bằng giá trị đọc lại từ `TIMESTAMPTZ`. |
| Phân trang | Đọc `size + 1` dòng để tính `hasNext`; offset kiểu `long` | Contract không có tổng số. `page` lớn nhất nhân 100 vượt `int`. |
| Migration | Không có | Bảng `organizer_profiles` ở V1 đã đủ. Bất biến giữa trạng thái và các cột kèm theo do domain giữ. |

### Rủi ro chấp nhận

- **Duyệt trên màn hình cũ.** ADMIN A từ chối, user nộp lại với tên khác, ADMIN B bấm approve trên trang chưa tải lại: tên mới được duyệt mà B chưa đọc. Contract không có version hay `If-Match`. Muốn chặn thì phải sửa OpenAPI trước.
- **ADMIN vừa bị hạ quyền** vẫn duyệt được đến khi token hết hạn, tối đa 10 phút 30 giây. Đây là hệ quả đã ghi ở T09.

## Global Constraints

- Thứ tự khóa toàn service: advisory lock → `users` → `organizer_profiles` → `refresh_tokens`.
- `findByIdForUpdate` phải là lần đọc đầu tiên của user đó trong transaction. Hồ sơ chỉ được đọc sau khi đã khóa user.
- Đọc `clock.instant()` một lần, sau khi có khóa.
- `userId` của người nộp và `actorId` của ADMIN chỉ lấy từ `sub` của JWT. Body không có hai trường này.
- Trường không có giá trị thì **vắng mặt** trong JSON (`verifiedBy`, `verifiedAt`, `rejectionReason`), không trả `null`.
- Lỗi là `application/problem+json`, có `X-Correlation-Id` khớp `correlationId`.
- Log `INFO` sau commit, không chứa `orgName`, `reason`, email hay token:
  - `"Organizer profile submitted userId={}"`
  - `"Organizer profile approved actorId={} userId={}"`
  - `"Organizer profile rejected actorId={} userId={}"`
- `*Tx` package-private. `ArchitectureTest` giữ nguyên và phải xanh.
- Mỗi lệnh `-Dtest=...` bên dưới chạy từ root với `-pl services/identity`. Test tích hợp cần Docker.

## Review Focus

1. Hai ADMIN đều có hồ sơ `PENDING` duyệt nhau cùng lúc: cả hai nhận 200, không ai nhận 500 vì deadlock (Task 5, `crossApprovalsDoNotDeadlock`).
2. Bấm nút nộp hai lần, hai request song song: một 201 và một 409 (Task 5, `concurrentSubmissionsCreateOneProfile`).
3. `orgName` chứa NUL, hoặc chỉ gồm khoảng trắng không ngắt (U+00A0): 400, không 500 và không lưu tên rỗng (Task 1 và Task 4).
4. `orgName` gồm 120 emoji: 201 (Task 1 và Task 4).
5. `page=2147483647&size=100`: 200 với danh sách rỗng, không 500 (Task 2 và Task 5).

## File Structure

Gốc `services/identity/src/main/java/com/qflow/identity/`. **(S)** là sửa file có sẵn.

| File | Trách nhiệm |
|---|---|
| `domain/organizer/OrganizerProfile.java` | Aggregate, state machine, bất biến giữa trạng thái và dữ liệu kèm theo |
| `domain/organizer/OrganizerStatus.java` | `PENDING, VERIFIED, REJECTED` |
| `domain/organizer/OrganizerTextPolicy.java` | Quy tắc văn bản của `orgName` và `reason` |
| `domain/organizer/OrganizerProfileRepository.java` | Repository port |
| `domain/exception/OrganizerProfileStateException.java` | 409 |
| `domain/exception/OrganizerProfileNotFoundException.java` | 404 |
| `domain/exception/OrganizerSelfApprovalException.java` | 403 |
| `domain/user/User.java` **(S)** | Thêm `grantOrganizer` |
| `domain/user/UserRepository.java` **(S)** | Chỉ sửa Javadoc của `lockAdminInvariant` |
| `infrastructure/persistence/OrganizerProfileEntity.java`, `JpaOrganizerProfileRepository.java` | Persistence |
| `application/usecase/organizer/` | `SubmitOrganizerProfileUseCase`, `SubmitOrganizerProfileTx`, `GetMyOrganizerProfileUseCase` |
| `application/usecase/admin/` | `ApproveOrganizerProfileUseCase`, `RejectOrganizerProfileUseCase`, `ReviewOrganizerProfileTx`, `ListOrganizerProfilesUseCase` |
| `application/result/OrganizerProfilePage.java` | Một trang hồ sơ |
| `api/organizer/` | `OrganizerController`, `OrganizerProfileRequest`, `OrganizerProfileResponse` |
| `api/admin/` | `AdminOrganizerController`, `RejectOrganizerRequest`, `OrganizerProfilePageResponse` |
| `api/validation/ValidOrganizerText.java`, `OrganizerTextConstraintValidator.java` | Nối `OrganizerTextPolicy` vào Bean Validation |
| `api/error/IdentityExceptionHandler.java` **(S)** | Map ba exception mới |
| `config/SecurityConfig.java` **(S)** | `POST /api/v1/organizers/profile` cần `ATTENDEE` |

Use case của ADMIN nằm trong `usecase/admin` vì chuẩn cấu trúc yêu cầu tên feature trùng với `api/<feature>`, dù T10 đề xuất gom hết vào `usecase/organizer`.

---

### Task 1: Domain — state machine, quy tắc văn bản, cấp role

**Files:**
- Create: `domain/organizer/{OrganizerProfile,OrganizerStatus,OrganizerTextPolicy}.java`, `domain/exception/{OrganizerProfileStateException,OrganizerSelfApprovalException}.java`
- Modify: `domain/user/User.java`
- Test: `domain/organizer/OrganizerProfileTest.java`, `domain/organizer/OrganizerTextPolicyTest.java`, `domain/user/UserTest.java`

**Interfaces — Produces:**

```java
public enum OrganizerStatus { PENDING, VERIFIED, REJECTED }

public final class OrganizerTextPolicy {
    public static final int ORG_NAME_MAX_CODE_POINTS = 120;
    public static final int REASON_MAX_CODE_POINTS = 500;
    public static boolean isValid(String value, int maxCodePoints);
}

@Getter @EqualsAndHashCode(of = "userId") @ToString(of = {"userId", "status"})
public final class OrganizerProfile {
    public OrganizerProfile(UUID userId, String orgName, OrganizerStatus status,
            UUID verifiedBy, Instant verifiedAt, String rejectionReason);
    public static OrganizerProfile submit(UUID userId, String orgName);
    public OrganizerProfile resubmit(String orgName);
    public OrganizerProfile approve(UUID adminId, Instant now);
    public OrganizerProfile reject(String reason);
}

public User grantOrganizer(Instant now);              // trong User
public OrganizerProfileStateException(String message);
public OrganizerSelfApprovalException();              // không tham số
```

- [ ] **Step 1: Viết `OrganizerTextPolicyTest`** với `max = 120`

| Test | Giá trị | Kết quả |
|---|---|---|
| `acceptsUpToMaxCodePoints` | `"a"`, `"  QFlow  "`, 120 chữ `a`, `"😀".repeat(120)` | `true` |
| `rejectsBlankOrTooLong` | `null`, `""`, `"   "`, `"\u00A0\u00A0"`, 121 chữ `a`, `"😀".repeat(121)` | `false` |
| `rejectsTextPostgresCannotStore` | `"a\u0000b"`, `"a\uD83D"` | `false` |

- [ ] **Step 2: Viết `OrganizerProfileTest`** (UT-09)

| Test | Khẳng định |
|---|---|
| `submitCreatesPendingWithStrippedName` | `submit(USER, "  QFlow Events ")` → `PENDING`, `orgName = "QFlow Events"`, ba trường còn lại `null` |
| `resubmitMovesRejectedToPending` | Từ `REJECTED`, `resubmit("New Name")` → `PENDING`, tên mới, `rejectionReason` `null` |
| `resubmitRequiresRejected` | `PENDING` và `VERIFIED` ném `OrganizerProfileStateException`, message `"An organizer profile is already pending or verified."` |
| `approveRecordsVerifier` | → `VERIFIED`, `verifiedBy = ADMIN`, `verifiedAt = NOW`, `rejectionReason` `null` |
| `rejectRecordsStrippedReason` | `reject(" Missing documents ")` → `REJECTED`, lý do `"Missing documents"`, `verifiedBy` và `verifiedAt` `null` |
| `reviewRequiresPending` | `approve` và `reject` từ `VERIFIED`, `REJECTED` ném `OrganizerProfileStateException`, message `"Organizer profile is not pending."` |
| `ownerCannotApproveOwnProfile` | `approve(USER, NOW)` ném `OrganizerSelfApprovalException` ở **cả ba** trạng thái |
| `ownerMayRejectOwnProfile` | `reject` không nhận người thực hiện; hồ sơ `PENDING` → `REJECTED` |
| `constructorRejectsInconsistentState` | `IllegalArgumentException` cho: `VERIFIED` thiếu `verifiedBy` hoặc `verifiedAt`; `REJECTED` thiếu lý do; `PENDING` có `verifiedBy` hoặc lý do; `orgName` không hợp lệ theo policy |

- [ ] **Step 3: Thêm vào `UserTest`**

| Test | Khẳng định |
|---|---|
| `grantOrganizerAddsRoleAndKeepsOthers` | `{ATTENDEE, MODERATOR}` → thêm `ORGANIZER`; `updatedAt = NOW`; email, hash, status, bộ đếm login giữ nguyên |
| `grantOrganizerIsNoOpWhenPresent` | Trả về đúng instance cũ (`isSameAs`) |

- [ ] **Step 4: Chạy, xác nhận đỏ**

Run: `.\mvnw.cmd -B -pl services/identity test "-Dtest=OrganizerProfileTest,OrganizerTextPolicyTest,UserTest"`
Expected: lỗi biên dịch vì các lớp chưa tồn tại.

- [ ] **Step 5: Viết domain theo Interfaces**

- `isValid`: không null; đếm bằng `codePointCount`; có ít nhất một code point mà cả `Character.isWhitespace` lẫn `Character.isSpaceChar` đều `false`; không có `\u0000`; không có surrogate lẻ (dùng `CharsetEncoder` như `PasswordPolicy`).
- `submit`, `resubmit`, `reject` gọi `strip()` rồi mới dựng object. Constructor kiểm lại bằng policy.
- `approve` kiểm tự duyệt **trước** trạng thái.
- `OrganizerSelfApprovalException` có message `"Organizer profiles must be approved by another administrator."`.
- `changeRoles` giữ nguyên: đường `PUT roles` vẫn không được đụng `ORGANIZER`.

- [ ] **Step 6: Chạy lại lệnh Step 4**

Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add services/identity
git commit -m "feat(identity): add organizer profile state machine"
```

---

### Task 2: Persistence

**Files:**
- Create: `domain/organizer/OrganizerProfileRepository.java`, `infrastructure/persistence/{OrganizerProfileEntity,JpaOrganizerProfileRepository}.java`
- Test: `infrastructure/persistence/JpaOrganizerProfileRepositoryTests.java`

**Interfaces:**
- Consumes: `OrganizerProfile`, `OrganizerStatus` (Task 1)
- Produces:

```java
public interface OrganizerProfileRepository {
    Optional<OrganizerProfile> findByUserId(UUID userId);

    /** Inserts or updates a profile. The current transaction must hold the owner's user row lock. */
    void save(OrganizerProfile profile);

    /** Returns profiles of accounts that are not DELETED, ordered by userId ascending. */
    List<OrganizerProfile> findByStatus(OrganizerStatus status, long offset, int limit);
}
```

- [ ] **Step 1: Viết `JpaOrganizerProfileRepositoryTests`** theo mẫu `JpaUserRepositoryTests` (`@DataJpaTest`, Testcontainers, `@Import` cả `JpaUserRepository`)

| Test | Khẳng định |
|---|---|
| `savesAndReadsEveryState` | Lưu rồi `flush`, `clear`, đọc lại đủ sáu trường cho `PENDING`, `VERIFIED`, `REJECTED`. Dùng `verifiedAt = 2026-12-24T12:00:00.123456Z` |
| `saveUpdatesExistingRow` | `REJECTED` → `resubmit` → `save`: bảng vẫn một hàng, `rejection_reason` là `NULL` |
| `findByUserIdReturnsEmptyWhenMissing` | `Optional.empty()` |
| `findByStatusFiltersSortsAndPages` | Năm user có UUID cố định chèn ngược thứ tự, 3 `PENDING`: `(PENDING, 0, 2)` trả hai id nhỏ nhất, `(PENDING, 2, 2)` trả id còn lại |
| `findByStatusSkipsDeletedAccounts` | User `DELETED` có hồ sơ `PENDING` không xuất hiện; user `LOCKED` có xuất hiện |
| `findByStatusAcceptsOffsetBeyondInt` | `(PENDING, 214_748_364_700L, 101)` trả danh sách rỗng |
| `saveRequiresTransaction` | Gọi với `Propagation.NOT_SUPPORTED` ném `IllegalTransactionStateException` |

- [ ] **Step 2: Chạy, xác nhận đỏ**

Run: `.\mvnw.cmd -B -pl services/identity test "-Dtest=JpaOrganizerProfileRepositoryTests"`
Expected: lỗi biên dịch.

- [ ] **Step 3: Viết entity và adapter**

- `OrganizerProfileEntity`: `@Id UUID userId`, cột theo V1, không map quan hệ sang `UserEntity`. Có `static from(OrganizerProfile)`, `apply(OrganizerProfile)`, `toDomain()` package-private.
- `save`: `Propagation.MANDATORY`; `find` rồi `apply`, không có thì `persist`.
- `findByStatus`: native query trả `OrganizerProfileEntity`, vì `setFirstResult` chỉ nhận `int`:

```sql
SELECT p.*
FROM organizer_profiles p
JOIN users u ON u.id = p.user_id
WHERE p.status = :status AND u.status <> 'DELETED'
ORDER BY p.user_id
LIMIT :limit OFFSET :offset
```

- [ ] **Step 4: Chạy lại lệnh Step 2**

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add services/identity
git commit -m "feat(identity): persist organizer profiles"
```

---

### Task 3: Use case và transaction

**Files:**
- Create: các lớp trong `application/usecase/organizer/`, bốn lớp mới trong `application/usecase/admin/`, `application/result/OrganizerProfilePage.java`, `domain/exception/OrganizerProfileNotFoundException.java`
- Modify: `domain/user/UserRepository.java` (Javadoc)
- Test: `application/usecase/organizer/{SubmitOrganizerProfileTxTest,SubmitOrganizerProfileUseCaseTest,GetMyOrganizerProfileUseCaseTest}.java`, `application/usecase/admin/{ReviewOrganizerProfileTxTest,ApproveOrganizerProfileUseCaseTest,RejectOrganizerProfileUseCaseTest,ListOrganizerProfilesUseCaseTest}.java`

**Interfaces:**
- Consumes: Task 1, Task 2; từ T09: `UserRepository.{lockAdminInvariant,findByIdForUpdate,findById,updateAccess}`, `UserNotFoundException`, `AccountUnavailableException`
- Produces:

```java
// usecase/organizer
public OrganizerProfile submit(UUID userId, String orgName);          // SubmitOrganizerProfileUseCase
public OrganizerProfile get(UUID userId);                             // GetMyOrganizerProfileUseCase
@Transactional OrganizerProfile submit(UUID userId, String orgName);  // SubmitOrganizerProfileTx

// usecase/admin
public OrganizerProfile approve(UUID actorId, UUID userId);                 // ApproveOrganizerProfileUseCase
public OrganizerProfile reject(UUID actorId, UUID userId, String reason);   // RejectOrganizerProfileUseCase
public OrganizerProfilePage list(OrganizerStatus status, int page, int size); // ListOrganizerProfilesUseCase
@Transactional OrganizerProfile approve(UUID actorId, UUID userId);         // ReviewOrganizerProfileTx
@Transactional OrganizerProfile reject(UUID userId, String reason);         // ReviewOrganizerProfileTx

// result
public record OrganizerProfilePage(List<OrganizerProfile> items, int page, int size, boolean hasNext) {}

public OrganizerProfileNotFoundException();  // message "Organizer profile was not found."
```

- [ ] **Step 1: Viết test cho transaction**, theo mẫu `ManageUserTxTest` (mock repository và `Clock`)

`SubmitOrganizerProfileTxTest`:

| Test | Khẳng định |
|---|---|
| `locksUserBeforeReadingProfile` | `inOrder`: `findByIdForUpdate` → `findByUserId` → `save` |
| `createsPendingProfileWhenMissing` | `save` nhận hồ sơ `PENDING` |
| `resubmitsRejectedProfile` | `save` nhận `PENDING` với tên mới |
| `openProfileIsRejected` | `PENDING`, `VERIFIED` → `OrganizerProfileStateException`, không `save` |
| `missingOrDeletedAccountIsUnavailable` | `AccountUnavailableException`, không đọc hồ sơ |

`ReviewOrganizerProfileTxTest`:

| Test | Khẳng định |
|---|---|
| `approveLocksInvariantThenUserThenReadsProfile` | `inOrder`: `lockAdminInvariant` → `findByIdForUpdate` → `findByUserId` → `clock.instant` → `save` → `updateAccess` |
| `approveVerifiesAndGrantsOrganizer` | Hồ sơ `VERIFIED`; user có `{ATTENDEE, ORGANIZER}`; clock `…00.123456789Z` cho `verifiedAt = …00.123456Z` |
| `selfApprovalChangesNothing` | `OrganizerSelfApprovalException`; không `save`, không `updateAccess` |
| `nonPendingApprovalChangesNothing` | `OrganizerProfileStateException`; không `save`, không `updateAccess` |
| `rejectSavesReasonWithoutTouchingUser` | `save` với `REJECTED`; không `updateAccess`, không `lockAdminInvariant` |
| `missingOrDeletedUserIsNotFound` | `UserNotFoundException` cho cả hai thao tác |
| `missingProfileIsNotFound` | `OrganizerProfileNotFoundException` cho cả hai thao tác |

- [ ] **Step 2: Viết test cho use case**

| Test | Khẳng định |
|---|---|
| `SubmitOrganizerProfileUseCaseTest.logsAfterCommitWithoutOrgName` | Đúng một dòng `Organizer profile submitted userId=<id>`; output không chứa `orgName` |
| `SubmitOrganizerProfileUseCaseTest.doesNotLogWhenTransactionFails` | Tx ném lỗi → không có dòng log |
| `ApproveOrganizerProfileUseCaseTest`, `RejectOrganizerProfileUseCaseTest` | Hai ca tương tự; log có `actorId`, `userId`; log reject không chứa `reason` |
| `GetMyOrganizerProfileUseCaseTest` | Có hồ sơ → trả về; không có → `OrganizerProfileNotFoundException`; user thiếu hoặc `DELETED` → `AccountUnavailableException` |
| `ListOrganizerProfilesUseCaseTest.requestsOneExtraRow` | `list(PENDING, 2, 20)` gọi `findByStatus(PENDING, 40L, 21)` |
| `ListOrganizerProfilesUseCaseTest.trimsExtraRow` | Nhận 21 dòng → 20 `items`, `hasNext = true`; nhận 20 dòng → `hasNext = false` |
| `ListOrganizerProfilesUseCaseTest.computesOffsetAsLong` | `list(PENDING, Integer.MAX_VALUE, 100)` gọi offset `214_748_364_700L` |

- [ ] **Step 3: Chạy, xác nhận đỏ**

Run: `.\mvnw.cmd -B -pl services/identity test "-Dtest=*OrganizerProfile*Test"`
Expected: lỗi biên dịch.

- [ ] **Step 4: Viết các lớp theo Interfaces**

- Kiểm hồ sơ và user qua method của domain, không so trạng thái trong `*Tx`.
- `approve` cắt giờ bằng `clock.instant().truncatedTo(ChronoUnit.MICROS)` và dùng cùng giá trị cho `profile.approve` lẫn `user.grantOrganizer`.
- Javadoc mới của `lockAdminInvariant`: nêu thêm rằng approve organizer dùng lock này để hai lượt duyệt chéo không deadlock qua khóa ngoại `verified_by`.

- [ ] **Step 5: Chạy lại lệnh Step 3, thêm `ArchitectureTest`**

Run: `.\mvnw.cmd -B -pl services/identity test "-Dtest=*OrganizerProfile*Test,ArchitectureTest"`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add services/identity
git commit -m "feat(identity): add organizer submission and review use cases"
```

---

### Task 4: HTTP API

**Files:**
- Create: các lớp trong `api/organizer/`, `api/admin/{AdminOrganizerController,RejectOrganizerRequest,OrganizerProfilePageResponse}.java`, `api/validation/{ValidOrganizerText,OrganizerTextConstraintValidator}.java`
- Modify: `api/error/IdentityExceptionHandler.java`, `config/SecurityConfig.java`, `src/main/resources/ValidationMessages.properties`
- Test: `api/organizer/OrganizerControllerTests.java`, `api/admin/AdminOrganizerControllerTests.java`

**Interfaces:**
- Consumes: use case ở Task 3; `@SecuredWebSlice`, `StrictStringDeserializer`
- Produces:

```java
public record OrganizerProfileRequest(String orgName) {}
public record RejectOrganizerRequest(String reason) {}

@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrganizerProfileResponse(UUID userId, String orgName, String status,
        UUID verifiedBy, Instant verifiedAt, String rejectionReason) {
    public static OrganizerProfileResponse from(OrganizerProfile profile);
}

public record OrganizerProfilePageResponse(
        List<OrganizerProfileResponse> items, int page, int size, boolean hasNext) {
    static OrganizerProfilePageResponse from(OrganizerProfilePage page);
}

public @interface ValidOrganizerText { int max(); /* message, groups, payload */ }
```

| Endpoint | Method | Trả về |
|---|---|---|
| `POST /api/v1/organizers/profile` | `OrganizerController.submit` | `ResponseEntity<OrganizerProfileResponse>` 201 |
| `GET /api/v1/organizers/profile/me` | `OrganizerController.me` | `OrganizerProfileResponse` |
| `GET /api/v1/admin/organizers` | `AdminOrganizerController.list` | `OrganizerProfilePageResponse` |
| `POST /api/v1/admin/organizers/{userId}/approve` | `AdminOrganizerController.approve` | `OrganizerProfileResponse` |
| `POST /api/v1/admin/organizers/{userId}/reject` | `AdminOrganizerController.reject` | `OrganizerProfileResponse` |

- [ ] **Step 1: Viết `OrganizerControllerTests`** theo mẫu `AdminUserControllerTests`

| Test | Khẳng định |
|---|---|
| `attendeeSubmitsProfile` | 201; body đúng ba khóa `userId`, `orgName`, `status`; use case nhận `sub` của JWT |
| `submitIgnoresClientSuppliedIdentityAndStatus` | Body thêm `userId`, `status: "VERIFIED"` → use case vẫn chỉ nhận `sub` và `orgName` |
| `invalidOrgNameReturns400` | Body `{}` và `orgName` lần lượt là `null`, `""`, `"   "`, `"\u00A0"`, 121 ký tự, `"a\u0000b"` (NUL viết dạng escape trong JSON) → 400 `validation-error`, đúng **một** phần tử `errors`, `field = orgName` |
| `nonStringOrgNameReturns400` | `{"orgName": 123}` → 400 |
| `acceptsMaxLengthEmojiName` | 120 emoji → 201 |
| `missingBodyOrWrongMediaType` | Body rỗng → 400; `text/plain` → 415 |
| `submitRequiresAttendeeBeforeValidation` | JWT chỉ có `ADMIN`, body `{}` → 403, use case không được gọi |
| `methodSecurityBlocksDirectSubmit` | Gọi thẳng `controller.submit` với user không có `ATTENDEE` ném `AccessDeniedException` |
| `missingTokenReturns401` | Cả `POST` và `GET me` |
| `anyRoleReadsOwnProfile` | `GET me` với JWT chỉ có `MODERATOR` → 200 |
| `rejectedProfileShowsReason` | Có `rejectionReason`, không có khóa `verifiedBy`, `verifiedAt` |
| `mapsDomainErrors` | `OrganizerProfileStateException` → 409 `invalid-state-transition`; `OrganizerProfileNotFoundException` → 404 `not-found`; `AccountUnavailableException` → 401 `invalid-token` |

- [ ] **Step 2: Viết `AdminOrganizerControllerTests`**

| Test | Khẳng định |
|---|---|
| `listUsesDefaults` | Không query → use case nhận `(PENDING, 0, 20)`; body đúng bốn khóa `items`, `page`, `size`, `hasNext` |
| `listPassesFilterAndPaging` | `status=REJECTED&page=3&size=100` → `(REJECTED, 3, 100)` |
| `invalidQueryReturns400` | `status=pending`, `status=OPEN`, `page=-1`, `page=abc`, `size=0`, `size=101` → 400, `errors[0].field` là tên tham số |
| `approveReturnsVerifiedProfile` | 200; `verifiedBy`, `verifiedAt = "2026-12-24T12:00:00.123456Z"`, không có `rejectionReason` |
| `rejectPassesReason` | 200; use case nhận `(actorId, userId, reason)` |
| `invalidReasonReturns400` | Body `{}` và `reason` lần lượt là `"  "`, 501 ký tự, `"a\u0000"`, số `123` → 400 |
| `invalidUserIdReturns400` | `/not-a-uuid/approve` và `/not-a-uuid/reject` |
| `attendeeIsForbiddenBeforeValidation` | Ba endpoint, input sai → 403, use case không được gọi |
| `methodSecurityBlocksDirectCall` | Gọi thẳng `controller.approve` với `ATTENDEE` → `AccessDeniedException` |
| `mapsDomainErrors` | `OrganizerSelfApprovalException` → 403 `forbidden`, `detail` là message của exception; `OrganizerProfileStateException` → 409; `UserNotFoundException` và `OrganizerProfileNotFoundException` → 404 |

- [ ] **Step 3: Chạy, xác nhận đỏ**

Run: `.\mvnw.cmd -B -pl services/identity test "-Dtest=OrganizerControllerTests,AdminOrganizerControllerTests"`
Expected: lỗi biên dịch.

- [ ] **Step 4: Viết API**

- `ValidOrganizerText`: `null` không hợp lệ, nên không cần thêm `@NotNull` và mỗi lỗi chỉ sinh một phần tử `errors`. Message lấy từ key `qflow.validation.organizer-text.message=must contain a visible character, valid Unicode, and at most {max} characters`.
- Hai request DTO dùng thêm `@JsonDeserialize(using = StrictStringDeserializer.class)` như `RegisterRequest`.
- `list`: `status` là `String` với `@Pattern(regexp = "PENDING|VERIFIED|REJECTED")` rồi `OrganizerStatus.valueOf`; `page` có `@Min(0)`; `size` có `@Min(1) @Max(100)`; mặc định qua `@RequestParam(defaultValue = ...)`.
- `AdminOrganizerController` có `@PreAuthorize("hasRole('ADMIN')")` ở class. `submit` có `@PreAuthorize("hasRole('ATTENDEE')")`; `me` không có.
- `SecurityConfig.protectedApi`: thêm `.requestMatchers(HttpMethod.POST, "/api/v1/organizers/profile").hasRole("ATTENDEE")` trước `anyRequest()`.
- `IdentityExceptionHandler`: thêm `OrganizerProfileNotFoundException` vào handler 404, `OrganizerProfileStateException` vào handler 409, và một handler 403 slug `forbidden` cho `OrganizerSelfApprovalException` với `detail` là message của exception.

- [ ] **Step 5: Chạy lại, thêm `ArchitectureTest` và `SecurityConfigTest`**

Run: `.\mvnw.cmd -B -pl services/identity test "-Dtest=OrganizerControllerTests,AdminOrganizerControllerTests,AdminUserControllerTests,ArchitectureTest,SecurityConfigTest"`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add services/identity
git commit -m "feat(identity): expose organizer profile endpoints"
```

---

### Task 5: Kiểm chứng trên PostgreSQL và chạy đua

**Files:**
- Test: `api/organizer/OrganizerIntegrationTests.java`

**Interfaces — Consumes:** năm endpoint ở Task 4. Cách dựng test theo `AdminUserIntegrationTests`: `RANDOM_PORT`, Testcontainers, `RestTestClient`, `loginAsAdmin`, `registerAndLogin`, `awaitStart`, `requestWaitsForAdvisoryLock`. `@BeforeEach` xóa `organizer_profiles` **trước** `users` vì có hai khóa ngoại.

- [ ] **Step 1: Viết test tuần tự**

| Test | Kịch bản và khẳng định |
|---|---|
| `approvalGrantsOrganizerOnNextToken` (IT-09) | Nộp → 201. ADMIN approve → 200. DB: `VERIFIED`, `verified_by` là ADMIN, role có `ORGANIZER`. Access token cũ không có `ORGANIZER`; sau refresh token mới có. `GET me` trả `verifiedAt` **bằng** response approve. |
| `secondApprovalConflicts` (NEG-07) | Approve lần hai → 409; `verified_by`, `verified_at` không đổi |
| `rejectedProfileCanBeResubmitted` | Reject → `GET me` có lý do, role không đổi. Nộp lại tên mới → 201 `PENDING`, không còn lý do. Approve → `VERIFIED` |
| `openProfileCannotBeSubmittedAgain` (NEG-06) | Nộp khi `PENDING` và khi `VERIFIED` → 409, `org_name` không đổi |
| `attendeeCannotReview` (SEC-08) | ATTENDEE approve chính mình → 403; hồ sơ vẫn `PENDING`, không có `ORGANIZER` |
| `adminCannotApproveOwnProfile` | ADMIN nộp rồi tự approve → 403, không có gì đổi. ADMIN khác approve → 200 |
| `unknownUserOrProfileReturns404` (NEG-11) | UUID lạ, user không có hồ sơ, user `DELETED` có hồ sơ: approve và reject đều 404 |
| `listPagesPendingProfiles` | 3 hồ sơ `PENDING`: `size=2` trả 2, `hasNext=true`; `page=1&size=2` trả 1, `hasNext=false`; `page=2147483647&size=100` trả 200 rỗng |
| `rolesEndpointStillCannotTouchOrganizer` | Sau approve, `PUT roles ["ATTENDEE"]` → 409; `["ATTENDEE","ORGANIZER","MODERATOR"]` → 200 |
| `logsReviewWithoutPersonalText` | Có ba dòng log ở Global Constraints; output không chứa tên tổ chức, lý do, email, token |

- [ ] **Step 2: Viết test rollback** (yêu cầu của ADR-017)

Tạo lỗi thật ở DB bằng constraint tạm, gỡ trong `finally`:

| Test | Constraint tạm | Khẳng định |
|---|---|---|
| `roleFailureRollsBackVerification` | `ALTER TABLE user_roles ADD CONSTRAINT ck_test_fail CHECK (role <> 'ORGANIZER')` | Approve → 500; hồ sơ vẫn `PENDING`, `verified_by` `NULL` |
| `verificationFailureRollsBackRole` | `ALTER TABLE organizer_profiles ADD CONSTRAINT ck_test_fail CHECK (status <> 'VERIFIED')` | Approve → 500; user không có `ORGANIZER` |

- [ ] **Step 3: Viết test chạy đua**

| Test | Kịch bản và khẳng định |
|---|---|
| `approvalWaitsForAdvisoryLock` | Transaction test giữ `pg_advisory_xact_lock(1009001)`; approve phải chờ (dùng `requestWaitsForAdvisoryLock`), nhả lock thì 200 |
| `crossApprovalsDoNotDeadlock`, `@RepeatedTest(10)` | ADMIN A và B đều có hồ sơ `PENDING`, duyệt nhau cùng lúc → cả hai 200, cả hai `VERIFIED` |
| `concurrentSubmissionsCreateOneProfile`, `@RepeatedTest(10)` | Hai request nộp đầu tiên của cùng user → đúng một 201 và một 409, một hàng trong DB |
| `approveRacingRejectHasOneWinner`, `@RepeatedTest(10)` | Hai ADMIN, một approve một reject → đúng một 200 và một 409; có `ORGANIZER` khi và chỉ khi hồ sơ `VERIFIED` |

- [ ] **Step 4: Chạy**

Run: `.\mvnw.cmd -B -pl services/identity test "-Dtest=OrganizerIntegrationTests"`
Expected: PASS. Test đỏ thì sửa code chính ở task sở hữu, không nới test.

- [ ] **Step 5: Thử phá code để chắc test bắt được lỗi**

Mỗi lần sửa một chỗ, chạy lại lệnh Step 4, rồi hoàn tác. `git diff -- services/identity/src/main` phải rỗng khi xong.

| Phá thử | Phải đỏ |
|---|---|
| Bỏ `lockAdminInvariant()` trong `approve` | `approvalWaitsForAdvisoryLock`; `crossApprovalsDoNotDeadlock` đỏ ở ít nhất một lượt |
| Bỏ `@Transactional` của `ReviewOrganizerProfileTx.approve` | Mọi ca approve thành công, vì `lockAdminInvariant` đòi transaction có sẵn |
| Thay `findByIdForUpdate` bằng `findById` trong submit | `concurrentSubmissionsCreateOneProfile` đỏ ở ít nhất một lượt |
| Bỏ kiểm tự duyệt trong domain | `adminCannotApproveOwnProfile` |

- [ ] **Step 6: Commit**

```bash
git add services/identity
git commit -m "test(identity): cover organizer review and races against PostgreSQL"
```

---

### Task 6: Bruno, tài liệu và kiểm chứng cuối

**Files:**
- Create trong `api-tests/QFlow API Tests/identity/`: `organizers/` (`folder.yml` với `seq: 10`, `01-submit-profile.yml`, `02-my-profile.yml`, `20-duplicate-submission.yml`, `21-my-profile-missing.yml`, `22-blank-org-name.yml`, `23-no-token.yml`), `admin/{23-list-organizers-attendee,24-approve-organizer-attendee,25-reject-organizer-attendee}.yml`
- Modify: `api-tests/README.md`, `docs/api/README.md`, `docs/api/openapi-phase1.yaml`, `docs/diagrams/phase-1-identity-gateway/03-data-api.md`

- [ ] **Step 1: Viết request Bruno**

Mỗi request cần token tự đăng ký và login trong `before-request` như `identity/users/01-current-user.yml`, để chạy riêng từng file được.

| Request | Kỳ vọng |
|---|---|
| `01` | 201, đúng ba khóa, `PENDING` |
| `02` | Nộp trong `before-request`, `GET me` → 200 `PENDING` |
| `20` | Nộp trong `before-request`, nộp lại → 409 `invalid-state-transition` |
| `21` | 404 `not-found` |
| `22` | `orgName: "   "` → 400 `validation-error`, `errors[0].field = orgName` |
| `23` | `POST` không token → 401 `invalid-token`, `www-authenticate` là `Bearer` |
| `admin/23`, `24`, `25` | ATTENDEE → 403 `forbidden` |

Bruno chưa có ca duyệt thành công vì chưa có cách tạo ADMIN ngoài SQL; `OrganizerIntegrationTests` phủ phần đó.

- [ ] **Step 2: Cập nhật tài liệu**

- `openapi-phase1.yaml`, chỉ sửa mô tả, không đổi schema:
  - `OrganizerProfileRequest.orgName` và `RejectOrganizerRequest.reason`: `Must contain at least one visible character (not only whitespace, control or format characters). Surrounding whitespace is removed. NUL and unpaired surrogates are rejected.`
  - `approveOrganizerProfile`: thêm `Returns 403 when the profile belongs to the caller.`
- `03-data-api.md` mục 11.3, thay hàng "ADMIN approve organizer" và thêm hai hàng:
  - Nộp hồ sơ: khóa hàng `users` → INSERT, hoặc UPDATE hồ sơ `REJECTED` về `PENDING`; hai lần nộp cùng lúc chỉ tạo một hồ sơ.
  - ADMIN approve: `pg_advisory_xact_lock` → khóa hàng `users` → UPDATE `organizer_profiles` + INSERT `user_roles ORGANIZER`; hồ sơ và role luôn khớp nhau, duyệt chéo không deadlock.
  - ADMIN reject: khóa hàng `users` → UPDATE `organizer_profiles` kèm lý do.
- `docs/api/README.md`: thêm năm endpoint vào danh sách Identity đã triển khai.
- `api-tests/README.md`: thêm hàng `identity/organizers`, bổ sung hàng `identity/admin`, đổi số tài khoản mỗi lần chạy từ 23 thành 31.

- [ ] **Step 3: Chạy Identity cục bộ và chạy Bruno** theo `api-tests/README.md`

Run từ `api-tests/QFlow API Tests`: `bru run -r identity --env local --exclude-tags planned`
Expected: 71/71 request pass (62 của T09, thêm 9).

- [ ] **Step 4: Kiểm chứng như CI từ root**

| Run | Expected |
|---|---|
| `.\mvnw.cmd -B spotless:check verify` | `BUILD SUCCESS` |
| `python tools/migrations/migration.py check --base origin/develop` | Pass, không có migration mới |
| `npx --yes @redocly/cli@2.12.0 lint --extends spec docs/api/openapi-phase0.yaml docs/api/openapi-phase1.yaml` | Không có lỗi |

- [ ] **Step 5: Commit**

```bash
git add -A api-tests docs
git commit -m "test(identity): add Bruno organizer coverage and update API docs"
```

---

## Tiêu chí hoàn thành

| Tiêu chí T10 | Bằng chứng |
|---|---|
| Nộp, approve → `VERIFIED` và có `ORGANIZER` | Task 5 `approvalGrantsOrganizerOnNextToken` |
| Approve lần hai → 409 | Task 5 `secondApprovalConflicts` |
| ATTENDEE gọi approve → 403 | Task 4 `attendeeIsForbiddenBeforeValidation`, Task 5 `attendeeCannotReview`, Bruno `admin/24` |
| Token cũ chưa có `ORGANIZER`, sau refresh có | Task 5 `approvalGrantsOrganizerOnNextToken` |
| Reject → `REJECTED`, nộp lại được | Task 5 `rejectedProfileCanBeResubmitted` |
| Không bao giờ có role khi hồ sơ chưa `VERIFIED` | Task 5: hai test rollback, `approveRacingRejectHasOneWinner` |
| Tách nhiệm vụ: không tự duyệt | Task 1 `ownerCannotApproveOwnProfile`, Task 5 `adminCannotApproveOwnProfile` |

## Ngoài phạm vi T10

- Thu hồi `ORGANIZER` hoặc hủy `VERIFIED`: ADR-017 để cho workflow riêng.
- Sửa `orgName` sau khi đã duyệt: contract chưa có endpoint.
- Lệnh bootstrap ADMIN đầu tiên (ADR-021).
- Verify JWT và route Identity ở Gateway (T11, T12).
- Kiểm organizer đã `VERIFIED` khi submit sự kiện (Phase 2).
