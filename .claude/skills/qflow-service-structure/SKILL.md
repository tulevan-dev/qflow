---
name: qflow-service-structure
description: Tổ chức package 4 tầng, đặt tên class/record/interface/enum hoặc rà soát cấu trúc module Java QFlow khi tạo mới, mở rộng tính năng hoặc refactor.
---

# Cấu trúc service Java QFlow

1. Đọc [chuẩn cấu trúc service Java](../../../docs/architecture/java-service-structure.md) trước khi thêm package, class, record, interface, enum hoặc refactor một service nghiệp vụ Spring MVC. Riêng `services/gateway` (WebFlux ở biên) giữ cấu trúc nhẹ `routing/`, `filter/`, `security/`, `error/`, `observability/`, `config/` theo mục 7 của chuẩn, có `ArchitectureTest` riêng. `identity` đã áp dụng toàn bộ chuẩn (có `ArchitectureTest` kiểm tự động). Với `hello`, đọc mục 6 của chuẩn trước: khi PR refactor riêng chưa merge, giữ package và tên hiện có, chỉ áp dụng chiều phụ thuộc ở bước 4.
2. Chia đúng 4 tầng kèm subpackage rõ vai trò:
   - `api/<feature>/`, `api/error/`, `api/validation/` (không gom chung `api/dto/` toàn service).
   - `application/usecase/<feature>/`, `application/port/`, `application/result/` (không xả phẳng vào `application/`).
   - `domain/<aggregate>/` (kèm `<Aggregate>Repository`), `domain/exception/` (không xả phẳng vào `domain/`).
   - `infrastructure/persistence/`, `infrastructure/security/`, `infrastructure/observability/`, `infrastructure/messaging/` và `config/`.
3. Tuân thủ quy ước đặt tên và mức đóng gói trong bảng chuẩn:
   - Use case mang hậu tố `*UseCase`; helper tách transaction đặt **package-private** dạng `*Tx` cùng record nội bộ (`Committed*` / `*TxResult`) ngay trong `application/usecase/<feature>/`.
   - Mọi outbound port ngoài repository gom tập trung vào `application/port/`.
   - Response DTO khớp tên schema OpenAPI (ví dụ `SessionResponse` dùng chung cho login và refresh, không tái sử dụng tên `LoginResponse` cho `/refresh`).
4. Giữ chiều phụ thuộc một chiều: `domain/` thuần Java (không import Spring, JPA, Jackson); `application/` không import `api/` hay `infrastructure/`; `api/` được đọc domain model, value object, enum và policy nhưng không dùng repository, persistence entity hay lớp khác trong `infrastructure/`. Ngoại lệ duy nhất là `api/error/` dùng `RequestCorrelation`.
5. Mirror package trong `src/test/java` 1-1 với `src/main/java` (`*Test` cho unit test thuần, `*Tests` cho Spring slice / integration test). Với đợt refactor cấu trúc lớn trên service hiện có, tách riêng khỏi PR tính năng và chạy kiểm chứng CI đầy đủ (`.\mvnw.cmd -B spotless:check verify`).
