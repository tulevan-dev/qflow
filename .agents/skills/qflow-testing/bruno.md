# Kiểm thử API bằng Bruno

Collection nằm ở `api-tests/QFlow API Tests/`, dùng định dạng OpenCollection YAML (Bruno CLI 4.4+). Xem cách chạy trong [api-tests/README.md](../../../api-tests/README.md). CI chạy Bruno sau Maven và loại các request gắn tag `planned`.

## Xác định contract trước khi viết

- Lấy endpoint, method, media type và validation từ controller, DTO, validator và exception handler của service. Đối chiếu với OpenAPI của phase trong `docs/api/` và [chuẩn lỗi](../../../docs/api/error-model.md).
- Gọi thử bằng `curl.exe -i` cho các case khó đoán (406, 405, body sai kiểu, header lạ) rồi mới viết assertion. Assertion phải bám vào hành vi thực tế. Chỗ nào code lệch OpenAPI thì ghi thành phát hiện trong báo cáo, không sửa assertion cho pass.
- Endpoint có trong OpenAPI nhưng chưa có trong code: đặt trong folder riêng, gắn tag `planned` và loại khỏi lần chạy mặc định bằng `--exclude-tags planned`.

## Cấu trúc và quy ước

- `opencollection.yml` giữ auth mặc định `Bearer {{accessToken}}` và script `tests` chung cho mọi response: `X-Correlation-Id` là UUID; status >= 400 dùng `application/problem+json`; Problem Details có `type`, `title`, `status`, `correlationId` và `correlationId` khớp header; mỗi phần tử `errors` có `field`, `code`, `message`. Không lặp lại các kiểm tra này trong từng request.
- `environments/<tên>.yml` chứa base URL theo service (ví dụ `identityBaseUrl`) và giá trị test. Token khai báo `secret: true`, truyền bằng `--env-var accessToken=...`. Không ghi thông tin xác thực thật vào file.
- Thư mục theo service rồi theo endpoint (`identity/register/`). Tên file có tiền tố số khớp `seq`: `0x` thành công, `2x`–`3x` validation và conflict, `4x` body sai định dạng, `5x` media type và method.
- Mỗi request phải chạy độc lập được. Tạo dữ liệu duy nhất trong `before-request` (ví dụ `qa.<Date.now()>.<random>@example.com`). Case cần dữ liệu có sẵn (409) tự seed bằng `bru.sendRequest`, không phụ thuộc request trước đó.
- Mỗi endpoint nên có: case thành công, biên của từng ràng buộc (đúng giới hạn và vượt giới hạn một đơn vị), thiếu/null/rỗng, sai kiểu JSON, JSON hỏng, media type sai, method sai và kiểm tra response không lộ dữ liệu nhạy cảm (mật khẩu, hash, email trong lỗi conflict).

## Cú pháp YAML dễ sai

```yaml
info:
  name: "409 duplicate email"   # đặt tên trong ngoặc kép
  type: http
  seq: 20
  tags:
    - planned                   # tuỳ chọn

http:
  method: POST
  url: "{{identityBaseUrl}}/api/v1/auth/register"   # bắt buộc ngoặc kép: { mở đầu flow mapping YAML
  headers:
    - name: Content-Type
      value: "application/json"
  body:
    type: json                  # text cho case 415
    data: |-
      { "email": "{{email}}", "password": "{{testPassword}}" }
  auth: inherit                 # bỏ trống = không gửi auth

runtime:
  scripts:
    - type: before-request
      code: |-
        const seeded = await bru.sendRequest({
          method: 'POST',
          url: bru.interpolate('{{identityBaseUrl}}/api/v1/auth/register'),
          headers: { 'Content-Type': 'application/json' },
          data: { email: bru.getVar('email'), password: bru.getEnvVar('testPassword') },
          validateStatus: () => true   // nếu thiếu, axios ném lỗi khi gặp 4xx
        });
        bru.setVar('seedStatus', seeded.status);
    - type: tests
      code: |-
        test('409 Conflict', () => expect(res.getStatus()).to.equal(409));

settings:
  encodeUrl: true
```

- Folder dùng `folder.yml` với `info.name`, `type: folder`, `seq` và có thể có `tags`.
- Không đặt CR/LF trong giá trị header. Node từ chối gửi request.
- Dùng `res.getHeader('x-correlation-id')` (tên viết thường), `req.setHeader(...)` trong `before-request`, `bru.setVar` cho biến runtime, `bru.setEnvVar` khi lưu token sau login.

## Chạy và kiểm chứng

- Chạy service ở cổng của nó trên host. Compose không publish cổng của service nghiệp vụ, và Gateway chỉ route những gì cấu hình trong `services/gateway`. Ví dụ Identity: khởi động PostgreSQL bằng Compose, nạp `.env`, rồi chạy `java -Duser.timezone=UTC -jar services/identity/target/identity-*.jar` hoặc `spring-boot:run`.
- Từ `api-tests/QFlow API Tests`: `bru run -r identity --env local --exclude-tags planned`. Thêm `--reporter-json|--reporter-junit|--reporter-html <file>` khi cần báo cáo; ghi file kết quả ra ngoài repo hoặc vào đường dẫn đã ignore.
- Collection pass ngay lần đầu thì kiểm tra lại xem test có thể fail không, ví dụ `--env-var testPassword=short` phải làm các case 201 fail.
- Báo cáo gồm số request/test pass, những phần đã chạy hay chưa chạy, điểm lệch so với OpenAPI và dữ liệu test còn lại trong database. Dừng service đã khởi động khi xong.
