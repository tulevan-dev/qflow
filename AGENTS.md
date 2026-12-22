# QFlow

## Phạm vi và kiến trúc

- Kiểm tra module trong `pom.xml` và tài liệu của phase trước khi sửa. Gateway và Hello là hai module Phase 0. Đọc [tổng quan kiến trúc](docs/architecture/overview.md) và [ADR](docs/decisions/README.md) khi thay đổi ranh giới service.
- Gateway dùng Spring Cloud Gateway WebFlux, phụ trách routing và xử lý ở biên. Hello dùng Spring MVC và Spring Data JDBC. Giữ logic nghiệp vụ và dữ liệu trong service sở hữu. Các service giao tiếp qua API hoặc event, mỗi service quản lý database, role và lịch sử Flyway riêng. Xem [database ownership](docs/database/ownership.md).
- Khi thay đổi HTTP API, đồng bộ hợp đồng OpenAPI của phase, implementation và kiểm thử. Giữ định dạng Problem Details và quy tắc truyền `X-Correlation-Id` theo [chuẩn lỗi](docs/api/error-model.md).
- Giữ nguyên migration đã áp dụng. Đưa thay đổi schema vào migration versioned mới trong module sở hữu. Xem [quy ước Flyway](docs/database/migrations.md).
- Tạo migration versioned mới bằng `python tools/migrations/migration.py create <service> "<description>"`. Tên file dùng `VyyyyMMddHHmmssSSS__snake_case.sql` với timestamp UTC. Giữ nguyên các migration versioned trên nhánh đích và chạy `check --base <target-ref>` trước PR.
- Áp dụng [chuẩn thời gian QFlow](docs/architecture/date-time-standard.md) khi thiết kế hoặc sửa timestamp, deadline, múi giờ, cấu hình runtime và kiểm thử phụ thuộc đồng hồ.
- Áp dụng [chuẩn cấu trúc service Java](docs/architecture/java-service-structure.md) (và skill `qflow-service-structure`) khi tạo mới, mở rộng hoặc refactor package, class, record, interface và test trong các service nghiệp vụ.

## Build và kiểm chứng

- Dùng Java 21 và Maven Wrapper ở root. Đọc parent POM, POM module và test lân cận trước khi dùng dependency, import hoặc annotation từ ví dụ cộng đồng. Repo hiện dùng Spring Boot 4.1.2. Nếu cần thay bean trong test Spring, kiểm tra `@MockitoBean` của Spring Test thay cho `@MockBean` trong ví dụ cũ.
- Với thay đổi Java hoặc build, chạy lệnh tương ứng CI từ root. PowerShell dùng `.\mvnw.cmd -B spotless:check verify`, Bash dùng `./mvnw -B spotless:check verify`. Khi chỉ sửa tài liệu hoặc cấu hình agent, kiểm tra định dạng, liên kết và cấu hình liên quan. Báo rõ các kiểm tra thực sự đã chạy.
- `verify` chạy thêm Checkstyle, PMD và SpotBugs với cấu hình trong `tools/quality/`. Khi có vi phạm, sửa code trước. Chỉ tắt cảnh báo khi code đúng có chủ đích: dùng `@SuppressWarnings` nêu đúng tên rule ở phạm vi hẹp nhất (ví dụ `"PMD.PreserveStackTrace"`), kèm comment giải thích lý do. Với SpotBugs, thêm `<Match>` theo class và bug pattern vào `spotbugs-exclude.xml`.
- Dùng [.env.example](.env.example) và [hướng dẫn Compose](docs/deployment/local-compose.md) để cấu hình local. Giữ thông tin xác thực ngoài Git và log.

## Cách dùng skill

- Thứ tự ưu tiên: tài liệu và mã nguồn QFlow, rồi skill `qflow-*`, rồi skill cộng đồng. Khi skill cộng đồng mâu thuẫn với QFlow, làm theo QFlow. Ví dụ: repo dùng Spring Data JDBC nên chuyển ví dụ JPA sang JDBC, migration theo `qflow-flyway`, kiểm thử theo `qflow-testing`.
- Các skill `qflow-*` hướng dẫn thay đổi kiến trúc, cấu trúc service & đặt tên, migration, review, testing, Git và triển khai task. Superpowers hỗ trợ quy trình (brainstorming, plan, TDD, debugging, review). Các skill Spring Boot 4, PostgreSQL, observability, CI/CD và frontend hỗ trợ tra cứu, với ví dụ được đối chiếu theo module và phiên bản trong POM.
- Mọi skill nằm phẳng trong `.agents/skills/<tên>/SKILL.md`, là nguồn chuẩn cho Codex và Antigravity. Claude Code chỉ đọc `.claude/skills/`, là bản sao do script tạo. Chỉ sửa skill trong `.agents/skills/`, sau đó chạy `python tools/skills/sync_skills.py`. CI chạy `python tools/skills/sync_skills.py --check` để chặn hai thư mục lệch nhau.
- Với Superpowers, tham chiếu dạng `superpowers:<tên>` trỏ đến skill `<tên>` trong `.agents/skills/`. Khi cần dùng quy trình Superpowers, đọc `using-superpowers`.
- Nguồn, phiên bản, giấy phép và cách cập nhật từng skill vendored nằm trong [SOURCES.md](.agents/skills/SOURCES.md). Mỗi skill vendored giữ file `LICENSE` của bộ gốc.
