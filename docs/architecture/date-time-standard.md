# QFlow — Date & Time Standard

Áp dụng cho Java services, PostgreSQL, Docker, hợp đồng API và frontend QFlow. Timestamp biểu diễn một thời điểm duy nhất. Giờ địa phương dùng múi giờ của người dùng hoặc địa điểm sự kiện, tùy theo nghiệp vụ.

| Lớp | Quy ước |
| --- | --- |
| Hệ điều hành triển khai | Timezone mặc định UTC. Máy dev có thể giữ giờ địa phương để sử dụng hằng ngày. |
| JVM | `-Duser.timezone=UTC` cho các service, JVM chạy test và cấu hình chạy local. |
| Docker | `TZ=UTC` cho các container của stack. Đồng hồ lấy từ host hoặc VM chạy Docker. |
| Phiên PostgreSQL | `TimeZone=UTC`, xác minh trên kết nối ứng dụng và kết nối quản trị. |
| Timestamp PostgreSQL | `TIMESTAMPTZ` cho mọi thời điểm trên dòng thời gian. |
| Timestamp Java | `java.time.Instant` trong domain và DTO cho các trường thời điểm. |
| JSON API | Chuỗi ISO 8601 theo UTC với hậu tố `Z`, ví dụ `2026-12-02T12:30:00Z`. OpenAPI dùng `type: string` và `format: date-time`. |
| Múi giờ người dùng và sự kiện | IANA Zone ID như `Asia/Ho_Chi_Minh`, biểu diễn bằng `ZoneId` trong Java. |
| Đồng bộ đồng hồ | NTP ở host hoặc lớp hạ tầng quản lý đồng hồ VM. |
| Unit test | Tiêm `Clock` và dùng `Clock.fixed()` cho logic phụ thuộc thời điểm hiện tại. |

## Chọn kiểu dữ liệu và nguồn thời gian

- Dùng `Instant` và `TIMESTAMPTZ` cho thời điểm tạo, cập nhật, mở bán, bắt đầu sự kiện, hết hạn và khóa tài khoản. PostgreSQL lưu thời điểm và hiển thị theo timezone của phiên. Nếu nghiệp vụ cần giữ múi giờ gốc, lưu IANA Zone ID riêng. [Kiểu ngày giờ PostgreSQL](https://www.postgresql.org/docs/16/datatype-datetime.html)
- Dùng `LocalDate` và SQL `DATE` cho giá trị chỉ có ngày. Dùng `LocalTime` và SQL `TIME WITHOUT TIME ZONE` cho giờ theo lịch địa phương. `LocalDateTime` phù hợp với đầu vào giờ địa phương đi kèm Zone ID và được chuyển thành `Instant` trước khi dùng làm thời điểm nghiệp vụ.
- Tiêm `Clock.systemUTC()` vào logic cần giờ hiện tại. Đọc `clock.instant()` một lần cho mỗi quyết định nghiệp vụ, rồi dùng `Duration` cho TTL hoặc timeout. Với deadline thông thường, giá trị hết hạn khi `now >= expiresAt`. JWT áp dụng quy tắc và clock skew riêng của Phase 1. [Java Clock](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/time/Clock.html) · [ADR-014](../decisions/ADR-014-access-token-lifetime.md) · [ADR-015](../decisions/ADR-015-refresh-token-lifetime.md)
- Giá trị do DB quản lý có thể dùng `DEFAULT CURRENT_TIMESTAMP`. Với cùng một quy tắc hết hạn hoặc một tập giá trị cần nhất quán, dùng cùng nguồn giờ và cùng mốc tham chiếu. Khi truy cập qua JDBC trực tiếp, có thể ghi bằng `instant.atOffset(ZoneOffset.UTC)` và đọc `OffsetDateTime` rồi gọi `toInstant()`. Khi cần so sánh chính xác sau khi đọc lại từ PostgreSQL, chọn fixture tới độ chính xác microsecond. [pgJDBC](https://jdbc.postgresql.org/documentation/query/#using-java-8-date-and-time-classes)

## API, event và giao diện

- Timestamp trong JSON response và business event theo mẫu UTC có `Z`. Trường API biểu diễn một thời điểm phải yêu cầu đầu vào có offset rõ ràng, chấp nhận `Z` hoặc offset hợp lệ rồi chuẩn hóa về `Instant`. Ghi yêu cầu này trong OpenAPI. JWT `iat` và `exp` theo NumericDate tính bằng giây của giao thức. `expiresIn` và cookie `Max-Age` là khoảng thời gian tính bằng giây. [OpenAPI Data Types](https://spec.openapis.org/oas/v3.0.3.html#data-types) · [RFC 7519](https://www.rfc-editor.org/rfc/rfc7519#section-2)
- Khi người tổ chức nhập giờ địa phương, API nhận giờ đó cùng Zone ID hoặc dùng Zone ID đã lưu của địa điểm. Với giờ không tồn tại do đổi giờ mùa hè, báo lỗi validation. Với giờ xuất hiện hai lần, yêu cầu offset hợp lệ để xác định đúng lần. Với sự kiện một lần, lưu thời điểm đã xác định và Zone ID của sự kiện. [Java ZonedDateTime](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/time/ZonedDateTime.html)
- Frontend hiển thị lịch sự kiện theo múi giờ địa điểm và ghi rõ múi giờ. Các màn hình cá nhân dùng múi giờ người dùng khi có thiết lập. Gửi timestamp có offset khi endpoint nhận một thời điểm, hoặc cặp giờ địa phương và Zone ID khi endpoint nhận lịch địa phương.

Sự kiện lúc 19:30 ngày 02/12/2026 tại `Asia/Ho_Chi_Minh` có timestamp `2026-12-02T12:30:00Z`. API trả timestamp UTC và Zone ID của sự kiện trong hai trường riêng khi hợp đồng cần hiển thị theo địa điểm.

## Kiểm thử và vận hành

- Dùng `Clock.fixed(Instant.parse("2026-12-02T12:30:00Z"), ZoneOffset.UTC)` cho test deadline, kiểm ngay trước và đúng mốc hết hạn. Kiểm một timestamp qua DB và API để bảo đảm cùng thời điểm, đồng thời kiểm JSON có hậu tố `Z`.
- Với giờ địa phương, kiểm ít nhất một zone lệch UTC. Khi có xử lý lịch đa vùng, thêm ca giờ không tồn tại và giờ trùng. Với frontend, so sánh cùng một sự kiện ở hai timezone trình duyệt để bảo đảm giờ địa điểm giữ nguyên.
- UTC thống nhất cách diễn giải thời gian. NTP đồng bộ giờ thực giữa các máy. Sau khi cấu hình, kiểm cả timezone lẫn trạng thái đồng bộ của hạ tầng. [Kế hoạch cấu hình QFlow](../superpowers/plans/2026-12-02-date-time-rollout.md)
