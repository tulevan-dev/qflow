# Flyway migrations

Spring Boot 4.1.2 dùng Flyway 12.4.0 với PostgreSQL 16. Mỗi service đọc SQL từ
`src/main/resources/db/migration/` của module sở hữu và lưu lịch sử trong
`public.flyway_schema_history` của DB riêng. Hello dùng Spring Data JDBC.
Identity dùng JPA với `ddl-auto: validate`. Gateway không chạy Flyway.
Xem [database ownership](ownership.md).

Hai migration ban đầu vẫn dùng version 1 trong DB tương ứng.
[Hello V1](../../services/hello/src/main/resources/db/migration/V1__baseline.sql) tạo
`hello_metadata` và ghi `service_name`. [Identity V1](../../services/identity/src/main/resources/db/migration/V1__identity_baseline.sql)
tạo schema Identity.

## Tạo migration

Versioned migration mới dùng `VyyyyMMddHHmmssSSS__snake_case.sql`. Version có
17 chữ số, dùng giờ UTC dạng 24 giờ với ba chữ số millisecond. Description
bắt đầu bằng chữ cái và dùng chữ thường ASCII, chữ số và dấu gạch dưới đơn
giữa các từ. Ví dụ `V20261209083000123__add_users_last_login_at.sql`. Khi thêm
một cột thời điểm tùy chọn để hỗ trợ rolling deployment, SQL có thể là:

```sql
ALTER TABLE users ADD COLUMN last_login_at TIMESTAMPTZ;
```

Generator dùng Python 3.10+ và thư viện chuẩn. Trên Windows, dùng `python`
hoặc `py -3`. Trên macOS/Linux có thể dùng `python3`.

```text
python tools/migrations/migration.py create identity "Thêm cột thời điểm đăng nhập"
python tools/migrations/migration.py check --base origin/develop
python -B tools/migrations/verify_postgres.py --base origin/develop
```

CLI tạo file SQL rỗng trong service đã chọn, in đường dẫn và từ chối tạo nếu
version trùng hoặc đồng hồ UTC chưa vượt qua version cao nhất trong service.
Viết SQL vào file trước khi commit. Nếu hai lần tạo rơi vào cùng một
millisecond, chạy lại lệnh. Nếu đồng hồ bị lệch, đồng bộ đồng hồ và kiểm tra
version trên nhánh đích trước khi tạo lại. Giữ quy ước Flyway hiện hành cho
repeatable migrations, ví dụ `R__refresh_reporting_view.sql`.

`check` từ chối migration mới khi:

- File rỗng hoặc chỉ có khoảng trắng.
- Timestamp không hợp lệ hoặc vượt giờ UTC hiện tại quá 24 giờ.
- Tên file bắt đầu bằng `B`. Flyway chỉ chạy baseline migration trên DB trống,
  nên DB mới và DB nâng cấp có thể có schema khác nhau.

Mode file như bit thực thi không ảnh hưởng Flyway nên `check` bỏ qua.
`.gitattributes` giữ SQL ở dạng LF để kết quả giống nhau trên mọi hệ điều hành.

## Làm việc song song

1. Fetch và cập nhật hoặc rebase lên nhánh đích trước khi merge. Chạy các lệnh
   kiểm tra với ref đích thực tế, ví dụ `origin/develop`.
2. Khi trùng version hoặc PR đến muộn với version thấp hơn hoặc bằng mốc
   đích, xác nhận migration chưa từng chạy trên bất kỳ DB dùng chung nào rồi
   mới được cấp timestamp mới. Thử lại trên DB local dùng một lần hoặc
   khôi phục dữ liệu thử nghiệm nếu tên cũ đã chạy ở local.
3. Khi hai PR đổi cùng một bảng, rà soát SQL cùng người phụ trách service và
   chạy thử cả luồng nâng cấp với dữ liệu đại diện. Khi có dependency, merge
   migration tiền đề trước hoặc dùng nhánh chứa cả hai và bảo đảm version
   tiền đề thấp hơn version phụ thuộc.
4. Nếu migration đã chạy ở môi trường dùng chung, giữ nguyên tên, version và
   SQL. Khi version thấp hơn mốc đã áp dụng hoặc bị trùng, dừng triển khai,
   đối chiếu lịch sử Flyway, SQL gốc và schema thực tế trên từng môi trường.
   Chủ sở hữu DB cần thống nhất cách khôi phục hoặc tiến về phía trước, rồi
   kiểm tra phương án trên bản sao trước khi thao tác ở môi trường dùng chung.

CI kiểm tra ứng viên đã gộp vào nhánh đích của PR và hỗ trợ sự kiện merge queue.
Mỗi service được migrate trên DB rỗng và trên DB đã migrate đến trạng thái
nhánh đích, sau đó chạy `validate`. Tất cả DB CI khởi tạo trong Docker. Mỗi
lệnh Flyway có giới hạn 300 giây để migration chờ khóa không treo cả job. DB
nâng cấp trong CI chưa có dữ liệu nghiệp vụ, nên ràng buộc như `NOT NULL` vẫn
cần thử với dữ liệu đại diện.

CI không bắt nhánh PR phải chứa commit mới nhất của nhánh đích. Để tránh hai
PR cùng vượt qua kiểm tra trên một mốc cũ, đặt job **Build and test** làm
required check và dùng merge queue hoặc bật yêu cầu nhánh PR cập nhật với
nhánh đích trong GitHub branch protection. `out-of-order` luôn tắt theo cấu
hình mặc định của QFlow.

## Migrate và validate

Spring Boot chạy Flyway khi service khởi động. Cả hai service dùng
`validate-on-migrate: true`, `out-of-order: false`, `clean-disabled: true`,
`validate-migration-naming: true`, `baseline-on-migrate: false` và
`postgresql.transactional-lock: false`. Thiết lập cuối giúp
`CREATE INDEX CONCURRENTLY` không chờ chính lock của Flyway. Nó dùng session
advisory lock nên không tương thích với PgBouncer ở chế độ transaction
pooling. Datasource của service chạy `SET TIME ZONE 'UTC'` khi mở kết nối,
nên Flyway CLI cũng dùng `-initSql` để SQL chạy với cùng múi giờ. Để kiểm
tra riêng hoặc dùng release job, chạy Flyway CLI 12.4.0 với SQL từ đúng
artifact, DB và role thuộc service. Cấp `FLYWAY_URL`, `FLYWAY_USER` và
`FLYWAY_PASSWORD` qua cấu hình môi trường. Giữ thông tin xác thực ngoài Git
và log. Ví dụ với Identity, từ thư mục gốc:

```bash
flyway -locations=filesystem:services/identity/src/main/resources/db/migration \
  -defaultSchema=public -schemas=public -table=flyway_schema_history \
  -validateOnMigrate=true -outOfOrder=false -cleanDisabled=true \
  -validateMigrationNaming=true -baselineOnMigrate=false \
  -postgresql.transactional.lock=false "-initSql=SET TIME ZONE 'UTC'" migrate
flyway -locations=filesystem:services/identity/src/main/resources/db/migration \
  -defaultSchema=public -schemas=public -table=flyway_schema_history \
  -validateMigrationNaming=true -postgresql.transactional.lock=false validate
```

`migrate` áp dụng SQL còn pending. Chạy `validate` sau `migrate` để xác nhận
version và checksum. Dùng `info` để xem trạng thái trước khi triển khai.

| Môi trường | Quy trình |
| --- | --- |
| Local | Dùng [Compose](../deployment/local-compose.md) và DB của đúng service. Khởi động service để migrate, rồi validate bằng CLI hoặc dùng `verify_postgres.py` với DB dùng một lần. |
| Development | Dùng artifact đã qua CI. Kiểm tra mốc hiện tại bằng `info`, migrate khi triển khai rồi validate. Coi SQL đã chạy trên DB dùng chung là bất biến. |
| Staging | Dùng cùng artifact dự kiến đưa lên production. Thử nâng cấp từ version đang chạy trên dữ liệu đại diện và kiểm tra ứng dụng trước lẫn sau thay đổi schema. |
| Production | Xác nhận backup và phương án khôi phục. Kiểm tra mốc và chạy một lượt migration có kiểm soát từ artifact đã thử ở staging. Validate trước khi tiếp tục rollout. |

## Quy tắc thay đổi schema

- Dùng migration forward-only, xác định được thứ tự và kết quả. Khắc phục sai
  sót schema bằng migration tiếp theo. Giữ nguyên SQL và cấu hình SQL của
  migration versioned đã có trên nhánh đích hoặc đã được áp dụng.
- Quản lý toàn bộ thay đổi schema bằng Flyway. Giữ Hibernate ở chế độ
  `validate` cho Identity. Tránh `IF NOT EXISTS` dùng để che schema drift.
- Với breaking change, tách theo Expand-Contract. Mở rộng schema tương thích,
  chuyển dữ liệu và các phiên bản ứng dụng còn chạy sang schema mới, rồi
  mới thu hẹp ở migration sau. Đánh giá riêng việc khóa bảng, xóa dữ liệu
  và các thay đổi phá hủy trước khi triển khai.
- Không chạy `repair` để bỏ qua checksum mismatch, trùng version, migration
  bị mất hoặc sai thứ tự. Không chạy `repair` khi chưa xác minh trạng thái
  schema thực tế và chưa được chủ sở hữu DB phê duyệt. Không chỉnh tay bảng
  lịch sử, tự động `repair`, `clean` hoặc bật `baselineOnMigrate`.

## Kiểm tra trước khi merge

- [ ] Nhánh đã cập nhật từ target, version hợp lệ và vượt mốc của service.
- [ ] Migration đã bảo vệ còn nguyên, dependency SQL đi đúng thứ tự.
- [ ] CI đã migrate DB trống, nâng cấp từ target và chạy Flyway validate.
- [ ] Đã kiểm tra dữ liệu đại diện và khả năng rolling deployment nếu có.
- [ ] Đã đánh giá thao tác phá hủy, khóa bảng và phương án khôi phục nếu có.

Để xem lịch sử local, dùng role sở hữu DB. PostgreSQL sẽ hỏi mật khẩu
`HELLO_DB_PASSWORD` trong `.env`.

```bash
docker compose --env-file .env -f infra/compose/compose.yml exec postgres psql -h 127.0.0.1 -U hello_app -d hello_db -c "select version, description, success from public.flyway_schema_history order by installed_rank;"
```
