# ADR-021 — Khởi tạo ADMIN đầu tiên

- **Status** · Accepted for design.
- **Context** · Admin API cần một ADMIN ban đầu và migration sẽ chạy ở nhiều môi trường.
- **Decision** · Dùng lệnh bootstrap một lần, do operator chạy sau migration. Đọc email và mật khẩu từ môi trường thực thi, dùng cùng chính sách hash với register. Nếu đã có role ADMIN hoặc email đã tồn tại thì dừng. Serialize bootstrap trong DB để hai lần chạy không cùng tạo ADMIN.
- **Alternatives** · Seed ở migration dễ tái tạo môi trường nhưng kéo thông tin xác thực vào quy trình migration. API bootstrap công khai tạo thêm điểm vào phải quản lý.
- **Trade-offs** · Operator phải chạy thêm một lệnh và quản lý secret. Hai lần chạy cùng thông tin không tạo tài khoản trùng.
- **Consequences** · Không đưa mật khẩu vào argv, Git hoặc log. Bootstrap dùng role DB của Identity, tạo user và role trong cùng transaction.
