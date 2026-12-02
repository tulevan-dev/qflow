# QFlow Date & Time Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Mục tiêu** — Chuẩn hóa timezone UTC cho Gateway, Hello, Identity, PostgreSQL và các container QFlow hiện tại, rồi đưa quy ước timestamp vào các task trước Phase 3.

**Thiết kế** — Cố định timezone khi khởi động JVM và Docker, đặt mặc định UTC ở PostgreSQL và kiểm tra bằng kết nối JDBC thực. Giữ múi giờ địa phương ở biên nhập và hiển thị. [Chuẩn thời gian QFlow](../../architecture/date-time-standard.md)

## Hiện trạng

- Parent POM dùng Java 21 và Spring Boot 4.1.2. Chỉ Identity đặt `-Duser.timezone=UTC` cho Surefire. Dockerfile Java và Compose chưa cấu hình UTC rõ ràng.
- Các cột thời điểm trong hai Flyway V1 của Hello và Identity đã dùng `TIMESTAMPTZ`. PostgreSQL image hiện cài `tzdata-legacy` để hỗ trợ cấu hình như `Asia/Saigon`.
- Lần kiểm tra ngày 02/12/2026, Windows dùng `SE Asia Standard Time`. `w32tm /query /status` báo `not synchronized` và `Local CMOS Clock`. Compose project `qflow` không có container đang chạy lúc kiểm tra, nên giá trị timezone thực tế của stack sẽ được đo khi rollout.

## 1. JVM và Docker

- [ ] Sửa [Dockerfile Java](../../../infra/compose/Dockerfile.java) để entrypoint runtime là `["java", "-Duser.timezone=UTC", "-jar", "/app/app.jar"]`. Gateway, Hello và Identity dùng chung Dockerfile này.
- [ ] Trong [Compose](../../../infra/compose/compose.yml), đặt `TZ: UTC` cho cả sáu service `gateway`, `hello`, `identity`, `postgres`, `redis` và `kafka`. Thêm `command: ["postgres", "-c", "timezone=UTC", "-c", "log_timezone=UTC"]` cho Postgres. Các tham số khởi động cũng có hiệu lực với volume hiện có.
- [ ] Đưa `-Duser.timezone=UTC` vào cấu hình Surefire dùng chung tại [parent POM](../../../pom.xml). Gỡ cấu hình riêng trùng lặp tại [Identity POM](../../../services/identity/pom.xml). Giữ cấu hình này ở JVM test thay vì đổi timezone toàn máy dev.
- [ ] Bổ sung [hướng dẫn chạy local](../../deployment/local-compose.md). Với IDE, đặt VM option `-Duser.timezone=UTC`. Khi chạy bằng Maven Wrapper, thêm đối số `"-Dspring-boot.run.jvmArguments=-Duser.timezone=UTC"` vào lệnh `spring-boot:run`. Khi chạy JAR trực tiếp, dùng `java -Duser.timezone=UTC -jar <app.jar>`.

## 2. PostgreSQL và dữ liệu hiện có

- [ ] Thêm `spring.datasource.hikari.connection-init-sql: "SET TIME ZONE 'UTC'"` vào cấu hình [Hello](../../../services/hello/src/main/resources/application.yaml) và [Identity](../../../services/identity/src/main/resources/application.yaml). pgJDBC gửi timezone của JVM khi mở kết nối. Cấu hình Hikari áp dụng UTC cho từng kết nối mới trong pool. [pgJDBC 42.7.14](https://github.com/pgjdbc/pgjdbc/blob/REL42.7.14/pgjdbc/src/main/java/org/postgresql/core/v3/ConnectionFactoryImpl.java) · [HikariCP](https://github.com/brettwooldridge/HikariCP#configuration-knobs-baby)
- [ ] Mở phiên mới bằng tài khoản ứng dụng trên từng DB và chạy `SHOW TimeZone`, kỳ vọng `UTC`. Xác minh riêng trong test tích hợp qua `JdbcTemplate` trên datasource thật của mỗi service. Nếu phiên `psql` và JDBC cho kết quả khác nhau, kiểm `pg_settings.source`, cài đặt role/database và timezone lúc khởi động JVM.
- [ ] Giữ hai Flyway V1 và volume hiện có. Trên stack thử nghiệm, lưu epoch của một giá trị `TIMESTAMPTZ` trước khi đổi cấu hình, sau đó so lại epoch và xác nhận Flyway validate thành công. Nếu làm trên môi trường có dữ liệu cần giữ, thực hiện theo quy trình sao lưu và khôi phục của môi trường đó. Giữ `tzdata-legacy` trong lượt rollout này để các client cũ vẫn kết nối được.

## 3. Đồng hồ host và xác minh rollout

- [ ] Cấu hình timezone UTC trên máy triển khai do QFlow quản lý. Với máy Windows hiện tại, kiểm nguồn đồng bộ theo cấu hình Windows Time hoặc chính sách tổ chức, rồi chạy `w32tm /query /status`. Cần thấy nguồn đồng bộ hợp lệ và lần đồng bộ thành công. Với Linux dùng chrony, kiểm `chronyc tracking` và `chronyc sources -v`. Với Docker Desktop, đối chiếu giờ UTC trong container với host, nhất là sau sleep/resume. [Công cụ Windows Time](https://learn.microsoft.com/en-us/windows-server/networking/windows-time-service/windows-time-service-tools-and-settings)
- [ ] Từ gốc repo, chạy `.\mvnw.cmd -B spotless:check verify`, sau đó khởi động Compose theo [hướng dẫn local](../../deployment/local-compose.md). Kiểm `date +%z` trong các container, kỳ vọng `+0000`. Đối với Java, kiểm tham số `-Duser.timezone=UTC` trên dòng lệnh của Java PID 1 trong ba container. Đối với PostgreSQL, xác nhận `SHOW log_timezone` và `SHOW TimeZone` đều là `UTC`.
- [ ] Chạy smoke test Gateway `/hello`, health của Gateway và Identity, Flyway trên volume thử nghiệm trống và volume thử nghiệm đã có dữ liệu. Xác nhận không thay checksum Flyway hay thời điểm đã lưu. Nếu cấu hình mới gây lỗi khởi động, hoàn nguyên các thay đổi cấu hình và dựng lại service với volume cũ.

## 4. Áp dụng theo phase

- [ ] **Phase 1** — Khi triển khai login, token và khóa tạm, tiêm `Clock` ngay tại code xử lý nghiệp vụ và test sát ranh giới hết hạn. Khi API thật trả timestamp `date-time`, kiểm Jackson đang xuất chuỗi có `Z` trước khi quyết định thêm cấu hình serializer. Với `verifiedAt`, thêm mô tả UTC và ví dụ vào OpenAPI khi triển khai endpoint organizer. JWT NumericDate và TTL tính bằng giây theo hợp đồng hiện có. [OpenAPI Phase 1](../../api/openapi-phase1.yaml)
- [ ] **Phase 2** — Khi thêm Catalog, xác định trường thời điểm và trường múi giờ sự kiện trong schema và API. Thêm ca `19:30 Asia/Ho_Chi_Minh → 12:30Z` và ca DST nếu nhập lịch đa vùng. [Roadmap Phase 2](../../diagrams/16-roadmap/P02-phase-2.md)
- [ ] **Trước Phase 3** — Xác nhận contract Catalog cho frontend có timestamp UTC và Zone ID của địa điểm, rồi kiểm cùng sự kiện trên hai timezone trình duyệt. Mốc refresh của auth vẫn do backend quyết định. [Roadmap Phase 3](../../diagrams/16-roadmap/P03-phase-3.md)
