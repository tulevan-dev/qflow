# P1-T01 — Thiết kế Identity và Gateway

Gateway WebFlux chịu trách nhiệm định tuyến, correlation ID, CORS, rate limit và kiểm JWT cùng quyền theo route. Gateway loại bỏ header danh tính từ client rồi mới chuyển context suy ra từ JWT. Identity tự xác minh JWT trên route bảo vệ, quyết định quyền nghiệp vụ và quản lý transaction trên `identity_db` bằng `identity_app`. [Kiến trúc đang chạy](../../architecture/overview.md) · [Database ownership](../../database/ownership.md)

## Quyết định

| Mục §2b | Nội dung | ADR |
|---|---|---|
| 1 | BCrypt cost 12, giới hạn theo byte | [013](../../decisions/ADR-013-password-hashing.md) |
| 2 | Access token 10 phút và clock skew tối đa 30 giây | [014](../../decisions/ADR-014-access-token-lifetime.md) |
| 3 | Refresh 7 ngày, cả phiên tối đa 30 ngày | [015](../../decisions/ADR-015-refresh-token-lifetime.md) |
| 4 | Cookie cùng phạm vi auth và hai điều kiện CSRF | [016](../../decisions/ADR-016-refresh-cookie.md) |
| 5 | Cấp ORGANIZER trong transaction approve | [017](../../decisions/ADR-017-organizer-role.md) |
| 6 | Khóa login tạm theo tài khoản trong PostgreSQL | [018](../../decisions/ADR-018-login-attempts.md) |
| 7 | Rotation nghiêm ngặt, reuse thu hồi cả family | [011](../../decisions/ADR-011-refresh-token-rotation.md) |
| 8 | RS256, JWKS và chuyển tiếp giữa các khóa | [019](../../decisions/ADR-019-jwks.md) |
| 9 | Đăng ký trùng email trả 409 | [020](../../decisions/ADR-020-registration-conflict.md) |
| 10 | Operator bootstrap ADMIN qua lệnh một lần | [021](../../decisions/ADR-021-admin-bootstrap.md) |
| 11 | Hoãn xác minh email và khôi phục mật khẩu | [022](../../decisions/ADR-022-account-recovery-scope.md) |

## Login

1. Client gửi JSON gồm email và mật khẩu. Gateway giữ correlation ID hợp lệ hoặc tạo ID mới và áp dụng rate limit theo IP trước khi chuyển tiếp.
2. Identity xác thực định dạng, chuẩn hóa email và tra user. Identity xác minh mật khẩu với hash thật hoặc dummy hash cùng cost theo ADR-018. Hash thực hiện ngoài transaction giữ khóa.
3. Login thất bại với tài khoản đang hoạt động tăng bộ đếm một cách nguyên tử. Email lạ, mật khẩu sai, khóa tạm, khóa bởi ADMIN và tài khoản đã xóa nhận cùng lỗi 401. Khi đang khóa tạm, request tiếp theo không gia hạn khóa.
4. Khi mật khẩu đúng, Identity khóa hàng user trong transaction, kiểm lại trạng thái và khóa tạm, đọc quyền hiện tại, reset bộ đếm và tạo bản ghi đầu tiên của token family. DB giữ hash refresh token. Identity chỉ trả kết quả khi transaction thành công.
5. Client nhận access JWT trong JSON, giữ trong bộ nhớ, và nhận refresh token qua `Set-Cookie`. Nếu response mất sau khi đã commit, lần login kế tiếp khởi tạo một phiên mới.

## Refresh và logout

1. Client gửi `refresh_token` qua cookie cùng `Origin` trong allowlist và `X-QFlow-CSRF: 1`. Identity kiểm cả hai header trước khi xử lý phiên. Thiếu hoặc sai header trả 403.
2. Identity hash token, tra chủ sở hữu và khóa hàng user trong transaction. Sau khi có khóa, đọc lại token, trạng thái user và quyền. Token thiếu, không nhận diện được, đã hết hạn hoặc đã thu hồi mà chưa từng xoay trả 401 và xóa cookie. Lần khóa login tạm không ảnh hưởng đến phiên hiện có.
3. Với token đang hoạt động, thu hồi token cũ bằng UPDATE có điều kiện, thêm token mới cùng `family_id` và cập nhật `replaced_by` sau khi token mới tồn tại. Các thao tác cùng một transaction. Response 200 mang access JWT với quyền hiện tại và cookie mới.
4. Với token đã xoay còn hạn, thu hồi mọi token đang hoạt động trong family, commit rồi trả 401 và xóa cookie. Hai request dùng cùng token có thể cho kết quả 200 và 401, với cả family bị thu hồi sau request thứ hai. Việc dựng Problem Details diễn ra sau commit để tránh rollback thao tác thu hồi khi trả lỗi.
5. Logout dùng chung thứ tự khóa và thu hồi family của cookie đã nhận diện còn hạn. Gọi lại có thể nhận 204 dù cookie đã mất hoặc hết hạn. Khóa tài khoản bởi ADMIN thu hồi mọi phiên refresh của user trong cùng transaction. Access JWT đã phát vẫn được verify đến `exp` cộng clock skew.

## Ràng buộc cho các task tiếp theo

- T02 thiết kế Flyway V1 với bốn bảng trong ERD và thêm `family_expires_at` vào `refresh_tokens`. Mốc này được giữ nguyên ở mọi lần xoay của cùng family. Các thao tác ghi phiên khóa user trước khi sửa token. [ERD và transaction](03-data-api.md#mục-11-data-model-và-thiết-kế-token-family)
- T05 cấu hình issuer và audience rõ ràng. Access JWT mang `sub`, `roles`, `jti`, `iat`, `exp`, `iss`, `aud` và chọn khóa bằng `kid`. Verifier dùng cùng thông số ở Gateway và Identity.
- T09 dùng DB cho `/users/me` để trả trạng thái và role hiện tại. Quyết định cho phép request vẫn dùng quyền trong token còn hiệu lực. Các thao tác đổi role hoặc khóa user phải tuần tự hóa kiểm tra còn ít nhất một ADMIN đang ACTIVE để hai thay đổi đồng thời không phá bất biến.
- T11 đặt timeout kết nối Gateway → Identity mặc định 1 giây và timeout phản hồi 3 giây, đều cấu hình được. Xác nhận các ngưỡng qua test và đo ở T17. Gateway không retry các thao tác auth ghi dữ liệu.
- T13 bắt đầu với bucket login 10 request/phút, burst 10 và bucket register 5 request/phút, burst 5 theo IP. Các ngưỡng cấu hình được. Redis không khả dụng thì hai route này trả 503 để bảo vệ tài nguyên hash. Các route khác tiếp tục theo chính sách riêng. Dùng địa chỉ của kết nối hoặc thông tin từ proxy tin cậy đã cấu hình.
- T14 cấu hình chính xác origin được phép ở Gateway và Identity. Chạy kiểm thử trình duyệt cho cookie Path và preflight. Chỉ profile local qua HTTP mới được phép cấu hình bỏ `Secure`.
- T15 đối chiếu response thật với [OpenAPI Phase 1](../../api/openapi-phase1.yaml), gồm Problem Details, correlation ID, cookie và status. Swagger UI hiện mô tả Phase 0. Bản Phase 1 sẽ được công bố khi route tương ứng có runtime để kiểm chứng.
