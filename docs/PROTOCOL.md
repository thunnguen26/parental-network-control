# TCP COMMUNICATION PROTOCOL SPECIFICATION

## 1. Framing Rule
All TCP packets are framed using **Line-Delimited JSON (LDJSON)**:
- Every JSON string MUST end with a newline character: `\n`.
- Input reader: `BufferedReader.readLine()`. Output writer: `PrintWriter.println()`.

## 2. Base Message Structure
Every packet must contain:
```json
{
  "type": "MESSAGE_TYPE",
  "clientId": "STRING_UUID_OR_MAC",
  "timestamp": 1727280000,
  "payload": {}
}
```
- `type`: `MessageType` — một trong: `HANDSHAKE`, `HEARTBEAT`, `METRICS_REPORT`, `COMMAND`, `CONFIG_SYNC`, `ACK`, `PAIR_REQUEST`, `PAIR_RESPONSE`, `UNPAIR`, `ACTIVITY_REPORT`, `STREAM_CONTROL`, `STREAM_FRAME`, `INPUT_CONTROL`, `INPUT_EVENT`, `INPUT_ACK`, `MONITOR_STATUS`, `IDLE_POLICY`, `IDLE_STATUS`.

> **Xác thực đầu cuối cho lệnh điều khiển:** mọi `COMMAND`/`CONFIG_SYNC`/
> `UNPAIR`/`STREAM_CONTROL`/`INPUT_CONTROL`/`INPUT_EVENT` chỉ do Server phát.
> Client không gửi các loại này; Server bỏ qua nếu nhận từ Client (trừ INPUT_ACK).
- `clientId`: định danh client (UUID hoặc MAC), dạng chuỗi.
- `timestamp`: long, **epoch seconds**.
- `payload`: object tuân theo schema tương ứng ở Mục 3.

## 3. Payload Schemas

### 3.1 HANDSHAKE → `HandshakePayload` (Client gửi khi mới kết nối)
| Field | Type | Mô tả | Ví dụ |
|---|---|---|---|
| `deviceName` | String | Tên thiết bị | `"Laptop-ConTrai"` |
| `deviceType` | String | Loại thiết bị: `"DESKTOP"` hoặc `"MOBILE"` | `"DESKTOP"` |
| `osVersion` | String | Hệ điều hành | `"Windows 11"` |
| `ipAddress` | String | Địa chỉ IP | `"192.168.1.50"` |
| `macAddress` | String | Địa chỉ MAC | `"AA-BB-CC-DD-EE-FF"` |
| `deviceToken` | String (nullable) | Token bảo mật cấp khi ghép đôi (Mục 3.7); `null`/bỏ trống khi thiết bị CHƯA ghép đôi. Server so khớp với DB — sai/thiếu token → ngắt kết nối `UNAUTHORIZED_DEVICE` | `"550e8400-e29b-41d4-a716-446655440000"` |

```json
{
  "deviceName": "Laptop-ConTrai",
  "deviceType": "DESKTOP",
  "osVersion": "Windows 11",
  "ipAddress": "192.168.1.50",
  "macAddress": "AA-BB-CC-DD-EE-FF",
  "deviceToken": "550e8400-e29b-41d4-a716-446655440000"
}
```

> **Xác thực (Client Identity Persistence)**: `clientId` lưu bền vững trong file `client_identity.json` trên máy con (không sinh lại UUID mới mỗi lần bật). Chỉ thiết bị ĐÃ ghép đôi (token hợp lệ khớp DB) mới được chấp nhận phiên HANDSHAKE.

### 3.2 METRICS_REPORT → `MetricsPayload` (Client gửi định kỳ báo cáo lưu lượng & thời gian)
| Field | Type | Mô tả |
|---|---|---|
| `downloadBytes` | long | Tổng byte đã tải về |
| `uploadBytes` | long | Tổng byte đã tải lên |
| `downloadSpeedBps` | long | Tốc độ download hiện tại |
| `uploadSpeedBps` | long | Tốc độ upload hiện tại |
| `sessionDurationSeconds` | long | Thời gian online trong phiên |
| `networkStatus` | String | `"ACTIVE"` hoặc `"PAUSED"` |
| `sessionStartTimestamp` | long (epoch seconds) | Mốc Unix thời điểm tiến trình Client hiện tại khởi động; dùng để nhận diện lần chạy và phân bổ thời lượng qua ngày. `0`/bỏ trống cho Client cũ |

```json
{
  "downloadBytes": 104857600,
  "uploadBytes": 52428800,
  "downloadSpeedBps": 2097152,
  "uploadSpeedBps": 524288,
  "sessionDurationSeconds": 3600,
  "sessionStartTimestamp": 1727276400,
  "networkStatus": "ACTIVE"
}
```

`downloadBytes` và `uploadBytes` là bộ đếm tích lũy từ đầu tiến trình Client hiện tại, không phải số byte riêng của mỗi bản tin. Server so sánh các snapshot liên tiếp, phát hiện bộ đếm quay về 0 khi Client khởi động lại và chỉ cộng phần chênh lệch vào quota của ngày nhận báo cáo. `sessionDurationSeconds` cũng là thời lượng tăng đơn điệu trong một tiến trình; `sessionStartTimestamp` cho phép Server chia phần tăng thêm qua ranh giới ngày địa phương. Client cũ không gửi `sessionStartTimestamp` vẫn được chấp nhận; Server dùng chênh lệch thời lượng và gán vào ngày nhận báo cáo.

### 3.3 COMMAND → `CommandPayload` (Server gửi lệnh điều khiển xuống Client)
| Field | Type | Mô tả |
|---|---|---|
| `commandId` | String | UUID định danh lệnh |
| `action` | ActionType | `PAUSE_NETWORK`, `RESUME_NETWORK`, `ALERT`, `BLOCK_PROCESS`, `LOCK_SESSION`, `LOGOFF_SESSION`, `RESTART_DEVICE`, `SHUTDOWN_DEVICE` |
| `reason` | String | Lý do khóa, thông điệp cảnh báo, hoặc tên tiến trình cần chặn (khi action = `BLOCK_PROCESS`) |

```json
{
  "commandId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "action": "PAUSE_NETWORK",
  "reason": "Da vuot gioi han thoi gian su dung trong ngay"
}
```

> Khi Rule Engine phát hiện Client ngoài khung giờ hoặc vượt giới hạn thời gian/lưu
> lượng trong ngày, Server gửi `COMMAND` với `action=ALERT` để Client thông báo
> lý do, đồng thời vẫn áp dụng `PAUSE_NETWORK` theo chính sách hiện có. Cảnh báo
> được gửi một lần cho mỗi lý do trong một chu kỳ vi phạm; khi vi phạm kết thúc,
> một chu kỳ mới có thể phát cảnh báo lại. Không thêm message type hay field mới.

> **Power/session control (Tính năng 3.4)**: `LOCK_SESSION` khóa phiên
> (`rundll32 user32.dll,LockWorkStation`), `LOGOFF_SESSION` đăng xuất
> (`shutdown /l`), `RESTART_DEVICE` khởi động lại (`shutdown /r /t 5`),
> `SHUTDOWN_DEVICE` tắt máy (`shutdown /s /t 5`). Client CHỈ chấp nhận đúng 4
> action này qua allowlist cố định — KHÔNG có shell/command tùy ý, `reason`
> chỉ là mô tả để audit. Client thực thi thành công mới gửi ACK kèm
> `commandId`; thất bại/OS không hỗ trợ/thiếu quyền → KHÔNG ACK để Server hiển
> thị thất bại. Dashboard hỏi xác nhận 2 bước trước khi gửi.
>
> **Tương thích ngược**: Client cũ (chưa biết 4 giá trị enum mới) sẽ bỏ qua
> dòng COMMAND do parser không đọc được enum (không crash), và không gửi ACK —
> Server coi là chưa thực thi. Không thêm field/message type; các action cũ
> giữ nguyên hành vi.

> **BLOCK_PROCESS (Mở rộng 10)**: Server yêu cầu client chặn vĩnh viễn 1 tiến trình
> — `reason` mang TÊN TIẾN TRÌNH (vd `"somegame.exe"`, không phân biệt hoa/thường,
> có/không đuôi .exe đều được). Client lưu vào `blocked_processes.json` (persist qua
> restart) và tự động `taskkill /F /IM <name>` ngay khi nhận lệnh + mỗi 60s quét và
> kết thúc bất kỳ instance nào đang chạy. Lệnh này KHÔNG đụng firewall/hosts — hủy
> chặn bằng xóa file/entry `blocked_processes.json` (phiên bản tương lai sẽ có UI).
> ACK hành vi giống PAUSE_NETWORK (thực thi xong mới ACK).

### 3.4 CONFIG_SYNC → `ConfigSyncPayload` (Server gửi cấu hình chính sách cho Client)
| Field | Type | Mô tả |
|---|---|---|
| `blockedDomains` | List&lt;String&gt; | Danh sách tên miền chặn: `tiktok.com`, ... |
| `dailyUsageLimitSeconds` | long | Giới hạn thời gian dùng trong ngày (0 = không giới hạn) |
| `dailyTrafficQuotaBytes` | long | Giới hạn dung lượng trong ngày (0 = không giới hạn) |
| `allowedStartTime` | String | Giờ bắt đầu được phép dùng, định dạng `HH:mm` (ví dụ `"06:00"`) |
| `allowedEndTime` | String | Giờ kết thúc được phép dùng, định dạng `HH:mm` (ví dụ `"22:00"`) |
| `blockedProcesses` | List&lt;String&gt; | **(Mở rộng 11)** Danh sách tiến trình bị chặn vĩnh viễn: `"somegame.exe"`, ... (client tự chuẩn hóa, chấp nhận có/không đuôi .exe). **REPLACE-ALL semantics**: danh sách này là TOÀN BỘ trạng thái chặn tiến trình — client đồng bộ đè file `blocked_processes.json`; gỡ app khỏi danh sách = bỏ chặn (client ngừng kill, app mở lại bình thường). Danh sách rỗng = dọn sạch mọi chặn tiến trình |
| `configRevision` | long | **(Bổ sung 08/11)** Số hiệu cấu hình do Server sinh (tăng đơn điệu). Client ACK lại đúng số hiệu này để Server biết ACK thuộc lần đẩy nào; Client cũ bỏ qua field lạ (0 = không có). |

```json
{
  "blockedDomains": ["tiktok.com", "facebook.com"],
  "dailyUsageLimitSeconds": 14400,
  "dailyTrafficQuotaBytes": 5368709120,
  "allowedStartTime": "06:00",
  "allowedEndTime": "22:00",
  "blockedProcesses": ["somegame.exe"],
  "configRevision": 42
}
```

### 3.5 HEARTBEAT / ACK
- HEARTBEAT: payload là object rỗng: `{}`.
- ACK: payload có thể rỗng `{}` (phản hồi HEARTBEAT), chứa `commandId` khi ACK lệnh COMMAND (Task 3.3), hoặc chứa kết quả áp dụng CONFIG_SYNC (bổ sung 08/11):

| Field | Type | Mô tả |
|---|---|---|
| `commandId` | String (tùy chọn) | UUID của lệnh COMMAND đã được client tiếp nhận; không có khi ACK heartbeat thường |
| `commandStatus` | String (tùy chọn, bổ sung 12/2026) | Kết quả THẬT của lệnh COMMAND. `BLOCK_PROCESS`: `KILLED` = đã kết thúc và xác minh tiến trình không còn chạy; `NOT_RUNNING` = tiến trình vốn chưa chạy (policy đã lưu); `ACCESS_DENIED` = Windows từ chối quyền (ứng dụng chạy quyền cao hơn Client); `STILL_RUNNING` = taskkill báo thành công nhưng tiến trình vẫn còn; `ERROR` = lỗi gọi lệnh. Các action khác: `OK`. |
| `commandMessage` | String (tùy chọn, bổ sung 12/2026) | Mô tả ngắn kết quả/lỗi (không chứa bí mật) |
| `configRevision` | long (tùy chọn) | Số hiệu `CONFIG_SYNC.configRevision` mà ACK này tương ứng |
| `configStatus` | String (tùy chọn) | `APPLIED` = hosts + xác minh ghi + flush DNS + process + bypass đều áp dụng được; `PARTIAL` = đã ghi một phần nhưng còn lỗi (ví dụ thiếu quyền hosts, không flush được DNS cache, app elevated vẫn chạy); `FAILED` = không áp dụng được lớp chính |
| `configMessage` | String (tùy chọn) | Mô tả ngắn lỗi/trạng thái để Dashboard hiển thị (không chứa bí mật) |

```json
{
  "configRevision": 42,
  "configStatus": "PARTIAL",
  "configMessage": "hosts: thiếu quyền Administrator; DoH: off; QUIC: blocked"
}
```

```json
{
  "commandId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "commandStatus": "ACCESS_DENIED",
  "commandMessage": "taskkill bị từ chối quyền — ứng dụng chạy quyền cao hơn Client"
}
```

> **Kết quả lệnh phải là kết quả THẬT**: client chỉ gửi ACK kèm `commandId` khi lệnh
> đã được thực thi. Với `BLOCK_PROCESS`, client kiểm tra lại tiến trình sau
> `taskkill` (tasklist) — `KILLED` chỉ khi tiến trình thực sự không còn chạy.
> `commandStatus`/`commandMessage` là field tùy chọn: client cũ không gửi → Server
> chỉ biết lệnh đã ACK; Server cũ bỏ qua field lạ (không đổi schema cũ).
>
> **CONFIG_SYNC áp dụng bất đồng bộ**: client xử lý CONFIG_SYNC trên luồng nền
> riêng để không chặn đọc socket (heartbeat/STOP/INPUT_EVENT vẫn được xử lý ngay).
> ACK vì thế có thể đến sau vài trăm ms tới vài giây (reg/netsh/ipconfig). Client
> chỉ gửi `APPLIED` khi hosts đã ghi và đọc lại xác minh, DNS cache đã flush, và
> mọi app bị chặn không còn chạy; nếu flush DNS thất bại thì báo `PARTIAL` vì
> tên miền đã cache có thể còn truy cập được tới khi hết hạn.

- Parser xử lý lenient: ACK payload khớp `{}`, `{"commandId": "..."}` và payload mở rộng ở trên.
- **Tương thích ngược**: Server cũ bỏ qua các field lạ; Client cũ không gửi ACK CONFIG_SYNC nên Server chỉ biết "đã gửi", không coi là đã áp dụng. Client mới nhận `configRevision=0` (Server cũ) vẫn gửi ACK bình thường.

### 3.6 PAIR_REQUEST → `PairRequestPayload` (Client gửi khi muốn ghép đôi lần đầu)
| Field | Type | Mô tả |
|---|---|---|
| `pin` | String | Mã PIN 6 số do phụ huynh sinh từ Server GUI (`[ ➕ Thêm thiết bị mới ]`), còn hạn 5 phút |
| `deviceName` | String | Tên thiết bị muốn ghép đôi |
| `deviceType` | String | `"DESKTOP"` hoặc `"MOBILE"` |
| `osVersion` | String | Hệ điều hành |
| `ipAddress` | String | Địa chỉ IP |
| `macAddress` | String | Địa chỉ MAC |

```json
{
  "pin": "482913",
  "deviceName": "Laptop-ConTrai",
  "deviceType": "DESKTOP",
  "osVersion": "Windows 11",
  "ipAddress": "192.168.1.50",
  "macAddress": "AA-BB-CC-DD-EE-FF"
}
```

> `clientId` trong envelope của PAIR_REQUEST phải là UUID định danh bền vững đã lưu trong `client_identity.json` — Server cấp `deviceToken` gắn với chính `clientId` này (UPSERT 1 dòng duy nhất).

### 3.7 PAIR_RESPONSE → `PairResponsePayload` (Server trả lời PAIR_REQUEST)
| Field | Type | Mô tả |
|---|---|---|
| `success` | boolean | `true` = ghép đôi thành công, `false` = bị từ chối |
| `deviceToken` | String (nullable) | UUID token cấp quyền kết nối — chỉ có khi `success = true` |
| `message` | String | Thông điệp kết quả: `"PAIRED"` khi thành công, hoặc lý do từ chối (`"INVALID_PIN"` / `"PIN_EXPIRED"` / `"PIN_ALREADY_USED"`) |

```json
{
  "success": true,
  "deviceToken": "550e8400-e29b-41d4-a716-446655440000",
  "message": "PAIRED"
}
```

> Sau khi nhận `success = true`, Client lưu `deviceToken` vào `client_identity.json`, đóng phiên ghép đôi và chuyển sang chạy ngầm với HANDSHAKE kèm `deviceToken`. Client gửi PAIR_REQUEST phải đợi PAIR_RESPONSE rồi ngắt kết nối (không giữ phiên).

### 3.8 UNPAIR → `UnpairPayload` (Server gửi khi phụ huynh XÓA thiết bị khỏi danh sách quản lý)
| Field | Type | Mô tả |
|---|---|---|
| `reason` | String | Lý do thu hồi ghép đôi (hiển thị cho người dùng máy con, ví dụ `"Thiết bị đã bị xóa khỏi danh sách quản lý"`) |

```json
{
  "reason": "Thiết bị đã bị xóa khỏi danh sách quản lý"
}
```

> **Luồng thu hồi (Server → Client)**: khi phụ huynh bấm `[ 🗑️ Xóa thiết bị ]` với client đang ONLINE, server gửi `UNPAIR` qua phiên hiện hành rồi ĐÓNG socket ngay sau đó. Phía client nhận `UNPAIR`: khôi phục mạng (`resumeNetwork` — gỡ firewall rule/hosts block), xóa file `client_identity.json` (mất deviceToken → hết quyền kết nối) rồi quay về màn hình ghép đôi lần đầu. Client bị xóa sẽ không handshake lại được — token đã bị xóa khỏi bảng `clients` (cascade).

### 3.9 ACTIVITY_REPORT → `ActivityReportPayload` (Client gửi định kỳ báo cáo hoạt động — Activity Monitoring)
| Field | Type | Mô tả |
|---|---|---|
| `activeWindowTitle` | String | Tiêu đề cửa sổ đang active/focus, ví dụ `"Google Chrome - Bài tập Toán"`; rỗng/không xác định → chuỗi rỗng |
| `activeProcessName` | String | Tên tiến trình của cửa sổ active, ví dụ `"chrome.exe"`; không xác định → chuỗi rỗng |
| `activeUrlOrDomain` | String | **(Mở rộng 10)** Với Cốc Cốc, Chrome, Edge, Brave, Opera và Vivaldi, extension opt-in gửi **chỉ hostname/domain**; mỗi extension instance chọn đúng browser profile và Client chỉ gắn domain theo tiến trình foreground tương ứng. Extension tắt/mất kết nối → chuỗi rỗng (không fallback sang full URL UIA cho các Chromium này). Trình duyệt khác vẫn dùng UIA nếu lấy được. Extension chỉ kết nối tới Client trên loopback. Server lưu vào bảng `activity_logs` để menu "Chặn nhanh" điền sẵn domain 1-click |
| `topProcesses` | List&lt;String&gt; | Tối đa 5 tiến trình ứng dụng tiêu biểu đang chạy |
| `timestamp` | long | Thời điểm thu thập, **epoch millis** |

```json
{
  "activeWindowTitle": "Nhập câu lệnh cho Gemini - Google Chrome",
  "activeProcessName": "chrome.exe",
  "activeUrlOrDomain": "gemini.google.com",
  "topProcesses": ["chrome.exe", "notepad.exe"],
  "timestamp": 1727400000000
}
```

> **Tương thích ngược (lenient)**: field `activeUrlOrDomain` thêm vào GIỮA payload —
> server cũ bỏ qua field lạ (FAIL_ON_UNKNOWN_PROPERTIES=false), client cũ không gửi →
> server nhận chuỗi rỗng/mặc định. Cả hai hướng đều không vỡ protocol.

> **Chu kỳ gửi**: mặc định 5 giây/lần (cấu hình được qua `ClientConfig.activityIntervalMs`), lần đầu sau 5 giây; chạy scheduler RIÊNG trên client — không block heartbeat/COMMAND. Server lưu mỗi báo cáo vào bảng `activity_logs` (process + title của cửa sổ active) và cập nhật `session.lastActivity` cho Dashboard hiển thị tức thời ("Đang mở: ..."). Bảng `activity_logs` có FK cascade — xóa client (`deleteClient`) cũng xóa sạch nhật ký hoạt động. Thu thập phía client là best-effort: môi trường không hỗ trợ (headless/test/hệ không Windows) trả về payload rỗng, KHÔNG BAO GIỜ ném exception làm chết scheduler.

> **Chromium**: extension được cài thủ công trong từng trình duyệt và yêu cầu người dùng xác nhận quyền `tabs`; bật mặc định sau khi cài, có nút Pause/Resume và chọn profile trình duyệt. Mỗi profile chỉ lưu domain riêng để không gắn domain nền của Chrome vào cửa sổ Edge (hoặc ngược lại). Chỉ domain active được gửi tới `127.0.0.1:8765`; Client kiểm tra chính xác extension origin, và không mở cổng ra LAN. Extension không đọc nội dung trang. Không thêm message type hoặc field mới; `activeUrlOrDomain` hiện có tiếp tục được dùng.

### 3.10 Live Screen Streaming (Mở rộng Screen Streaming)
#### STREAM_CONTROL → `StreamControlPayload` (Server gửi lệnh điều khiển stream đến Client)
| Field | Type | Mô tả |
|---|---|---|
| `action` | String | `"START"` (bắt đầu gửi frame) hoặc `"STOP"` (dừng gửi frame). Trường này phân biệt hoa/thường; giá trị không đúng → mặc định `STOP` |
| `width` | int | Chiều rộng khuyến nghị của frame ảnh (px). `0` = client dùng kích thước mặc định của própria (không ép) |
| `height` | int | Chiều cao khuyến nghị của frame ảnh (px). `0` = client dùng kích thước mặc định |
| `quality` | double | Chất lượng nén JPEG (0..1) khuyến nghị. Client có thể giảm nếu băng thông hạn chế |
| `fps` | long | Tần suất gửi frame khuyến nghị (ảnh/giây). Client có thể chậm hơn nếu quá tải, nhưng không được gửi nhanh hơn

```json
{
  "action": "START",
  "width": 960,
  "height": 0,
  "quality": 0.7,
  "fps": 5
}
```

> **Luồng stream**: Server gửi `STREAM_CONTROL {action=START}` xuống client ONLINE. Client kích hoạt thread chụp màn hình riêng, gửi frame ảnh JPEG định kỳ theo `fps` khuyến nghị (mặc định 5 FPS ~ 200ms/frame). Server nhận frame qua `STREAM_FRAME` và hiển thị realtime trên `RemoteScreenDialog`. Khi người dùng đóng dialog hoặc bấm dừng, server gửi `STREAM_CONTROL {action=STOP}`. Client dừng thread, giải phóng `Robot`/luồng. Không có ACK bắt buộc cho gói này.

#### STREAM_FRAME → `ScreenFramePayload` (Client gửi frame ảnh JPEG về Server)
| Field | Type | Mô tả |
|---|---|---|
| `width` | int | Độ rộng frame ảnh (px) |
| `height` | int | Độ cao frame ảnh (px) |
| `jpegBase64` | String | Ảnh JPEG nén, mã hóa Base64 thành 1 dòng — dữ liệu thô sau khi nén `BufferedImage` |
| `quality` | double | Chỉ số chất lượng JPEG thực tế dùng để nén (debug/metric, không dùng để decode) |
| `seqNo` | long | Chỉ số tuần tự frame trong phiên stream (0-based, tăng dần) — server dùng để phát hiện thiếu frame/đổi thứ tự |
| `tsMs` | long | Thời điểm chụp frame, **epoch millis** — server dùng để hiển thị + đo latency

```json
{
  "width": 960,
  "height": 540,
  "jpegBase64": "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBD...",
  "quality": 0.7,
  "seqNo": 142,
  "tsMs": 1728000000123
}
```

> **Tương thích ngược (lenient)**: 2 message type mới (Mục 3.10) không có trong protocol cũ — server cũ/client cũ không gửi/nhận, không ảnh hưởng đến heartbeat/command/config luồng cũ. Parser chiến thuật `FAIL_ON_UNKNOWN_PROPERTIES = false` nên cả 2 phía đều không vỡ khi gặp field mới không biết trước.

### 3.11 Remote Input Control (chuột/bàn phím có đồng ý) — Mở rộng 3.6

Tính năng này CHỈ hoạt động khi cửa sổ xem màn hình (`RemoteScreenDialog`) của đúng Client đang mở. Server không bao giờ tự bật điều khiển, không broadcast input, không gửi input khi Client chưa chấp thuận phiên hiện tại. Không có clipboard, truyền file, chạy lệnh hay keylogging — chỉ chuyển tiếp sự kiện chuột/bàn phím do Server gửi trong phiên đã được người dùng tại Client chấp thuận.

#### INPUT_CONTROL → `RemoteInputControlPayload` (Server → Client: xin phép / dừng)
| Field | Type | Mô tả |
|---|---|---|
| `sessionId` | String | UUID của phiên điều khiển do Server sinh; mọi `INPUT_EVENT`/`INPUT_ACK` phải mang đúng giá trị này |
| `action` | String | `"REQUEST"` = xin người dùng Client chấp thuận; `"STOP"` = thu hồi phiên ngay |
| `consentTimeoutSeconds` | int | Thời gian tối đa (giây) để người dùng Client bấm Chấp nhận; hết hạn → không bắt đầu. `0` = mặc định 20 |
| `maxSessionSeconds` | int | Thời lượng tối đa của phiên sau khi chấp nhận; hết hạn → Client tự dừng và phải xin đồng ý lại. `0` = mặc định 300 |

```json
{
  "sessionId": "0d6f6a54-6a1f-4f0e-9a4e-2f2f3c7d8b11",
  "action": "REQUEST",
  "consentTimeoutSeconds": 20,
  "maxSessionSeconds": 300
}
```

#### INPUT_EVENT → `RemoteInputEventPayload` (Server → Client: sự kiện đã được phép)
| Field | Type | Mô tả |
|---|---|---|
| `sessionId` | String | Phiên đã được Client chấp thuận |
| `eventType` | String | Allowlist: `MOUSE_MOVE`, `MOUSE_DOWN`, `MOUSE_UP`, `MOUSE_WHEEL`, `KEY_DOWN`, `KEY_UP` |
| `x` | int | Tọa độ X theo pixel của frame đang xem (chỉ sự kiện chuột). Phải thỏa `0 <= x < frameWidth` |
| `y` | int | Tọa độ Y theo pixel của frame đang xem (chỉ sự kiện chuột). Phải thỏa `0 <= y < frameHeight` |
| `button` | int | `MOUSE_DOWN`/`MOUSE_UP`: `1` trái, `2` giữa, `3` phải. `MOUSE_WHEEL`: số nấc cuộn, âm/dương trong `-10..10`. Các loại khác bỏ qua |
| `keyCode` | int | Mã phím AWT `KeyEvent.VK_*` cho `KEY_DOWN`/`KEY_UP`; phải trong `1..255` |
| `frameWidth` | int | Độ rộng frame lúc Server gửi sự kiện (dùng để kiểm tra tọa độ, `1..4096`) |
| `frameHeight` | int | Độ cao frame lúc Server gửi sự kiện (`1..4096`) |
| `seqNo` | long | Số thứ tự tăng đơn điệu trong phiên; Client bỏ qua gói có `seqNo` không lớn hơn gói đã nhận (chống phát lại/gói trễ) |

```json
{
  "sessionId": "0d6f6a54-6a1f-4f0e-9a4e-2f2f3c7d8b11",
  "eventType": "MOUSE_MOVE",
  "x": 480,
  "y": 270,
  "button": 0,
  "keyCode": 0,
  "frameWidth": 960,
  "frameHeight": 540,
  "seqNo": 42
}
```

> Client quy đổi tọa độ frame → tọa độ màn hình tuyệt đối bằng vùng desktop ảo hiện tại của chính nó (`GraphicsEnvironment`), không nhận tọa độ tuyệt đối từ Server. Mọi sự kiện sai phiên, sai thứ tự, sai tọa độ/loại/giới hạn tốc độ đều bị từ chối an toàn và không chạm tới `Robot`.

#### INPUT_ACK → `RemoteInputAckPayload` (Client → Server: kết quả đồng ý/trạng thái)
| Field | Type | Mô tả |
|---|---|---|
| `sessionId` | String | Phiên tương ứng |
| `status` | String | `ACCEPTED` = người dùng đang thao tác tại Client đã chấp nhận; `DECLINED` = từ chối/đóng hộp thoại; `EXPIRED` = hết hạn chờ đồng ý hoặc hết thời lượng phiên; `STOPPED` = người dùng Client bấm “Dừng điều khiển” hoặc Server gửi STOP; `REJECTED` = dữ liệu/phiên không hợp lệ hoặc lỗi inject; `UNAVAILABLE` = Client không có GUI/không thể hiện hộp thoại |
| `message` | String | Mô tả ngắn để Server hiển thị (không chứa nội dung người dùng gõ) |
| `acceptedAtEpochMs` | long | Chỉ có khi `ACCEPTED` — epoch millis lúc chấp nhận |
| `expiresAtEpochMs` | long | Chỉ có khi `ACCEPTED` — epoch millis hết hạn phiên; Server tự dừng không muộn hơn mốc này |

```json
{
  "sessionId": "0d6f6a54-6a1f-4f0e-9a4e-2f2f3c7d8b11",
  "status": "ACCEPTED",
  "message": "Người dùng tại Client đã chấp nhận",
  "acceptedAtEpochMs": 1762660000000,
  "expiresAtEpochMs": 1762660300000
}
```

> **Vòng đời & an toàn**: Server gửi `REQUEST` → chờ tối đa `consentTimeoutSeconds`; chỉ khi nhận `ACCEPTED` đúng `sessionId` mới gửi `INPUT_EVENT`. Server dừng ngay khi viewer đóng, mất kết nối, thiết bị offline, hết `expiresAtEpochMs`, hoặc người dùng Client dừng. Client từ chối mọi `INPUT_EVENT` khi chưa có phiên `ACCEPTED` hiện hành, khi phiên hết hạn/đã dừng, hoặc khi `sessionId`/`seqNo`/dữ liệu không hợp lệ; khi phiên kết thúc Client luôn nhả mọi phím/nút chuột đang giữ. Input không được ghi log nội dung, không lưu DB và không gửi ngược lên Server.
>
> **Tương thích ngược**: Client cũ không biết `INPUT_CONTROL`/`INPUT_EVENT` sẽ bỏ qua dòng đó (parser từ chối enum lạ, chỉ drop gói — không làm hỏng kết nối/live screen) và không gửi `INPUT_ACK`; Server chờ hết hạn đồng ý rồi báo “không phản hồi/không hỗ trợ”, không gửi input. Server cũ không bao giờ gửi 3 loại gói này nên Client mới không bị ảnh hưởng. Không thay đổi field/schema của các message hiện có.

### 3.12 MONITOR_STATUS (Server → Client: trạng thái giám sát cảnh báo)

Server phát gói này để Client hiển thị minh bạch rằng tính năng cảnh báo
chỉ-giám-sát đang bật hay tắt. Đây **chỉ là trạng thái**, tuyệt đối không có
bằng chứng, domain, URL, tiêu đề cửa sổ hay nội dung cảnh báo. Server gửi khi
client handshake xong, khi quản trị viên bật/tạm dừng/lưu cấu hình, và khi
trạng thái theo lịch đổi.

`MonitorStatusPayload`:
| Field | Type | Mô tả |
|---|---|---|
| `active` | boolean | `true` = đang giám sát (bật tay hoặc trong khung giờ) |
| `mode` | String | `"MANUAL"` hoặc `"SCHEDULED"` |
| `description` | String | Mô tả ngắn không nhạy cảm, ví dụ khung giờ/múi giờ |

```json
{
  "active": true,
  "mode": "SCHEDULED",
  "description": "Lịch [MONDAY, TUESDAY] 08:00–11:00 (Asia/Ho_Chi_Minh)"
}
```

> **Minh bạch & giới hạn**: Client chỉ hiển thị thông báo trạng thái và ghi log
> `active/mode`; không nhận và không hiển thị evidence. Không thay đổi
> `ACTIVITY_REPORT` hiện có: kể cả khi `active=false`, telemetry nền hiện hữu
> vẫn tiếp tục nếu Client đang bật. Client cũ không biết loại gói này sẽ drop
> đúng một dòng và giữ kết nối (parser từ chối enum lạ). Server cũ không gửi
> gói này nên Client mới chỉ hiển thị khi có trạng thái thật.

### 3.13 Idle policy (khóa phiên sau thời gian không thao tác)

Chính sách này mặc định **tắt** và được quản trị viên bật/tắt riêng cho từng
Client đang quản lý. Khi bật, Client đo khoảng thời gian từ lần input chuột/
bàn phím gần nhất bằng API idle của Windows; chỉ đọc thời điểm input cuối,
không cài hook, không ghi phím bấm và không gửi nội dung input. Bộ đếm bắt
đầu từ lúc Server bật chính sách và reset khi có thao tác:

- từ 5 giây: cảnh báo vàng;
- từ 10 giây: cảnh báo đỏ;
- từ 15 giây: Client yêu cầu Windows khóa phiên hiện tại.

#### IDLE_POLICY → `IdlePolicyPayload` (Server → Client)
| Field | Type | Mô tả |
|---|---|---|
| `enabled` | boolean | Bật/tắt chính sách idle; trạng thái không được khôi phục ngầm sau khi Server khởi động lại |

```json
{
  "type": "IDLE_POLICY",
  "clientId": "server",
  "timestamp": 1727280000,
  "payload": {"enabled": true}
}
```

#### IDLE_STATUS → `IdleStatusPayload` (Client → Server)
| Field | Type | Mô tả |
|---|---|---|
| `state` | String | Một trong `DISABLED`, `ACTIVE`, `WARNING_YELLOW`, `WARNING_RED`, `LOCKED`, `LOCK_FAILED`, `UNSUPPORTED`; gửi khi trạng thái đổi và gửi lại trạng thái hiện tại khi policy được áp dụng lại sau reconnect |

```json
{
  "type": "IDLE_STATUS",
  "clientId": "client-uuid",
  "timestamp": 1727280000,
  "payload": {"state": "WARNING_YELLOW"}
}
```

`LOCKED` chỉ báo Windows chấp nhận lệnh khóa; `LOCK_FAILED` báo thực thi thất
bại; `UNSUPPORTED` báo OS/API không hỗ trợ. Server hiển thị trạng thái này
nhưng không dùng nó để ra lệnh điều khiển khác. Khi Client kết nối lại, Server
gửi lại trạng thái policy hiện tại; sau mỗi lần Server restart, policy mặc
định tắt. Client cũ sẽ bỏ qua `IDLE_POLICY`; Server cũ không gửi policy nên
Client mới không tự bật. `MONITOR_STATUS` và các schema khác không bị tái sử
dụng hoặc thay đổi.