# API QFlow

## Phase 0

Với Docker Compose, gọi Gateway qua `http://127.0.0.1:8080`.

Mở [Swagger UI](http://127.0.0.1:8080/swagger-ui.html) sau khi stack Compose sẵn sàng. Chọn `GET /hello`, bấm **Try it out** rồi **Execute** để gọi Gateway. Swagger UI đọc hợp đồng được đóng gói tại `/openapi-phase0.yaml`.

| Method và path | Kết quả |
| --- | --- |
| `GET /hello` | Gateway chuyển tiếp tới Hello. HTTP 200 trả JSON với `service` và `message`. |
| `GET /actuator/health` | Health của Gateway. Hello có health riêng bên trong mạng Compose. |

```json
{
  "service": "hello",
  "message": "QFlow skeleton is running"
}
```

## Kiểm tra OpenAPI

Kiểm tra hợp đồng với ruleset `spec` của Redocly CLI. Trên Windows, dùng `npx.cmd`.

```bash
npx --yes @redocly/cli@2.12.0 lint --extends spec docs/api/openapi-phase0.yaml
```

## Phase 1 — Identity

Bản thiết kế P1-T01 mô tả endpoint auth, user, organizer, admin và JWKS qua Gateway. Gateway hiện phục vụ Swagger UI của Phase 0. [OpenAPI Phase 1](openapi-phase1.yaml) · [Thiết kế P1-T01](../diagrams/phase-1-identity-gateway/07-t01-design.md)

Identity đã triển khai `POST /api/v1/auth/register`, `POST /api/v1/auth/login`, `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout`, `GET /.well-known/jwks.json`, `GET /api/v1/users/me`, `POST /api/v1/organizers/profile`, `GET /api/v1/organizers/profile/me`, `GET /api/v1/admin/organizers`, `POST /api/v1/admin/organizers/{userId}/approve`, `POST /api/v1/admin/organizers/{userId}/reject`, `PUT /api/v1/admin/users/{userId}/roles` và `PATCH /api/v1/admin/users/{userId}/status`. Kiểm tra CSRF (`Origin`, `X-QFlow-CSRF` và phản hồi `403`) cho `/api/v1/auth/refresh` và `/api/v1/auth/logout` chờ `P1-T14`. Gateway chưa có route tới Identity. Khi chạy Identity trên host, gọi trực tiếp qua `http://127.0.0.1:8082` theo [hướng dẫn chạy Bruno](../../api-tests/README.md#chạy-local).

```bash
npx --yes @redocly/cli@2.12.0 lint --extends spec docs/api/openapi-phase0.yaml docs/api/openapi-phase1.yaml
```

- [Chuẩn lỗi và correlation ID](error-model.md)
- [OpenAPI Phase 0](openapi-phase0.yaml)
- [Thiết kế API contract cho P0-T11](../diagrams/phase-0-skeleton/QFLOW-PHASE-0-COMPLETE.md#p0-t11--api-contract-đầu-tiên)
