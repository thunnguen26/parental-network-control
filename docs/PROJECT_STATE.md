# CURRENT PROJECT STATE & TASK LOG

## Tổng hợp chức năng và cơ chế hệ thống (2026-12-23)
- **Bổ sung cảnh báo khi vi phạm hạn mức:** Rule Engine gửi `COMMAND/ALERT` tới Client khi phát hiện ngoài khung giờ, hết thời gian hoặc vượt quota lưu lượng; giữ nguyên lệnh `PAUSE_NETWORK`. Mỗi lý do chỉ cảnh báo một lần trong một chu kỳ vi phạm; chu kỳ mới sau khi điều kiện được gỡ sẽ cảnh báo lại. Dùng schema `ALERT`/`COMMAND` sẵn có, không đổi protocol.
- Đã sửa `parental-server/.../RuleEvaluationEngine.java`, thêm regression tests vào `RuleEvaluationEngineTest.java`, và cập nhật mô tả `docs/PROTOCOL.md`.
- Kiểm thử Server sau thay đổi: `mvn -o -pl parental-server -am -DskipClean=true -DforkCount=1 test` đạt **331/331**; kiểm tra lại Rule Engine + TCP tích hợp đạt **21/21**; kiểm tra xử lý ALERT và notifier phía Client đạt **30/30**. Chưa xác minh popup trực tiếp trên Client Windows.
- Đã đối chiếu `docs/PROTOCOL.md`, `docs/ROADMAP.md`, `docs/PROJECT_STATE.md` và source chính để trả lời cách các chức năng thu thập dữ liệu/truyền tin/cưỡng chế.
- Tóm tắt các nhóm: TCP + ghép đôi/token; metrics OSHI và quota; activity UI Automation/extension; enforcement domain/process/network; điều khiển nguồn; idle lock; xem màn hình/remote input có consent; MONITOR-ONLY và Gemini tùy chọn.
- Nhấn mạnh giới hạn quyền riêng tư: `ACTIVITY_REPORT` tiêu chuẩn có thể chứa tên tiến trình, tiêu đề cửa sổ và domain/URL; extension Chromium chỉ gửi hostname và không đọc nội dung trang, nhưng browser khác có thể dùng UIA lấy URL. Cần phân biệt telemetry activity với evidence MONITOR-ONLY đã giảm thiểu dữ liệu.
- Phần rà soát chức năng/quyền riêng tư phía trên là phân tích source; phần cảnh báo hạn mức được triển khai riêng trong lượt này như ghi ở đầu mục. Popup chưa được xác minh trực tiếp trên Client Windows.
- Bước kế tiếp: xác minh thủ công trên Client/Server Windows rằng cảnh báo xuất hiện khi hết quota/ra ngoài giờ, không bị lặp mỗi chu kỳ, và mạng vẫn được tạm dừng theo chính sách hiện hành.

## Triển khai chính sách khóa khi Client không thao tác (2026-12-15)
- Đã thêm lựa chọn bật/tắt riêng từng Client trên Dashboard. Khi bật: cảnh báo vàng sau 5 giây, đỏ sau 10 giây và gọi `LOCK_SESSION` sau 15 giây; thao tác chuột/bàn phím reset bộ đếm. Mặc định tắt và không khôi phục ngầm sau khi Server restart.
- Client Windows chỉ đọc thời điểm input cuối qua `GetLastInputInfo`; không cài hook, không ghi nội dung phím/chuột. Cảnh báo không modal trên Client; Dashboard hiển thị badge trạng thái. Client báo về các trạng thái idle theo schema mới.
- Mở rộng `PROTOCOL.md` Mục 2/3.13 bằng `IDLE_POLICY` (Server→Client) và `IDLE_STATUS` (Client→Server); không tái sử dụng `MONITOR_STATUS`.
- Thay đổi code: `parental-common` thêm `IdleState`, `IdlePolicyPayload`, `IdleStatusPayload` và parser; `parental-client` thêm provider Windows, controller, cảnh báo, nối TcpClientEngine/ClientApp; `parental-server` thêm lưu policy/status trong bộ nhớ, gửi policy sau handshake, nhận callback trạng thái, điều khiển Dashboard và dọn policy khi unpair.
- Kiểm thử: `mvn -o -DskipClean=true -DforkCount=1 test` → **BUILD SUCCESS, 656/656**, 0 failure/error/skip. Thêm test parser, controller ngưỡng/reset/one-shot lock/disable và TCP server policy/status qua socket thật. `git diff --check` sạch.
- **Chưa xác minh thực tế trên hai máy Windows:** cần bật policy từ Dashboard, để Client không thao tác đủ 15 giây, thử reset bằng input ở ngưỡng vàng/đỏ và xác nhận phiên Windows được khóa; xác minh reconnect và phiên unlock. Không mở thử trên máy đang cần thao tác vì khóa xảy ra nhanh.
- Nhánh hiện tại: `feature/activity-monitoring-and-remote-input-fixes`; chưa commit/push. Thay đổi khác có sẵn trong worktree được giữ nguyên.
- Bước tiếp theo: kiểm thử thủ công trên Client Windows được quản lý, sau đó xem xét PR/merge feature branch theo quy trình dự án.

## Kiểm tra báo cáo sửa DPAPI (2026-12-15 03:48)
- Đọc lại `DpapiGeminiKeyStore` và `DpapiGeminiKeyStoreTest`: cú pháp `ConvertFrom-SecureString -SecureString $s` đã đúng; script dùng `-ErrorActionPreference='Stop'`, file tạm, kiểm tra file đích và `.Trim()` khi giải mã. Test dùng key giả; không kiểm tra Gemini live API hoặc key thật.
- Lần chạy độc lập `mvn -o -DskipClean=true -DforkCount=1 test` trong phiên rà soát này: 5 test `DpapiGeminiKeyStoreTest` PASS, nhưng full reactor **FAIL** ở module Server với 4 `NoClassDefFoundError` (`TcpServerEngineIntegrationTest` inner classes và `ServerRemoteInputController`). Vì vậy không xác nhận được full-suite pass từ lần chạy này; cần chạy lại khi không có build khác cùng dùng `target/`, và ghi nhận output của chính lần chạy đó. Không kết luận đây là lỗi logic DPAPI.
- Không sửa Java/test, không dùng key thật, không gọi Gemini API; các thay đổi source chưa commit được giữ nguyên.

## Triển khai cảnh báo CHỈ-GIÁM-SÁT (MONITOR-ONLY) + Gemini tùy chọn (2026-12-15)

### Yêu cầu đã thực hiện
- Tính năng quản lý thiết bị nói chung (không gắn kỳ thi): bật/tắt thủ công hoặc theo lịch ngày/giờ/timezone; mặc định OFF mỗi lần Server khởi động và không tự khôi phục trạng thái bật tay.
- Cảnh báo/bằng chứng CHỈ trên Server/Dashboard. Không chặn domain/app, không pause mạng, không khóa máy, không gửi COMMAND/CONFIG_SYNC từ tính năng này. Không tái sử dụng `blockedDomains`/`blockedProcesses`.
- Bằng chứng tối giản: clientId, loại cảnh báo, app/hostname trước-sau, nguồn, ruleId + version, quality, summary trung tính, thời điểm và hạn. KHÔNG lưu query/fragment/path/tiêu đề/nội dung/clipboard/ảnh. Hostname được chuẩn hóa từ cả URL đầy đủ (bỏ scheme/userinfo/port/path/query/fragment).
- Retention đúng 7 ngày tính từ lúc ghi; job dọn định kỳ. Audit xem bằng chứng lưu bảng riêng, không bị job 7 ngày xóa.
- UI: mode MANUAL/SCHEDULED, trạng thái đang chạy, lịch + timezone, checkbox từng Client + "Chọn tất cả" (gồm máy offline; máy mới ghép đôi không tự chọn), checkbox từng loại cảnh báo + "Chọn tất cả", hiển thị số thiết bị/loại đã chọn, cooldown, retention 7 ngày, bảng cảnh báo gần đây.
- Loại chưa có nguồn dữ liệu (process start/exit, tab created/activated/closed) hiển thị "Chưa hỗ trợ" và bị disable; DAO lọc bỏ nếu cố lưu.
- Minh bạch trên Client: thêm `MONITOR_STATUS` (PROTOCOL.md Mục 3.12). Server gửi sau handshake, khi bật/tạm dừng/lưu cấu hình và khi trạng thái lịch đổi; Client hiển thị thông báo trạng thái qua kênh thông báo hiện có. Không gửi evidence/nội dung cảnh báo xuống Client. OFF/ngoài lịch chỉ dừng luật/API của tính năng mới; `ACTIVITY_REPORT`/`activity_logs` hiện có vẫn chạy.
- AI tùy chọn: Gemini Developer API; tắt mặc định. Chỉ gọi khi đang giám sát, AI bật, đã có key/model và luật/pattern đã khớp. Có throttle 300 giây cho mỗi (thiết bị băm + loại) và tối đa 10 request/300 giây. Prompt chỉ có loại cảnh báo, nhóm, số lần, cửa sổ, quality và mã thiết bị băm SHA-256 8 hex — không có domain/URL/title/clientId thô/key. AI lỗi không làm mất cảnh báo luật.
- API key chỉ ở Server, lưu bằng DPAPI (PowerShell `ConvertFrom-SecureString`, file trong `%APPDATA%\parental-network-control\gemini.key`), truyền qua stdin (không nằm trên command line), không log, không commit, không gửi Client. UI quản trị viên có nhập key dạng che, kiểm tra kết nối + lấy danh sách model `generateContent`, đổi/xóa key. Không hard-code tên model.

### File đã thêm/sửa
- Thêm `parental-server/.../monitor/`: `MonitorMode`, `MonitorAlertType`, `MonitorProfile`, `MonitorAlert`, `MonitorValues`, `MonitorDao`, `MonitorRuleEngine`, `MonitorAiAdvisor`.
- Thêm `parental-server/.../monitor/ai/`: `GeminiApi`, `GeminiApiException`, `HttpGeminiApi`, `GeminiKeyStore`, `DpapiGeminiKeyStore`, `GeminiMonitorAiAdvisor`.
- Thêm `parental-server/.../gui/MonitorConfigDialog.java`; sửa `ServerDashboardFrame` (nút "Giám sát cảnh báo"), `TcpServerEngine` (wiring, broadcast trạng thái, getters), `DatabaseManager` (bảng/profile/cột mới).
- Thêm `parental-common/.../payload/MonitorStatusPayload.java`; sửa `MessageType`, `JsonProtocolParser`; sửa `docs/PROTOCOL.md` Mục 2 + 3.12.
- Client: `TcpClientEngine` xử lý `MONITOR_STATUS` + hiển thị; `ActionDispatcher.notifyUser`.
- Test mới: `MonitorRuleEngineTest` (13), `MonitorDaoTest` (8), `MonitorMonitoringIntegrationTest` (2, SQLite file + TCP loopback thật), `GeminiMonitorAiAdvisorTest` (5, offline), `MonitorStatusProtocolTest` (2); `ActionDispatcherTest` +1.

### Kiểm thử đã chạy thật
- Full reactor: `mvn -DskipClean=true -DforkCount=1 test` → **BUILD SUCCESS, exit 0**, tổng **620 test**: common 35, desktop-ui 3, server 295, client 287; 0 failure, 0 error, 0 skipped. Log: `out/full-test-final.log`.
- Focused: `mvn -DskipClean=true -pl parental-common,parental-server,parental-client -am -Dtest=MonitorStatusProtocolTest,MonitorMonitoringIntegrationTest,MonitorRuleEngineTest,MonitorDaoTest,GeminiMonitorAiAdvisorTest,ActionDispatcherTest -Dsurefire.failIfNoSpecifiedTests=false test -DforkCount=1` → **51/51 pass** (2 protocol + 28 server + 21 client).
- Integration thật: SQLite file + socket TCP loopback, handshake hợp lệ, ACTIVITY_REPORT thật → bảng `monitor_alerts`; xác nhận GAP khi offline, không có dòng `command_logs`, không phát COMMAND, và `MONITOR_STATUS` không chứa domain.
- Retention 7 ngày được test biên: còn 1 ms trước hạn → giữ; đúng mốc hết hạn → xóa; audit vẫn còn.

### CHƯA XÁC MINH / GIỚI HẠN
- **Gemini live API: CHƯA TEST THẬT** — không có key thật trong môi trường này và không hỏi key qua chat. Đã test offline prompt/throttle/parser/provider validation bằng fake; không phải live smoke test.
- **DPAPI lưu/đọc key: CHƯA TEST với key thật** trên tài khoản Windows thật. Cần chạy thủ công: mở dialog → nhập key → "Lưu khóa & kiểm tra" → khởi động lại Server → "Kiểm tra kết nối".
- **Hiển thị trên Client bằng system tray: CHƯA xem trực quan**; đã test logic `ActionDispatcher.notifyUser` và gói `MONITOR_STATUS`, nhưng chưa chạy 2 máy Windows với tray thật.
- Chưa test extension/browser thật vì lượt này không đổi extension; dữ liệu domain kế thừa từ kiểm thử trước. Chưa có event process/tab nên các loại đó vẫn disabled.
- Giới hạn đã biết: snapshot 5 giây có thể bỏ lỡ chuyển đổi nhanh; "rời foreground" không phải "đóng app"; "domain active đổi" không chứng minh tab mới; không có TLS cho kênh TCP hiện tại.
- **Phân quyền:** ứng dụng hiện chưa có đăng nhập/vai trò. Bằng chứng chỉ mở được từ Dashboard cục bộ trên máy Server, không có trang từ xa; vì vậy chưa đáp ứng đầy đủ "chỉ người được phân quyền xem evidence" khi nhiều người dùng chung máy Server. Cần bổ sung phân quyền trước khi triển khai thực tế.

### Bước tiếp theo
1. Chủ dự án tự cấu hình key Gemini trên máy Server và cho phép live smoke test; ghi lại thời điểm/model nhưng không ghi key.
2. Kiểm tra thủ công DPAPI (lưu/đọc/xóa key) và thông báo tray trên 2 máy Windows.
3. Quyết định có cần TLS trước khi mở rộng dữ liệu, và có giữ `activeWindowTitle` trong telemetry nền hay không.


## Đối chiếu báo cáo LTM-cki-final với source hiện tại (2026-12-15 02:30)
- Đã đối chiếu báo cáo với `PROTOCOL.md`, mã nguồn Client/Server, extension Chromium, trạng thái dự án và roadmap. Chỉ rà soát tĩnh; không sửa báo cáo hoặc mã nguồn, không chạy test mới.
- Phần kiến trúc TCP/JSON, SQLite, ghép đôi/token, heartbeat/reconnect, activity, metrics, xem màn hình, chính sách chặn và giới hạn quản lý tiến trình theo PID nhìn chung phù hợp. Mục tiêu hỗ trợ đa hệ điều hành chỉ hoàn thành một phần là mô tả đúng.
- Báo cáo đã lỗi thời ở điều khiển chuột/bàn phím: bảng mục tiêu/kết luận ghi chưa triển khai, trong khi source hiện có luồng điều khiển có xin đồng ý ở Client, chỉ báo trạng thái, STOP, timeout và giới hạn input. Cần phân biệt đã có code/test với xác minh Robot/GUI thật trên Windows chưa hoàn tất.
- Báo cáo chưa mô tả extension Chromium domain-only (cài riêng từng trình duyệt, gửi hostname tab HTTP/HTTPS qua loopback); không nên khẳng định mọi trình duyệt chỉ lưu domain vì một số browser ngoài extension vẫn có thể đi theo UIA. `activity_logs` hiện lưu cả tiêu đề cửa sổ và `active_url_or_domain`, lần lượt giới hạn 2.000/500 ký tự.
- Working tree đang có phần cảnh báo MONITOR-ONLY mới, chưa được thể hiện trong báo cáo: cấu hình thủ công/theo lịch, chọn thiết bị/loại cảnh báo, watchlist domain, cảnh báo thay đổi foreground/domain, chuyển đổi lặp và Client offline; tab lifecycle/process start-exit vẫn chưa hỗ trợ. Các lớp Gemini hiện chưa được nối vào engine/UI; giao diện vẫn ghi AI tắt/NOT TESTED. Đây là trạng thái source hiện tại, không khẳng định đã phát hành.
- Bảng kiểm thử trong báo cáo chủ yếu là kịch bản/kết quả mong đợi, chưa phải biên bản kết quả chạy. Bộ 589 test được ghi trong state là lần chạy trước phần monitor mới; trong lượt đối chiếu này chưa chạy test và chưa xác minh GUI/2 máy Windows thật. Không tuyên bố các phần mới đã kiểm thử thành công.
- Việc tiếp theo: cập nhật báo cáo theo đúng phiên bản source được chốt; phân tách chức năng đã code, đã test tự động và đã xác minh thực tế; bổ sung môi trường/kết quả test và nêu rõ giới hạn bảo mật, quyền riêng tư, retention. Chỉ coi AI hoạt động sau khi được wiring/cấu hình và kiểm thử có kiểm soát.

## Rà soát và thiết kế mở rộng URL path (2026-12-15, CHỈ ĐỌC/CHỈ THIẾT KẾ)
- Yêu cầu: khảo sát xem có nên thu thập một phần URL path ngoài hostname để hỗ trợ cảnh báo hành vi; chỉ đọc và thiết kế, không sửa Java/JS/manifest/protocol/schema/UI, không commit/push.
- Đã đọc `docs/PROJECT_STATE.md`, `docs/ROADMAP.md`, `docs/PROTOCOL.md` (Mục 3.9) và đối chiếu source: `service-worker.js` (hostnameFromTabUrl), `BrowserDomainBridge` (normalizeDomain/cache/validate), `WindowsActivityCollector` (PS_SCRIPT UIA + applyBrowserDomain), `ActivityReportPayload`, `ClientHandler` case ACTIVITY_REPORT, `ActivityDao.logActivity`, `ServerDashboardFrame` cột "URL / Domain", `DatabaseManager` cột `active_url_or_domain VARCHAR(500)`.
- **Dữ kiện đã xác minh trong source:** (1) với 6 trình duyệt Chromium, path/query/fragment bị cắt hai lớp — extension chỉ gửi `hostname` và `normalizeDomain` từ chối `/ ? # :`; (2) bridge yêu cầu JSON đúng 2 field nên không thể thêm field vào `/v1/domain` mà không đổi endpoint; (3) với `firefox.exe`/`arc.exe`, `applyBrowserDomain` không thay giá trị UIA nên **full URL (kèm path/query/fragment) có thể đã được lưu** vào `active_url_or_domain`; (4) SQLite không tự ép `VARCHAR(500)`, nhưng `ActivityDao.logActivity` cắt giá trị ở 500 đơn vị UTF-16 trước khi insert và không validate/khử dữ liệu nhạy cảm; (5) dedup hiện gồm URL nên thêm path sẽ tăng số dòng nếu không throttle.
- **Kết quả thiết kế:** bổ sung mục **C7** vào `docs/PROPOSAL_AI_TELEMETRY.md` (vẫn nhãn CHƯA DUYỆT): luồng hiện tại kèm file/symbol; bảng so sánh 4 mức A domain-only / B path chuẩn hóa / C path template / D route category; phân tích query/fragment/path nhạy cảm và cách khử có giới hạn; đề xuất giữ `activeUrlOrDomain` domain-only và thêm field tùy chọn + endpoint bridge v2 (không đổi `/v1`); JSON proposal observed/inference dùng `example.test`; 5 kịch bản anomaly rule-first/AI-later; privacy/retention/audit/TLS; ma trận test với fixture giả; 7 câu hỏi cần duyệt.
- **Rà soát chính xác proposal:** sửa mô tả DAO để phản ánh `truncate(..., 500)`; chuyển `routeCategory` khỏi observed sang inference; làm rõ unsupported schemaVersion bị reject thì không đồng thời ghi `pathSource=unsupported`; percent-encoding phải xử lý separator/dot-segment mã hóa theo hướng reject an toàn. Bổ sung phát hiện rằng `activeWindowTitle` hiện được gửi/lưu và có nơi ghi DEBUG, nên loại dữ liệu nhạy cảm cần đánh giá rộng hơn path; làm rõ khuyến nghị không lưu title là mục tiêu tương lai, hiện trạng vẫn đang gửi/lưu title. Đây là cập nhật tài liệu, không đổi code.
- **Tiếp tục theo yêu cầu người dùng:** người dùng chọn hoàn thiện proposal, chưa rõ mức path cụ thể. Thêm mục C7.9 khuyến nghị pilot mức D: route-category theo domain/route allowlist, phân loại trong extension, không truyền path thô; nếu chưa khớp thì chỉ giữ domain. Mức C chỉ là phương án sau nếu D thiếu; mức B không bật mặc định. Nêu rõ cần quyết định xử lý `activeWindowTitle` hiện tại trước khi cam kết không lấy dữ liệu cá nhân. Chưa có quyết định triển khai.
- **Góp ý giao diện/vận hành cảnh báo (đang ở mức đề xuất):** áp dụng cho thiết bị được quản lý nói chung; hai kiểu bật là thủ công ON/OFF hoặc tự bật/tắt theo lịch giờ-ngày/timezone. Có checkbox chọn loại cảnh báo và thiết bị, kèm “Chọn tất cả”; bằng chứng chỉ người quản lý được phân quyền xem trên Server. OFF/ngoài lịch thì không gọi AI API; rule xác định vẫn là lựa chọn không cần AI. C8 dùng mô hình giám sát chung `MonitoringProfile`.
- **Rà soát báo cáo DeepSeek:** phần trace hiện trạng và phân biệt tab-created/tab-activated/domain snapshot/process-start với foreground là phù hợp với proposal; điểm cần điều chỉnh là tên và phạm vi mô hình gắn với một loại sự kiện cụ thể, chưa có lựa chọn thủ công/theo lịch, checkbox/select-all và retention. Không chỉnh attachment/báo cáo gốc; nội dung cần dùng đã tích hợp ở mức thiết kế.
- **Thiết kế cảnh báo phía Server:** đối chiếu `TcpClientEngine` (ACTIVITY_REPORT mỗi 5 giây), bridge (snapshot domain), `ClientHandler` (update realtime + DB dedup), `RuleEvaluationEngine` (giờ/quota/usage; không đánh giá activity anomaly) và alert thủ công trên Dashboard. Làm rõ trong C8: `MONITOR_ONLY` chỉ phát cảnh báo/evidence cho người quản lý, tách khỏi `blockedDomains`/`blockedProcesses` và mọi `COMMAND`; rule xác định tạo cảnh báo không phụ thuộc AI, AI tùy chọn chỉ xếp ưu tiên/tóm tắt sau rule match. Chi tiết riêng: rời foreground không có nghĩa app đóng; app đóng thật cần process-exit event. “Chọn tất cả” chỉ gồm thiết bị ghép đôi hiện có và loại cảnh báo đã hỗ trợ; tab-created/tab-activated và process-start/exit cần telemetry mới. Đề xuất retention evidence **7 ngày**, tự xóa; thời hạn này không đổi retention của `activity_logs` hiện có. Đã ghi rõ OFF không tự dừng ACTIVITY_REPORT hiện hữu, chỉ dừng rule/API của tính năng mới.
- **Chưa làm:** không sửa code, không thêm MessageType/field vào `PROTOCOL.md`, không thêm endpoint, không cài telemetry, không chạy service nền, không gọi AI API, không chạy test mới (chỉ tài liệu). Thiết kế chưa được duyệt và chưa triển khai.
- File đã sửa trong lượt này: `docs/PROPOSAL_AI_TELEMETRY.md`, `docs/PROJECT_STATE.md`.

## Git branch handoff (2026-12-15)
- Lượt kiểm tra trước từng ở `main`; người dùng sau đó đã tạo/chuyển sang `feature/activity-monitoring-and-remote-input-fixes`.
- Trạng thái sau lệnh người dùng gửi: local đã chuyển về `main`, `git pull --ff-only origin main` báo `Already up to date`; local `main` đồng bộ với `origin/main`. Nhánh feature `feature/activity-monitoring-and-remote-input-fixes` đã được push tới `ed372fd`, nhưng chưa được merge vào `main` (pull trên main không gộp feature).
- Worktree trên `main` còn untracked `blocked_processes.json`, `docs/`, `lib/`; các mục này không nằm trong commit hiện tại và không tự được gộp qua PR. Nếu cần gộp feature, tạo PR base `main` / compare `feature/activity-monitoring-and-remote-input-fixes` rồi review/merge; chưa có bằng chứng PR đã tạo hoặc merge.
- Người dùng hỏi lấy code của nhánh feature xuống máy mà chưa gộp vào `main`; hướng dẫn an toàn là `git fetch --all --prune`, sau đó `git switch feature/activity-monitoring-and-remote-input-fixes` (không merge vào main). Chưa chạy Git trong lượt hướng dẫn này.

## Yêu cầu mở rộng proposal: phân tích URL path (2026-12-15 00:30)
- Ảnh Dashboard mới cho thấy Edge (`msedge.exe`) đã ghi `www.facebook.com` trên các hoạt động Facebook liên tiếp; xác nhận domain hoạt động khi extension được cài riêng trong Edge.
- Người dùng muốn nghiên cứu mức chi tiết URL path để hỗ trợ cảnh báo hành vi bất thường bằng AI. Đây là mở rộng dữ liệu nhạy cảm so với thiết kế domain-only hiện tại.
- Chưa thay đổi extension, protocol, schema, DB hoặc UI. Bước tiếp: yêu cầu agent rà soát và đề xuất thiết kế có lựa chọn mức thu thập, loại query/fragment, che path có định danh/token, consent/minimization/retention/access controls, test dữ liệu tổng hợp; chỉ thiết kế, chưa triển khai hoặc gửi dữ liệu ra AI API.

## Domain runtime follow-up (2026-12-15 00:15)
- Ảnh Dashboard mới có activity từ `browser.exe` với title Facebook/YouTube nhưng URL/Domain vẫn `—`; Client vẫn kết nối Server và bridge đã bind `127.0.0.1:8765`.
- Log Client sau khi mở browser cho thấy bridge nhận request `profile=chrome`, trong khi foreground `browser.exe` được collector ánh xạ thành `coccoc`; collector báo `profile=coccoc has NO fresh domain yet`. Đây là mismatch trực tiếp giải thích domain trống: cache `chrome` không được gắn vào activity `coccoc`.
- Người dùng báo popup đang chọn `coccoc` và badge `ON`; badge chỉ xác nhận request nào đó nhận 2xx, không chứng minh request của đúng instance Cốc Cốc mang profile `coccoc`. Chưa phân biệt được extension instance khác, bản extension cũ/chưa reload, hoặc popup ở browser context khác.
- Bước tiếp: trong Cốc Cốc reload bản extension hiện tại, chỉ gỡ bản parental-control cũ/trùng nếu có, chọn lại Cốc Cốc trong popup và kiểm tra log có `Browser domain received (profile=coccoc)` rồi `Activity domain source: profile=coccoc supplied a fresh domain`. Không cần đổi IP/firewall; chưa sửa code trong lượt này.
- **Kết quả sau reload/đóng các Chromium khác:** log mới có `Browser domain received (profile=coccoc)` và `Activity domain source: profile=coccoc supplied a fresh domain`; vậy profile mismatch đã được khắc phục ít nhất ở một số chu kỳ, và collector đã có giá trị domain không rỗng. Sau đó cũng có `Browser domain cache cleared (profile=coccoc)` cùng trạng thái `NO fresh domain`, nghĩa là extension có lúc gửi domain rỗng. Chưa có ảnh Dashboard được làm mới sau các report fresh này; bước kế là bấm “Làm mới” nhật ký và đối chiếu dòng mới nhất trước khi điều tra tiếp Server/DB/UI.
- **Ảnh Dashboard mới (00:23, 15/12):** nhật ký đã lưu domain `gemini.google.com` và `playhop.com` cho các hoạt động `browser.exe`; xác nhận toàn tuyến extension → bridge → collector → report → DB/UI hoạt động ít nhất trên một số chu kỳ. Một số dòng browser vẫn là `—` (ví dụ trang mới/tab hoặc URL chưa được gửi trong đúng thời điểm report); chưa kết luận nguyên nhân từng dòng. Hướng xử lý hiện tại là intermittent/blank reporting, không còn lỗi toàn tuyến hay profile mismatch kéo dài.
- **Ảnh Dashboard tiếp theo (00:24:48, 15/12):** có thêm domain khớp title/website `nhaikanji.com`, `accounts.google.com`, `docs.google.com` và `gemini.google.com`. Đây là bằng chứng thực tế mạnh hơn domain cập nhật trên nhiều site khác nhau. Vẫn có dòng `browser.exe` “Thanh địa chỉ và tìm kiếm” không có domain; có thể là tab mới/URL rỗng hoặc timing, cần quan sát thêm nếu muốn xử lý hết các blank. Không có lý do hiện tại để tiếp tục thay đổi luồng Server/DB.
- **Ảnh Facebook trong trình duyệt khác (00:25:47, 15/12):** foreground được nhận diện là `msedge.exe`, title Facebook, domain `—`, trong khi Cốc Cốc có domain. Đây là hành vi dự kiến nếu extension mới chỉ được cài/bật trong Cốc Cốc: extension phải được Load unpacked riêng trong từng browser (Edge/Chrome/Brave/Opera/Vivaldi) và chọn đúng profile; cài ở Cốc Cốc không áp dụng cho Edge. Edge UIA address-bar extraction đã không cung cấp URL trong probe trước đó, nên không có extension thì domain Edge có thể trống. Firefox và ứng dụng Facebook desktop không thuộc hỗ trợ hiện tại.

## Runtime Client output (2026-12-15 00:08)
- Client chạy từ `parental-client/target/classes`, logger hoạt động, bridge bind thành công `127.0.0.1:8765`, TCP nối tới Server `127.0.0.1:8888` và gửi HANDSHAKE.
- Server gửi CONFIG_SYNC rev 1 với 0 blocked domains/processes. Log chưa có `Browser domain received` hoặc `Activity domain source`; chưa có bằng chứng domain runtime trong đoạn output này.
- Client nhận các exit code 1 khi dọn firewall/registry DoH/URLBlocklist vì quyền admin có thể thiếu, nhưng exit 1 cũng có thể là rule/key không tồn tại. `unlockBypassPaths()` log “unlocked” vô điều kiện và không trả kết quả; khi danh sách rỗng, CONFIG_SYNC có thể ACK `APPLIED` dù việc dọn policy cũ chưa được xác minh. Cần rà lại báo cáo kết quả cleanup; chưa sửa code trong lượt này.

## Rà soát domain browser + điều khiển từ xa + đề xuất AI/telemetry (2026-12-14, lượt này)

### A. Domain không cập nhật — đã truy vết, CHƯA xác định nguyên nhân cuối cùng
Đã đọc `docs/PROJECT_STATE.md`, `docs/ROADMAP.md`; rà toàn bộ chuỗi: extension → `BrowserDomainBridge` (Client) → `WindowsActivityCollector.applyBrowserDomain` → `ACTIVITY_REPORT.activeUrlOrDomain` → `ClientHandler` (dedup + `ActivityDao.logActivity`) → Dashboard 4 cột. Không đổi giao thức, không đổi schema.

- **Đã chứng minh bằng test (headless):** khóa `key` trong `manifest.json` sinh đúng extension ID `ijdcimofagalnffdgbffkefpaljagfce`, khớp hằng `EXTENSION_ORIGIN` của bridge. Nếu ai sửa/xóa `key`, test mới `allowedOriginMatchesPinnedManifestKey` fail ngay (trước đây lệch này chỉ hiện ra ở runtime dưới dạng 403).
- **Đã kiểm tra bằng đọc code:** bridge bind `127.0.0.1:8765`, chỉ nhận `Origin` extension, `POST` JSON 2 field, domain normalize (IDN, không path/query), cache tách theo profile, TTL 60 s; collector map `browser.exe→coccoc`, `chrome→chrome`, `msedge→edge`, `brave`, `opera`, `vivaldi`, bỏ URL UIA khi extension tắt; Client gửi field `activeUrlOrDomain`; Server lưu + dedup theo `process+title+url`; `slf4j-simple` vẫn ở scope `runtime` nên cảnh báo “No SLF4J providers were found” phải hết sau khi reload Maven/rebuild.
- **Kết luận trung thực:** không có lỗi nào trong code chứng minh được là nguyên nhân “badge ON mà domain rỗng”. Badge ON nghĩa là extension đã POST và nhận HTTP 2xx, tức bridge đã nhận; điểm còn nghi ngờ chỉ có thể là (a) profile chọn trong popup khác profile mà Client tra, (b) Client đang chạy class cũ, (c) bridge không bind được (port 8765 bận) nên extension nói chuyện với tiến trình khác. Không thể phân biệt ba khả năng này nếu không có log runtime — **chưa xác minh trên máy thật**.
- **Đã thêm chẩn đoán an toàn (không log hostname):** `WindowsActivityCollector` ghi INFO **một lần mỗi khi trạng thái đổi** (`Activity domain source: profile=coccoc supplied a fresh domain` / `... has NO fresh domain yet (extension not installed/off..., wrong browser profile..., Client not rebuilt..., bridge not listening on 127.0.0.1:8765)`); `BrowserDomainBridge` ghi DEBUG khi snapshot hết hạn. Không có hostname/title/path trong bất kỳ dòng log mới.
- **Bước cần người dùng làm (an toàn để gửi lại):** 1) `mvn -pl parental-client -am -DskipTests package`, chạy lại Client; 2) mở Cốc Cốc, xác nhận popup chọn `coccoc` và badge `ON`; 3) gửi các dòng log `Chromium domain bridge listening...`, `Browser domain received (profile=...)`, `Activity domain source: ...` (các dòng này không chứa domain). Nếu thấy `profile=chrome` trong khi máy dùng Cốc Cốc → chọn lại profile trong popup. Nếu không thấy dòng `listening` → kiểm tra port 8765 (`netstat -ano | findstr 8765`).
- Không dùng DNS làm nguồn `activeUrlOrDomain`; DNS chỉ là nguồn riêng trong bản đề xuất.

### B. Điều khiển chuột/bàn phím — tìm và sửa 1 lỗi thật
- Rà lại luồng `RemoteScreenDialog` → `INPUT_CONTROL/INPUT_ACK` → `INPUT_EVENT` → `RemoteInputController` → `RobotInputInjectionDriver`; không thấy thay đổi nào phá consent, indicator, STOP, timeout, rate limit hay guard.
- **Lỗi xác minh được bằng code:** `imagePanel` vẫn để `focusTraversalKeysEnabled = true`, nên **TAB và Shift+TAB bị KeyboardFocusManager tiêu thụ trước `KeyListener`** — focus nhảy khỏi vùng ảnh (sang nút Dừng/các nút khác), Client không nhận phím TAB, và sau đó mọi phím đi vào nút thay vì phiên điều khiển. Đây đúng là nhóm triệu chứng “đã bật điều khiển nhưng gõ không ăn”.
- **Sửa tối thiểu:** thêm `ScreenImagePanel.enableRemoteKeyCapture()` (setFocusable + tắt focus traversal keys), `RemoteScreenDialog.installInputCapture()` gọi hàm này thay cho `setFocusable(true)`. Không đổi phím của component khác, không đổi giao thức.
- **Test hồi quy:** `ScreenImagePanelTest.remoteKeyCaptureForwardsTabInsteadOfTraversal` → pass.
- **CHƯA xác minh:** Robot thật, focus bàn phím thật, ảnh scale/letterbox trên màn hình thật, DPI/đa màn hình, UAC/secure desktop, Client elevated (UIPI). Test hiện có vẫn dùng driver giả.

### C. Đề xuất giám sát hành vi + AI (chỉ thiết kế)
- Tạo `docs/PROPOSAL_AI_TELEMETRY.md` (C1–C6: câu hỏi hành vi/định nghĩa bất thường; ma trận telemetry; event model + sơ đồ luồng; rule-based trước, AI sau; chính sách dữ liệu; kế hoạch test) kèm trade-off và 7 câu hỏi cần chủ dự án duyệt. Đánh dấu rõ PROPOSAL, không thêm MessageType/field vào `PROTOCOL.md`, không viết code, không gọi API AI.

### File đã sửa trong lượt này
- `parental-client/.../activity/WindowsActivityCollector.java` (log trạng thái nguồn domain, không có hostname)
- `parental-client/.../activity/BrowserDomainBridge.java` (DEBUG khi snapshot hết hạn)
- `parental-client/src/test/.../activity/BrowserDomainBridgeTest.java` (+1 test manifest key ↔ origin)
- `parental-server/.../gui/ScreenImagePanel.java` (`enableRemoteKeyCapture`)
- `parental-server/.../gui/RemoteScreenDialog.java` (dùng hàm trên)
- `parental-server/src/test/.../gui/ScreenImagePanelTest.java` (+1 test TAB)
- `docs/PROPOSAL_AI_TELEMETRY.md` (mới), `docs/PROJECT_STATE.md` (mục này)
- Không commit/push; không đụng file untracked khác của người dùng.

### Kiểm thử
- Focused: `mvn -DskipClean=true -pl parental-client,parental-server -am -Dtest=BrowserDomainBridgeTest,WindowsActivityCollectorTest,ScreenImagePanelTest -Dsurefire.failIfNoSpecifiedTests=false test -DforkCount=1` → **BUILD SUCCESS, 43/43** (6 bridge + 30 collector + 7 panel).
- Toàn bộ reactor: `mvn -DskipClean=true -DforkCount=1 test` → **BUILD SUCCESS, 589/589** (33 common + 3 desktop-ui + 267 server + 286 client), 0 failure/error/skip.
- `git diff --check` sạch (chỉ warning LF→CRLF của Git).

## Kiểm tra lại điều khiển từ xa và hướng phân tích hành vi (2026-12-14)
- Chạy lại focused tests: `ScreenImagePanelTest` (6), `ServerRemoteInputControllerTest` (10), `RemoteInputControllerTest` (17), `RemoteInputEngineTest` (4) → **37/37 pass**.
- **Xác minh độc lập sau báo cáo:** chạy `BrowserDomainBridgeTest,WindowsActivityCollectorTest,ScreenImagePanelTest` → **BUILD SUCCESS, 43/43**. Chưa chạy lại full suite; số **589/589** bên dưới là kết quả được báo cáo, không phải lần chạy độc lập này.
- Code hiện có luồng xin đồng ý tại Client, indicator/dừng phiên, focus vùng ảnh sau khi ACTIVE, ánh xạ tọa độ ảnh→frame và inject bằng Robot. Test xác nhận logic và giao thức với driver giả; **chưa xác minh thao tác Robot/GUI thật trên hai máy Windows**, DPI/đa màn hình, focus thực tế hay UAC.
- Chưa có triệu chứng cụ thể mới để tái hiện lỗi điều khiển từ xa, nên lượt này không sửa code điều khiển. Cần checklist thử an toàn trên máy thật và log tương ứng để khoanh vùng.
- Hướng phân tích hành vi AI cần thiết kế trước khi triển khai: tách “tab/domain active” khỏi “DNS/network domain observed”, xác định nguồn dữ liệu, độ tin cậy, thời gian lưu và lỗ hổng khi Client dừng/máy tắt; API AI chỉ nhận đặc trưng tối thiểu và cảnh báo có giải thích, không tự động áp chế.

## Mở rộng domain-only cho Chromium (2026-12-14)
- Theo lựa chọn của người dùng, extension opt-in hỗ trợ Cốc Cốc, Chrome, Edge, Brave, Opera và Vivaldi. Cài riêng trong từng browser, quyền `tabs` được xác nhận trong từng trình duyệt; profile browser có thể chọn trong popup. Extension chỉ gửi hostname của tab active, không gửi nội dung trang, path, query hay fragment; có trạng thái ON/OFF và Pause/Resume.
- Thay `CoccocDomainBridge` bằng `BrowserDomainBridge`: bind `127.0.0.1:8765`, chỉ nhận Origin extension cố định, validate browser ID/domain, lưu cache tách theo browser tối đa 60 giây và xóa profile tương ứng khi Pause. Bridge dừng khi Client shutdown hoặc UNPAIR; lỗi khởi động được log rõ, không làm Client mất kết nối server.
- `WindowsActivityCollector` chọn domain theo process foreground (`browser.exe`, `chrome.exe`, `msedge.exe`, `brave.exe`, `opera.exe`, `vivaldi.exe`) và đúng profile browser, không trộn domain từ browser nền. Khi extension tắt/mất kết nối, không fallback sang full URL UIA cho các Chromium trên. Dữ liệu tiếp tục dùng field `activeUrlOrDomain` sẵn có, không đổi TCP schema/message.
- Đổi chu kỳ lấy mẫu `ACTIVITY_REPORT` mặc định từ 10 giây thành **5 giây**; scheduler vẫn riêng, heartbeat/metrics không đổi.
- Đưa `slf4j-simple` của Client sang runtime scope để log của Client hiện khi chạy từ IntelliJ. `BrowserDomainBridge` log lúc bind và khi domain/profile đổi, chỉ ghi browser profile (không log domain để bảo vệ lịch sử duyệt web).
- Cài theo [hướng dẫn extension](../browser-extension/chromium-domain-monitor/README.md) bằng **Load unpacked** trong từng trình duyệt; xác nhận quyền và kiểm tra browser profile trong popup. Client và browser phải cùng máy; không cần mở firewall LAN hoặc đổi IP server cho bridge loopback.
- **Kiểm thử:** `mvn -pl parental-client -am '-Dtest=BrowserDomainBridgeTest,WindowsActivityCollectorTest,ClientConfigTest,ActivityReportingEngineTest' '-Dsurefire.failIfNoSpecifiedTests=false' test` → **BUILD SUCCESS, 54/54** (5 bridge + 30 collector + 15 config + 4 reporting); `node --check` cho 2 file JS và parse `manifest.json` thành công.
- **Xác nhận runtime đang chờ:** người dùng xác nhận popup chọn Cốc Cốc và badge `ON`; ảnh vẫn ghi `browser.exe`/YouTube nhưng domain trống. Console IntelliJ cho thấy Client chạy từ repo này, nhưng báo `No SLF4J providers were found`; vì vậy không thể biết bridge đã start/nhận profile hay chưa. Đã bật runtime logging và log profile không kèm domain; cần reload Maven, rebuild, restart Client rồi xem `Chromium domain bridge listening...` và `Browser domain received (profile=coccoc)`. Chrome/Edge/Brave/Opera/Vivaldi chưa được kiểm tra runtime sau khi mở rộng; ứng dụng Facebook desktop chỉ ghi process/title nếu Windows UIA nhận diện được, không có domain/web content.
- **Đề xuất ngoài extension (chưa triển khai):** extension cài theo trình duyệt, không theo từng website; nó có thể lấy hostname của tab active ở mọi website HTTP/HTTPS trong trình duyệt được hỗ trợ. UI Automation đọc thanh địa chỉ là fallback nhưng đã không ổn định trên Windows thật. Phương án bổ sung phù hợp là DNS telemetry ở máy Client hoặc resolver do phòng máy quản lý: có thể ghi domain được truy vấn mà không cần extension, nhưng không chứng minh tab nào đang mở, có thể bỏ sót cache/VPN/DoH và không có URL path/nội dung. Nếu triển khai, cần phân biệt rõ “tab active” với “domain được truy vấn”, giữ domain-only, và không gộp dữ liệu DNS vào `activeUrlOrDomain` như thể đó là URL của tab. Chưa đổi giao thức hay roadmap khi chưa chốt phạm vi.

## Rà soát luồng Activity Monitoring (2026-12-14)
- Theo code, Client lấy mẫu `ACTIVITY_REPORT` mặc định mỗi **10 giây**; scheduler chờ 10 giây trước báo cáo đầu tiên. Mỗi lần thu thập Windows gọi PowerShell với timeout **2 giây**; timeout/lỗi trả payload rỗng nên chu kỳ đó không được gửi.
- Server chỉ thêm dòng lịch sử khi chữ ký `process + window title + URL` đổi. Vì vậy đây là nhật ký đổi ứng dụng/tiêu đề/URL, không ghi mỗi lần cuộn trang; Facebook/YouTube có thể giữ nguyên tiêu đề trong SPA nên không tạo dòng mới. Dashboard dialog tự nạp lại theo report đến (throttle 2 giây), không phải polling liên tục.
- Ảnh người dùng gửi sau lần sửa đầu vẫn có URL/Domain `—`. Người dùng xác nhận Server và Client chạy cùng máy, qua IntelliJ, và đã Stop/Run lại Client; do đó lần test này cho thấy chỉ đổi `FindFirst` thành `FindAll` trong cây con FocusedElement vẫn chưa đủ.
- Probe trước đó cho thấy Edit đầu có Value rỗng. Computer Use đọc cây trợ năng của Cốc Cốc mà không xuất URL: có TextField chứa giá trị URL-like dưới nhánh `Window > Toolbar`. Vì toolbar là anh em của nội dung đang focus, code chỉ tìm descendants của FocusedElement không bao phủ thanh địa chỉ.
- **Đã sửa tiếp trong lượt rà soát:** `WindowsActivityCollector` leo lên Window ancestor gần nhất (giới hạn 16 cấp), tìm tất cả Edit trong toàn cửa sổ rồi chọn giá trị không rỗng dạng URL/domain; không log giá trị. Test nguồn script xác nhận tìm trong Window và dùng FindAll.
- Ảnh có hai dòng `msedge.exe / Facebook` ở 07:11:02 và 07:12:02 dù server dedup chữ ký giống nhau trong cùng session. Cần đối chiếu log kết nối/Client để xác định có reconnect/restart hoặc phiên bản ứng dụng khác; chưa kết luận nguyên nhân chỉ từ ảnh.
- **Kiểm thử:** `mvn -DskipClean=true -pl parental-client -am '-Dtest=ActivityReportingEngineTest,WindowsActivityCollectorTest' '-Dsurefire.failIfNoSpecifiedTests=false' test -DforkCount=1` → **BUILD SUCCESS, 30/30** (26 collector + 4 reporting engine). Các test xác minh parser/scheduler với dữ liệu giả; không kiểm tra UIA thật.
- **Probe Windows thật (Client, 2026-12-14):** trước sửa, browser foreground và Edit/ValuePattern tồn tại nhưng giá trị Edit đầu rỗng. Cây trợ năng hiện tại xác nhận TextField URL-like nằm trong Toolbar của Window. Không thu thập/hiển thị giá trị URL.
- **Kiểm thử sau sửa:** focused suite `ActivityReportingEngineTest,WindowsActivityCollectorTest` → **BUILD SUCCESS, 30/30**. Test không xác minh UIA thật; lần sửa mới nhất cần được thử trên Client.
- **Ảnh người dùng gửi lúc 22:10 (14/12):** cột URL/Domain vẫn toàn `—`; do đó chưa có xác nhận runtime rằng sửa tìm Edit trong Window lấy được URL. Ảnh cũng hiển thị đồng hồ Dashboard 22:10 nhưng dòng activity mới nhất khoảng 15:34; vì DB chỉ ghi khi chữ ký activity đổi nên đây là dấu hiệu cần kiểm tra Client còn gửi report/đúng session hay không, chưa đủ để kết luận nếu chưa biết Client đã restart sau lần sửa Window chưa.
- **Ảnh người dùng gửi lúc 22:26 (14/12):** có report mới `msedge.exe` / `(1) Facebook` lúc 22:16, chứng minh Client→Server đang gửi và nhận diện browser/title; URL/Domain vẫn `—`. Vậy đường mạng và activity report chạy, nhưng URL extraction chưa pass trên Edge. Chưa rõ IntelliJ/CLI đã biên dịch class sau sửa Window chưa; cần chẩn đoán UIA RawView/ControlView trên foreground browser mà không in nội dung URL trước khi sửa extractor tiếp.
- **Probe UIA Desktop người dùng gửi sau đó:** `BrowserForeground=False`, 2 browser windows / 2 Edit / 2 ValuePattern / 0 non-empty. Lệnh vẫn dùng delay 5 giây, không phải 15 giây đã hướng dẫn; vì browser không foreground, số liệu này chỉ cho thấy UIA trả Edit rỗng ở cửa sổ nền, chưa kết luận thanh địa chỉ khi Edge active.
- **Probe UIA hợp lệ trên Edge foreground:** `BrowserForeground=True`, 1 top-level Edge window, 1 Edit + 1 ComboBox; 2 ValuePattern và 2 TextPattern nhưng **0 URL-like**; không có LegacyIAccessiblePattern. Tức Edge trên máy này không cung cấp URL qua các UIA pattern đã thử. Ảnh log có `msedge.exe`/title nhưng URL `—` là phù hợp với evidence; tăng phạm vi FindAll hoặc chuyển từ Edit sang ComboBox/TextPattern không đủ để lấy URL.
- Probe UIA tổng hợp trước đó thấy 1 URL-like trên một trong hai browser windows nhưng không phân biệt được trình duyệt nào; không dùng kết quả đó để khẳng định Edge expose URL.
- **Trạng thái hiện tại:** extension Chromium domain-only đã được triển khai ở mục trên, giữ nguyên schema `ACTIVITY_REPORT`. Trình duyệt khác ngoài danh sách chưa được mở rộng; không dùng clipboard/giả lập phím để đọc thanh địa chỉ.

## Cập nhật mới nhất (2026-12-14) — Sửa gốc 3 luồng: chặn tiến trình, chặn website, điều khiển chuột/bàn phím

### Vấn đề người dùng báo (2 máy Windows)
1. Kill tiến trình báo "đã gửi" nhưng app vẫn chạy; chạy Administrator chưa đảm bảo.
2. Chặn tiến trình không ổn định.
3. Chặn website lúc được lúc không; cần áp dụng ngay sau khi gửi chính sách.
4. Live Screen xem được nhưng điều khiển chuột/bàn phím chưa hoạt động.

### Nguyên nhân đã xác minh (bằng code + test, không phải suy đoán)

**A. Chặn tiến trình**
- `taskkill` của Windows trả **exit 1** khi "Access is denied" (một số bản trả 5). `ProcessBlockerManager` chỉ map 5 → Access Denied bị xếp loại `ERROR`; `replaceBlockedProcessesDetailed` chỉ coi `ACCESS_DENIED` là lỗi, nên **CONFIG_SYNC báo APPLIED trong khi app elevated vẫn chạy**. Đây là false-success thật trong code.
- Client coi `taskkill` exit 0 là `KILLED` mà không kiểm tra lại. App có thể tự khởi động lại / còn instance khác, trong khi Server thông báo đã kết thúc.
- Dashboard ghi "Đã gửi lệnh chặn tiến trình ... (client sẽ kill ngay và chặn vĩnh viễn)" chỉ vì socket ghi thành công; ACK không mang kết quả kill nên người dùng không thấy lỗi quyền.

**B. Chặn website**
- Toàn bộ phần áp dụng CONFIG_SYNC (reg DoH × 6 qua `cmd /c`, netsh QUIC, `ipconfig /flushdns`, `nbtstat -R`) chạy **trên luồng đọc socket**. Mỗi lệnh timeout 5 s nên có thể giữ luồng đọc hàng chục giây. Trong lúc đó client không đọc ACK/heartbeat/STOP; watchdog phía client (`heartbeatTimeoutMs`, mặc định 15 s) coi Server "im lặng" và đóng socket → reconnect → Server đẩy lại CONFIG_SYNC (listener onClientConnected) → hiện tượng "lúc được lúc không" và ACK mất.
- Kết quả `ipconfig /flushdns` bị bỏ qua: hosts đã ghi nhưng DNS cache còn bản ghi cũ thì tên miền **vẫn vào được** tới khi hết TTL, nhưng ACK vẫn báo `APPLIED`. Trên máy kiểm tra, `ipconfig /flushdns` trả exit 1 ("requires elevation") — đúng kịch bản Client không elevated.
- Không đọc lại hosts sau khi ghi để xác minh nội dung thực sự nằm trên đĩa.

**C. Điều khiển chuột/bàn phím**
- Sau khi bấm nút "Điều khiển chuột/bàn phím", **focus vẫn ở nút bấm**. Mọi phím gõ đi vào nút (Space/Enter còn có thể dừng phiên) cho tới khi người dùng nhấp vào vùng ảnh — bàn phím trông như "không hoạt động".
- `WindowsSecureDesktopGuard` tìm chuỗi `consent.exe` ở **bất kỳ đâu** trong command line. Một tiến trình có URL/đối số chứa chuỗi đó bị coi là UAC → mọi yêu cầu điều khiển trả `UNAVAILABLE` vĩnh viễn (false negative của consent, không phải bypass).
- STOP/INPUT_EVENT bị trễ bởi cùng nguyên nhân luồng đọc bị chặn ở mục B → input nhả muộn, dễ kẹt phím/nút.

### Thay đổi đã làm
- `docs/PROTOCOL.md` Mục 3.5: thêm field ACK tùy chọn `commandStatus`/`commandMessage`; ghi rõ CONFIG_SYNC áp dụng bất đồng bộ và `APPLIED` chỉ khi hosts ghi + đọc lại xác minh + flush DNS + process + bypass đều đạt.
- `ProcessBlockerManager`: map exit 1/5 → `ACCESS_DENIED`; thêm `STILL_RUNNING` + `killAndVerify` (tasklist xác minh sau taskkill); `BlockResult.accepted()` và `ReplaceResult.applied()` từ chối các trạng thái này; seam `runTaskkill`/`isProcessRunning` để test không chạy lệnh thật; watchdog vẫn kill không xác minh để không nhân đôi lệnh mỗi 2 s.
- `ActionDispatcher`: thêm `DispatchResult` + `dispatchWithResult()` (dispatch cũ giữ nguyên) trả kết quả kill thật; `TcpClientEngine` gửi ACK kèm `commandStatus`/`commandMessage`.
- Server: `ClientHandler` đọc field mới, `ClientSession` lưu, `ClientSessionManager.fireCommandAck`, `ClientConnectionListener.onCommandAck`; Dashboard ghi Event Log `[OK]/[!]` theo kết quả thật. Bỏ câu khẳng định "client sẽ kill ngay".
- `HostsFileManager`: `ApplyResult` thêm `dnsRefreshed`; đọc lại hosts để xác minh; clear cũng flush DNS; message nêu rõ `DNS=FLUSH FAILED`.
- `TcpClientEngine`: CONFIG_SYNC chạy trên executor một luồng riêng (`parental-client-config-apply`), luồng đọc socket không bị chặn; ACK PARTIAL khi DNS chưa flush.
- `RemoteScreenDialog`: khi phiên chuyển ACTIVE, chuyển focus sang vùng ảnh để bàn phím tới đúng đích.
- `WindowsSecureDesktopGuard`: chỉ so khớp TÊN FILE thực thi (basename của `command` hoặc token đầu của `commandLine`); tách hàm thuần để test.

### File đã sửa
- `docs/PROTOCOL.md`
- `parental-client/.../enforcement/ProcessBlockerManager.java`, `ActionDispatcher.java`, `HostsFileManager.java`
- `parental-client/.../network/TcpClientEngine.java`
- `parental-client/.../input/WindowsSecureDesktopGuard.java`
- `parental-server/.../gui/RemoteScreenDialog.java`, `ServerDashboardFrame.java`
- `parental-server/.../network/ClientConnectionListener.java`, `ClientHandler.java`, `ClientSession.java`, `ClientSessionManager.java`
- Test: `ProcessBlockerManagerTest` (+5), `ActionDispatcherTest` (+1), `HostsFileManagerTest` (+2), `ConfigSyncHostsIntegrationTest` (+2), `WindowsSecureDesktopGuardTest` (mới, 4).

### Kiểm thử đã chạy
- Focused (process/website/input): `mvn -DskipClean=true -pl parental-client -am -Dtest=ConfigSyncHostsIntegrationTest,HostsFileManagerTest,ProcessBlockerManagerTest,ActionDispatcherTest,ProcessWatchdogTest,ProcessUnblockFlowTest,WindowsSecureDesktopGuardTest "-Dsurefire.failIfNoSpecifiedTests=false" test -DforkCount=1` → **BUILD SUCCESS, 84/84**.
- Toàn bộ reactor: `mvn -DskipClean=true -DforkCount=1 test` → **BUILD SUCCESS, 577/577** (33 common + 3 desktop-ui + 266 server + 275 client), 0 failure/error/skip.
- `git diff --check` → sạch (chỉ warning LF→CRLF của Git). Không commit/push; không đụng file untracked của người dùng (`blocked_processes.json`, `lib/`, `docs/` vẫn untracked như trước).

### Đã chứng minh bằng test / CHƯA xác minh trên Windows thật
- Đã chứng minh (headless, fake OS): exit 1 → ACCESS_DENIED; taskkill 0 + tasklist còn process → STILL_RUNNING (không ACK, CONFIG_SYNC không APPLIED); ACK mang `commandStatus` tới Server; DNS flush lỗi → `dnsRefreshed=false`; CONFIG_SYNC chậm không chặn ACK lệnh khác; guard không nhầm URL chứa "consent.exe".
- **CHƯA chứng minh**: `taskkill`/`tasklist` thật trên 2 máy Windows; app elevated thật; `ipconfig /flushdns` sau khi chạy Client as Administrator; Chrome/Cốc Cốc còn cache/DoH sau khi flush; Robot thật, focus bàn phím, đa màn hình/DPI; UIPI/UAC. Cần checklist thủ công bên dưới.
- Giới hạn còn lại: Chrome cache DNS nội bộ (~60 s) và connection/QUIC đang mở có thể làm lần truy cập ĐẦU TIÊN vẫn thành công dù hosts đã áp dụng; Windows chặn inject vào cửa sổ elevated (UIPI) và secure desktop — không vượt qua theo thiết kế.

### Bước tiếp theo
1. Người dùng chạy checklist thủ công (2 máy Windows) và gửi log Client/Server cho các bước fail.
2. Nếu còn app elevated không kill được: xác nhận Client chạy elevated cùng session với app (không phải Task Scheduler/service).
3. Cân nhắc tách COMMAND `BLOCK_PROCESS` sang executor giống CONFIG_SYNC nếu `taskkill` thực tế chậm (hiện vẫn chạy trên luồng đọc, tối đa 5 s).
4. Bổ sung denylist tiến trình hệ thống trước khi cho phép chặn tùy ý.

## Cập nhật (2026-11-10) — Chuẩn bị nội dung Chương 2 báo cáo
- Tạo `docs/CHUONG_2_PHAN_TICH_THIET_KE.md` theo khung môn học, đánh số 2.1–2.6; nội dung về yêu cầu, kiến trúc, TCP/LDJSON, SQLite/ERD và quy trình đã đối chiếu mã nguồn.
- Bổ sung mã PlantUML độc lập cho Use Case, Object, Class, State, Sequence, Activity, Component, Deployment và ERD; không đưa các chức năng chưa có (truyền file, shell tùy ý, MySQL) thành chức năng đã triển khai.
- Bổ sung phần diễn giải đặt ngay sau từng sơ đồ, theo cách trình bày của tài liệu mẫu môn học; giải thích tác nhân, quan hệ, luồng và các giới hạn chính.
- Cập nhật `docs/BAO_CAO_DO_AN.md` để bỏ các ghi chú cũ về remote input chưa làm và cập nhật số liệu test/tính năng theo trạng thái gần nhất.
- Kiểm tra cấu trúc 9 khối PlantUML có đủ cặp `@startuml`/`@enduml`; chưa có PlantUML CLI nên chưa kết xuất/kiểm tra trực quan. Cần rà hình sau khi render theo mẫu giảng viên.

## Cập nhật mới nhất (2026-11-09, lượt 14) — Rà soát điều khiển chuột/bàn phím + sửa lỗi luồng chặn tiến trình

### Kết quả rà soát chức năng
- **Điều khiển chuột/bàn phím có triển khai thật**, không chỉ là UI: `RemoteScreenDialog` bắt `MouseListener`/`MouseMotionListener`/`MouseWheelListener`/`KeyListener`, gửi `INPUT_EVENT`; `RemoteInputController` kiểm tra phiên/seq/tọa độ/tốc độ; `RobotInputInjectionDriver` gọi `Robot.mouseMove`, `mousePress`, `mouseRelease`, `mouseWheel`, `keyPress`, `keyRelease`. Phiên chỉ ACTIVE sau khi người dùng tại Client bấm Chấp nhận.
- Luồng thực tế: Server mở viewer → `INPUT_CONTROL REQUEST` → Client hiện hộp thoại → `INPUT_ACK ACCEPTED` → Server gửi sự kiện → Client inject bằng Robot; dừng/mất kết nối/hết hạn → Client `releaseAll()` + ẩn chỉ báo.
- Test headless dùng driver giả nên **chưa thể xác minh Robot thật** trên desktop; cần kiểm tra thủ công trên 2 máy Windows.

### Lỗi đã phát hiện và khắc phục
1. **Chặn tiến trình gần như luôn thất bại trên máy thật:** `ProcessBlockerManager` mặc định dùng `Path.of("blocked_processes.json")` (parent = null), nhưng `saveBlockedProcesses` gọi `Files.createTempFile(null, ...)` → `NullPointerException` bị nuốt và trả `false`. Đã quy path về `toAbsolutePath()`, tạo thư mục cha và ghi/atomic-move vào path tuyệt đối. Đây là nguyên nhân chính khiến lệnh `BLOCK_PROCESS` không persist được.
2. **Race condition kết quả taskkill:** watchdog 2s và lệnh `BLOCK_PROCESS`/`CONFIG_SYNC` dùng chung field `lastKillResult`, có thể báo nhầm `ACCESS_DENIED`/`PARTIAL` hoặc không ACK. Đã đổi sang `ThreadLocal<KillResult>` để mỗi thread đọc đúng kết quả của mình.
3. **UNPAIR không dọn chính sách chặn tiến trình:** trước đây chỉ khôi phục mạng/hosts, watchdog vẫn chạy và `blocked_processes.json` vẫn còn; ghép đôi lại còn tạo thêm watchdog. Đã dừng watchdog + `clearAll()` khi UNPAIR, và `TcpClientEngine.stop()` cũng dừng watchdog.
4. **Click chuột có thể rơi sai vị trí:** `MOUSE_DOWN`/`MOUSE_UP` trước đây bỏ qua `x/y` của chính sự kiện, chỉ dựa vào gói `MOUSE_MOVE` trước đó. Đã di chuyển tới đúng tọa độ (đã validate trong frame) trước khi nhấn/nhả.
5. **Chấp nhận khi máy vừa khóa/UAC:** controller chỉ kiểm tra secure desktop lúc xin phép và lúc inject; nay kiểm tra lại ngay khi người dùng bấm Chấp nhận, từ chối bắt đầu nếu không còn phiên tương tác.
6. **Gói REQUEST lặp khi Client đã ACTIVE:** trước đây không gửi lại `INPUT_ACK ACCEPTED`, khiến Server có thể chờ hết hạn dù Client đang điều khiển. Nay gửi lại ACCEPTED đúng session.
7. **Server hết hạn chờ đồng ý không gửi STOP:** nếu `ACCEPTED` bị mất, Client có thể vẫn ACTIVE đến hết 300s. Nay Server gửi `INPUT_CONTROL STOP` đúng session khi hết hạn chờ.
8. **Nhả chuột ngoài vùng ảnh:** `MOUSE_UP` trước đây bị bỏ nếu con trỏ rời ảnh/letterbox, có thể để nút chuột ở Client tiếp tục bị giữ. Nay chỉ sự kiện nhả ngoài vùng ảnh được ánh xạ về pixel an toàn `(0,0)`; nhấn ngoài vùng vẫn bị bỏ.
9. **Hàng đợi input đầy:** `DiscardPolicy` âm thầm bỏ cả sự kiện nhả phím/chuột, có nguy cơ kẹt input. Nay executor từ chối tác vụ rõ ràng (`AbortPolicy`) và một executor nền riêng dừng phiên điều khiển; Client nhận STOP và gọi `releaseAll()`, không chặn Swing EDT.

### File đã sửa trong lượt này
- `parental-client/src/main/java/com/parental/client/enforcement/ProcessBlockerManager.java`
- `parental-client/src/main/java/com/parental/client/network/TcpClientEngine.java`
- `parental-client/src/main/java/com/parental/client/input/RemoteInputController.java`
- `parental-server/src/main/java/com/parental/server/remoteinput/ServerRemoteInputController.java`
- `parental-server/src/main/java/com/parental/server/gui/RemoteScreenDialog.java`
- `parental-server/src/main/java/com/parental/server/gui/ScreenImagePanel.java`
- Test: `ProcessBlockerManagerTest` (+1), `RemoteInputControllerTest` (+3), `ServerRemoteInputControllerTest` (cập nhật), `ClientUnpairIntegrationTest` (+xác minh clear chặn tiến trình).
- `ScreenImagePanelTest` bổ sung kiểm tra mouse-up ngoài vùng ảnh.

### Kiểm thử thực tế
- Focused: `mvn -DskipClean=true -pl parental-common,parental-client,parental-server -am -Dtest=RemoteInputControllerTest,ServerRemoteInputControllerTest,ProcessBlockerManagerTest,ClientUnpairIntegrationTest "-Dsurefire.failIfNoSpecifiedTests=false" test -DforkCount=1` → **BUILD SUCCESS, 31/31 test pass**.
- Kiểm tra tọa độ màn hình: `mvn -pl parental-server -am -DskipClean=true -Dtest=ScreenImagePanelTest -Dsurefire.failIfNoSpecifiedTests=false test` → **BUILD SUCCESS, 6/6 test pass**.
- Toàn bộ suite: `mvn -DskipClean=true -DforkCount=1 test` → **BUILD SUCCESS, 563/563 test pass**, 0 failure/error/skip (33 common + 3 desktop-ui + 266 server + 261 client).
- **Kiểm tra taskkill thật (có kiểm soát):** copy `ping.exe` thành tên duy nhất trong `out/`, chạy nền, gọi `ProcessBlockerManager(..., windowsOs=true).blockProcess(...)` → `PERSISTED=true`, danh sách chứa đúng tên, `tasklist` sau đó báo không còn tiến trình. File/thư mục test đã xóa, không đụng tiến trình hệ thống.
- `git diff --check` → sạch (chỉ còn warning LF→CRLF của Git). Chưa commit/push.

### Giới hạn còn lại
- Chưa chạy Robot thật/đa màn hình/DPI/focus bàn phím trên 2 máy Windows; cần checklist GUI thủ công ở mục lượt 12.
- Guard khóa/UAC vẫn là best-effort; UIPI vẫn chặn input vào cửa sổ elevated (không vượt OS).
- Bàn phím gửi mã VK theo layout Client, không hỗ trợ Unicode/IME/clipboard.
- Chưa có denylist tiến trình hệ thống (ví dụ `lsass.exe`, `csrss.exe`); chỉ nên chặn ứng dụng người dùng. Đây là rủi ro vận hành cần cân nhắc ở bước sau.

## Cập nhật (2026-11-09, lượt 12) — Điều khiển chuột/bàn phím từ xa có đồng ý (Mở rộng 3.6)

### Tính năng đã triển khai
- Viewer `RemoteScreenDialog` có nút **“Điều khiển chuột/bàn phím”**, chỉ bật khi đúng Client đang ONLINE và cửa sổ xem màn hình của Client đó đang mở. Server hiển thị 4 trạng thái: chưa yêu cầu, đang chờ Client đồng ý, đang điều khiển, đã dừng/từ chối. Nút chuyển thành “Dừng điều khiển” khi phiên ACTIVE.
- Client hiện hộp thoại xin phép rõ ràng với **Chấp nhận / Từ chối**; nút mặc định là Từ chối, đóng cửa sổ = Từ chối, hết thời gian chờ = Từ chối. Không có nhánh nào tự chấp nhận. Khi ACTIVE, Client luôn hiện cửa sổ chỉ báo **always-on-top, không trang trí, không nhận focus** (không thể thu nhỏ) kèm nút **“Dừng điều khiển”**; đóng chỉ báo cũng dừng phiên.
- Hỗ trợ `MOUSE_MOVE`, `MOUSE_DOWN`, `MOUSE_UP`, `MOUSE_WHEEL`, `KEY_DOWN`, `KEY_UP`. Không có clipboard, truyền file, chạy lệnh, keylogging, chụp lén hay điều khiển nền.

### File đã thay đổi
- **Protocol (`parental-common`):** `MessageType` (+`INPUT_CONTROL`, `INPUT_EVENT`, `INPUT_ACK`), `JsonProtocolParser`; mới `RemoteInputControlPayload`, `RemoteInputEventPayload`, `RemoteInputAckPayload`.
- **Client:** mới package `com.parental.client.input` gồm `RemoteInputController`, `InputInjectionDriver`, `RobotInputInjectionDriver`, `ConsentPrompter`, `ControlIndicator`, `SwingConsentPrompter`, `SwingControlIndicator`, `WindowsSecureDesktopGuard`; sửa `TcpClientEngine` (route 3 gói mới, gửi INPUT_ACK, thu hồi khi mất kết nối/stop/UNPAIR).
- **Server:** mới `com.parental.server.remoteinput.ServerRemoteInputController`; sửa `RemoteScreenDialog` (nút/trạng thái + bắt chuột/bàn phím + gửi trên thread nền), `ScreenImagePanel` (quy đổi tọa độ panel → pixel frame), `ClientHandler`, `ClientSession`, `ClientSessionManager`, `ClientConnectionListener` (route INPUT_ACK tới viewer).
- **Docs:** `docs/PROTOCOL.md` thêm Mục 3.11 trước khi triển khai; `docs/PROJECT_STATE.md` (mục này).
- **Test mới:** `RemoteInputProtocolTest` (4), `RemoteInputControllerTest` (14), `RemoteInputEngineTest` (4), `ServerRemoteInputControllerTest` (10), `ScreenImagePanelTest` +2.
- Không đụng `lib/flatlaf-demo-3.6.jar` (file người dùng thêm, vẫn untracked) và không đổi schema/CSDL hay hành vi tính năng khác.

### Quyết định giao thức (PROTOCOL.md Mục 3.11)
- Thêm đúng 3 message type, không thay đổi field/schema của message cũ:
  - `INPUT_CONTROL` (Server → Client): `sessionId`, `action=REQUEST|STOP`, `consentTimeoutSeconds`, `maxSessionSeconds`.
  - `INPUT_EVENT` (Server → Client): `sessionId`, `eventType` (allowlist), `x`,`y` theo pixel frame, `button`, `keyCode`, `frameWidth`,`frameHeight`, `seqNo`.
  - `INPUT_ACK` (Client → Server): `sessionId`, `status=ACCEPTED|DECLINED|EXPIRED|STOPPED|REJECTED|UNAVAILABLE`, `message`, `acceptedAtEpochMs`, `expiresAtEpochMs`.
- Tọa độ gửi theo **frame** (không phải tọa độ tuyệt đối); Client tự quy đổi sang desktop ảo của chính nó. `seqNo` tăng đơn điệu để chống phát lại/gói trễ; `sessionId` mới cho mỗi lần xin phép, phiên cũ không thể khôi phục quyền.
- Tương thích ngược: Client cũ gặp enum lạ sẽ drop đúng dòng đó (không làm hỏng kết nối/live screen) và không gửi INPUT_ACK; Server chờ hết hạn đồng ý rồi báo “không phản hồi/không hỗ trợ”, không gửi input. Server cũ không bao giờ gửi 3 gói này.

### Đồng ý, dừng và giới hạn an toàn
- Chỉ người dùng đang thao tác trực tiếp tại Client chấp thuận được; môi trường headless/không có GUI → `UNAVAILABLE`, không tự bật.
- Tự dừng khi: người dùng Client bấm Dừng/đóng chỉ báo; viewer Server đóng; Client/Server ngắt kết nối; thiết bị offline (gửi thất bại); hết `maxSessionSeconds`; hết hạn chờ đồng ý. Muốn tiếp tục phải xin đồng ý lại với `sessionId` mới.
- Client từ chối **mọi** INPUT_EVENT khi chưa ACTIVE, sai `sessionId`, `seqNo` không tăng, loại sự kiện ngoài allowlist, tọa độ ngoài frame, frame > 4096 px, nút ngoài 1..3, wheel > 10 nấc, keyCode ngoài 1..255 hoặc vượt tốc độ. Server cũng kiểm tra lại toàn bộ trước khi gửi và chỉ gửi tới đúng Client đã chọn (không broadcast).
- Giới hạn tốc độ: Server tối đa 250 event/s, mouse move cách nhau ≥10 ms; Client tối đa 200 event/s, mouse move cách nhau ≥16 ms. Hàng đợi gửi input phía Server có giới hạn và chạy ngoài EDT.
- Khi phiên kết thúc, Client luôn `releaseAll()` để nhả mọi phím/nút đang giữ (tránh kẹt input). Không log nội dung phím, không lưu input vào DB, không gửi input ngược lên Server.
- Màn hình khóa/UAC: `WindowsSecureDesktopGuard` chỉ ĐỌC danh sách tiến trình (`LogonUI.exe`, `LockApp.exe`, `consent.exe`, cache 800 ms) để từ chối/huỷ phiên; không can thiệp, không yêu cầu elevation và không tìm cách vượt qua desktop bảo mật. Robot còn bị Windows tự chặn trên secure desktop (UIPI/session isolation).

### Kiểm thử thực tế
- Focused: `mvn -DskipClean=true -pl parental-common,parental-client,parental-server -am -Dtest=RemoteInputProtocolTest,RemoteInputControllerTest,RemoteInputEngineTest,ServerRemoteInputControllerTest,ScreenImagePanelTest "-Dsurefire.failIfNoSpecifiedTests=false" test -DforkCount=1` → **BUILD SUCCESS**, toàn bộ test của 5 lớp pass.
- Toàn bộ suite (chạy lại trên code cuối): `mvn -DskipClean=true test -DforkCount=1` → **BUILD SUCCESS**; **562/562 test pass**, 0 failure/error/skip (33 common + 3 desktop-ui + 265 server + 261 client).
- `git diff --check` → sạch. Không commit/push.
- **Kiểm tra bổ sung (2026-11-09):** truy vết từ nút trên `RemoteScreenDialog` → yêu cầu TCP → hộp thoại đồng ý Client → `INPUT_ACK` → sự kiện → `RobotInputInjectionDriver`; xác nhận giao thức kiểm tra session/seq, quyền đồng ý, giới hạn tốc độ và giải phóng input khi dừng. Không thể xác minh thao tác Robot thật bằng test headless; cần kiểm tra thủ công trên hai máy Windows.
- **Sửa lỗi race khi thay yêu cầu đồng ý:** mỗi hộp thoại giờ gắn với một `PendingRequest` riêng; callback của dialog cũ không thể hoàn tất nhầm request mới. Bổ sung `SwingConsentPrompterTest` kiểm tra request cũ bị bỏ qua và một request chỉ được hoàn tất một lần.
- **Rà soát chặn tiến trình:** luồng `BLOCK_PROCESS` đi qua `ActionDispatcher` → lưu danh sách `blocked_processes.json` → `taskkill` best-effort → watchdog 2 giây; `CONFIG_SYNC` thay thế toàn bộ danh sách và UNPAIR dọn chính sách. Kiểm tra/test cho đường dẫn file tương đối mặc định, kết quả kill tách theo thread, lỗi persist/Access Denied, bỏ chặn và watchdog. Chưa chạy taskkill thật trên Windows trong kiểm thử này.
- `docs/ROADMAP.md` được chỉnh để không còn đánh dấu điều khiển chuột/bàn phím là tính năng chưa triển khai; xác minh GUI Windows vẫn là bước thủ công còn lại.

### Giới hạn còn lại / cần kiểm tra thủ công trên Windows
- Test headless dùng driver giả nên **chưa xác minh Robot thật**, ánh xạ tọa độ đa màn hình/DPI, focus bàn phím và hiển thị tiếng Việt của 2 cửa sổ Client. Cần chạy 2 máy Windows thật.
- `WindowsSecureDesktopGuard` là phát hiện best-effort (một số tiến trình bảo vệ có thể không đọc được command line); cần thử khóa máy và hộp thoại UAC thật để xác nhận input dừng và phiên không tự khôi phục sau khi mở khóa.
- Windows UIPI chặn input vào cửa sổ có integrity level cao hơn (ứng dụng chạy Administrator); đây là giới hạn bảo mật của OS, không được vượt qua.
- Bàn phím gửi mã VK theo layout của Client, không truyền Unicode/IME/clipboard; ký tự đặc biệt có thể khác layout Server.
- Không có audit log phiên điều khiển trong CSDL (chỉ log ứng dụng với status, không có nội dung phím).
- Chỉ điều khiển từ `RemoteScreenDialog`; màn hình quan sát nhiều máy (`RemoteScreenWallDialog`) không mở phiên điều khiển (giữ đúng phạm vi).

### Checklist GUI thủ công đề nghị
1. Ghép đôi Server/Client trên 2 máy Windows, mở “Xem màn hình”, bấm “Điều khiển chuột/bàn phím” → hộp thoại xuất hiện tại Client. Thử Từ chối, đóng X, và không phản hồi → Server phải báo đã dừng/từ chối, không có input nào.
2. Chấp nhận → chỉ báo đỏ luôn nổi, không cướp focus; thử di chuyển/click/cuộn chuột và gõ phím; xác nhận không thể thu nhỏ chỉ báo.
3. Bấm “Dừng điều khiển” tại Client và tại Server → input dừng ngay, không kẹt phím/nút; đóng viewer → chỉ báo Client biến mất.
4. Rút mạng/kill Client khi đang điều khiển → phiên dừng, không tự khôi phục sau reconnect.
5. Khóa Windows và mở UAC khi đang điều khiển → input phải dừng; mở khóa phải xin đồng ý lại.
6. Chờ hết thời lượng phiên (mặc định 300 s) → tự dừng và yêu cầu đồng ý lại; kiểm tra đa màn hình/DPI để tọa độ click đúng.

## Cập nhật mới nhất (2026-11-08, lượt 11) — Tinh gọn điều hướng Sidebar Dashboard

- Loại bỏ hai cặp mục trùng chức năng trong sidebar: chuyển mục điều hướng “Thêm thiết bị” thành “Danh sách thiết bị” (đưa focus về danh sách trên Dashboard), giữ thao tác ghép đôi “Thêm thiết bị” trong nhóm thao tác nhanh; giữ “Quản lý truy cập” ở điều hướng chính và bỏ nút nhanh “Cấu hình chính sách” vốn mở cùng một dialog.
- Đổi tiêu đề nhóm “Sự kiện nhanh” thành “Thao tác nhanh”; giữ các hành động riêng biệt còn lại như xóa thiết bị, xem màn hình, quan sát nhiều màn hình và điều khiển nguồn.
- Không thay đổi logic nghiệp vụ, callback, protocol hay dependency.
- **Kiểm thử:** `mvn -DskipClean=true -pl parental-server -am -Dtest=DashboardVisualComponentsTest "-Dsurefire.failIfNoSpecifiedTests=false" test -DforkCount=1` → BUILD SUCCESS; 4/4 test Dashboard pass. `git diff --check` sạch.
- **Còn lại:** chạy Dashboard trên Windows desktop để xác nhận trực quan sidebar sau khi rút gọn.

## Cập nhật mới nhất (2026-11-08, lượt 10) — Hotfix khắc phục triệt để lỗi ô vuông (tofu) và mất chữ trên Dashboard

- **Nguyên nhân gốc 1 (Chữ nút bấm & trường thông tin bị che mất hoàn toàn):** RoundedLineBorder cũ gọi fillRoundRect trong hàm paintBorder. Vì trong chu trình vẽ của Swing, paintBorder thực thi SAU paintComponent, lớp nền đục của viền đã vẽ đè lên toàn bộ chữ của JButton và JTextField. Đã khắc phục bằng cách chuyển việc vẽ nền bo góc của Card sang CardPanel.paintComponent (thực thi TRƯỚC paintChildren, đảm bảo mọi component con luôn nổi lên trên), đồng thời các nút bấm và textfield dùng border outline & padding tự nhiên của FlatLaf, không còn bị che lấp.
- **Nguyên nhân gốc 2 (Lỗi ô vuông tofu ▯ do emoji SMP):** Việc truyền chuỗi Unicode SMP (🏠, 🖥, 🛡, 📊, ⚙, ℹ, ⚡, ➕, 🗑, 🗂, ⏻, 🟢, ⚪, ⬇, ⬆, 💾, 👥, 📄, ✏️) vào font Segoe UI trên Swing Windows gây lỗi thiếu glyph (tofu). Đã thay thế triệt để bằng bộ vector icon thuần Java 2D trong DashboardIcons và ký tự BMP an toàn (●, ○), kết xuất 100% sắc nét trên mọi màn hình.
- **Bố cục & co giãn:** Cố định chiều cao các nút điều hướng sidebar và căn chỉnh JList trong thẻ *"Thiết bị đang quản lý"* để tự động co giãn chiếm trọn chiều cao thẻ.
- **Kiểm thử:** Bổ sung test `dashboardVectorIconsRenderWithoutTofuInHeadless` trong `DashboardVisualComponentsTest`, xác minh toàn bộ icon vector thật sự vẽ ra pixel nhìn thấy trong môi trường headless.
- **Kiểm thử toàn diện:** mvn -DskipClean=true test -DforkCount=1 → **BUILD SUCCESS; 522/522 test pass** (29 common + 3 desktop-ui + 253 server + 237 client). git diff --check sạch.
- Trong lần xác minh hiện tại, một lượt full suite ban đầu gặp lỗi reconnect integration test không tái hiện được; test reconnect chạy riêng và lần full suite kế tiếp đều pass.

## Cập nhật mới nhất (2026-11-08, lượt 9) — Thiết kế lại giao diện Java Swing chuẩn theo ảnh mẫu Dashboard

- Tái cấu trúc toàn diện ServerDashboardFrame theo đúng bố cục và phong cách trong ảnh mẫu:
  - **Header:** Logo khiên mạng địa cầu (HeaderBrandIcon), tiêu đề "Parental Network Control" và phụ đề "Server Dashboard — Quản lý mạng gia đình / văn phòng", trạng thái Server Online (chấm xanh), thanh ngăn và đồng hồ thời gian thực.
  - **Sidebar:** Phân khu điều hướng 6 mục ("Tổng quan" active nền xanh pill, "Danh sách thiết bị", "Quản lý truy cập", "Thống kê & Báo cáo", "Cài đặt hệ thống", "Giới thiệu"), khối "⚡ Sự kiện nhanh" 6 nút thao tác bo góc vừa phải (arc 10), và khối "Trạng thái hệ thống" có sóng đồ thị mini (SparklineWavePanel).
  - **Hàng 1 Main Canvas:** Bố cục 2 thẻ side-by-side:
    - Thẻ trái "Thiết bị đang quản lý" chứa danh sách thiết bị dạng pill bo góc, hiển thị chấm trạng thái và số lượng kết nối ở chân thẻ.
    - Thẻ phải "Thông tin thiết bị" có nút "✏️ Đổi tên", 4 trường form (Tên máy, MAC, Hệ điều hành có icon Windows, Thời gian phiên có icon đồng hồ) đi kèm khối logo Windows 11 vector bo mềm (WindowsLogoPanel); phía dưới là 3 thẻ tốc độ sóng động: Tốc độ tải về (xanh biển), Tốc độ tải lên (xanh lá), Tổng hôm nay (tím).
  - **Hàng 2:** Thẻ "Hạn mức (Rule)" với 2 thanh tiến trình bo góc: dung lượng hôm nay / hạn mức và thời gian phiên / giới hạn.
  - **Hàng 3:** Thẻ "Hoạt động người dùng" với badge tiến trình active ở góc phải, thanh tìm kiếm bo viền, các nút thao tác lịch sử, bảng nhật ký 4 cột và 3 nút "Điều khiển nhanh (tùy chọn)" bo góc mềm mại (Tạm dừng mạng, Khôi phục mạng, Gửi cảnh báo).
  - **Hàng 4 (Chân trang):** Thẻ "Event Log" giao diện tối hiện đại, có 2 nút "✕ Xóa log", "⬇ Xuất file" và đèn trạng thái xanh.
- Tiếp tục dùng FlatLaf và đồ họa thuần Java 2D, không thêm bất kỳ thư viện ngoài nào, giữ nguyên 100% chức năng, event listeners, luồng xử lý và protocol.
- Bổ sung bộ test đồ họa headless DashboardVisualComponentsTest (3 test) kiểm tra việc vẽ các thành phần đồ họa wave, logo và icon.
- Sửa nhãn quota hiển thị nhầm "Thời gian phiên" thành "Dung lượng hôm nay / hạn mức".
- **Kiểm thử/build:** mvn -DskipClean=true test -DforkCount=1 → BUILD SUCCESS; 521/521 test pass (29 common + 3 desktop-ui + 252 server + 237 client). git diff --check sạch.
## Cập nhật mới nhất (2026-11-08, lượt 8) — Làm mềm góc bo UI desktop

- Tăng độ bo mặc định cho button, input, combobox và progress bar qua FlatLaf; thêm border bo góc vẽ khử răng cưa cho card và card có tiêu đề dùng chung trong `DesktopTheme`.
- Áp dụng cho các thẻ Dashboard, form ghép đôi Client/Server, policy, tiles xem nhiều máy, thống kê, nhật ký và event log; bỏ các viền vuông tự custom ở những khu vực này. Không đổi bố cục chức năng, handlers hay luồng xử lý.
- **Kiểm thử/build:** `mvn -DskipClean=true package -DforkCount=1` → BUILD SUCCESS; 518/518 test pass (29 common + 3 desktop-ui + 249 server + 237 client). `git diff --check` sạch.
- **Chưa xác minh trực quan:** GUI thật trên Windows cần được mở để đánh giá cảm nhận góc bo và bố cục trên kích thước màn hình người dùng.

## Cập nhật mới nhất (lượt 7) — Làm mới toàn bộ giao diện desktop Server/Client

- Tạo module `parental-desktop-ui` dùng chung FlatLaf 3.6, palette và mặc định cho button, tab, bảng, danh sách, focus và scrollbar; Server và Client đều cài theme trước khi tạo UI. Cài đặt theme được chạy trên Swing EDT; Client headless không khởi tạo Swing.
- Áp dụng thiết kế nhất quán cho Dashboard, ghép đôi Client/Server, cấu hình chính sách, xem màn hình đơn/toàn bộ, thống kê, nhật ký mở rộng và các popup theo FlatLaf toàn cục. Giữ nguyên handlers, luồng ghép đôi, stream, lưu/đồng bộ policy và protocol.
- `lib/flatlaf-demo-3.6.jar` do người dùng thêm được giữ nguyên, không đưa vào classpath/runtime; ứng dụng dùng artifact `com.formdev:flatlaf:3.6`.
- **Files đã sửa/tạo:** `pom.xml`, POM của Server/Client, `parental-desktop-ui/pom.xml`, `DesktopTheme.java`/test, entry point Server/Client, `ClientPairingFrame`, `ServerDashboardFrame`, `PairingDialog`, `PolicyConfigDialog`, `RemoteScreenDialog`, `RemoteScreenWallDialog`, `UsageChartDialog`.
- **Kiểm thử/build:** `mvn -DskipClean=true package -DforkCount=1` → BUILD SUCCESS; 516/516 test pass (29 common + 1 desktop-ui + 249 server + 237 client); `git diff --check` sạch.
- **Chưa xác minh trực quan:** cần mở Server và Client trên Windows desktop, rà soát bố cục từng cửa sổ, độ co giãn và hiển thị tiếng Việt trên màn hình thực tế.

## Cập nhật mới nhất (2026-11-08, lượt 6) — Làm mới giao diện Server Dashboard

- Thiết kế lại `ServerDashboardFrame` theo ảnh mẫu: header xanh đậm có trạng thái TCP server/cổng và đồng hồ; sidebar tối có danh sách client, số online/tổng và giữ nguyên các thao tác quản trị; vùng nội dung nền sáng với card thiết bị/metrics/hạn mức/hoạt động, bảng dễ đọc và Event Log tối riêng.
- Giữ nguyên callbacks, handlers, quy tắc enable/disable, cập nhật dữ liệu, và dùng lại FlatLaf hiện có; không thêm dependency hoặc web frontend.
- **Kiểm thử:** `mvn -DskipClean=true test -DforkCount=1` → **BUILD SUCCESS, 515 test pass** (29 common + 249 server + 237 client); compile/package thành công; `git diff --check` sạch.
- **Chưa xác minh trực quan:** cần chạy app trên desktop và kiểm tra kích thước màn hình nhỏ, danh sách dài, dữ liệu client thực tế; Swing không được kiểm tra bởi browser gate của Taste Skill.

## Cập nhật mới nhất (2026-11-08, lượt 5) — Cài Taste Skill hỗ trợ định hướng UI

- Cài `design-taste-frontend` (Taste Skill 2.5.1, upstream `leonxlnx/taste-skill`, main commit `f6b76575f949707b4e3c37cd86cb44b0b98643e8`) tại thư mục cá nhân `%USERPROFILE%\.copilot\skills\design-taste-frontend`; dung lượng khoảng 35 MiB, có thể gỡ bằng cách xóa riêng thư mục này.
- Không thêm dependency vào project. Node 22, Chrome và Edge đã có; FlatLaf hiện có vẫn là UI framework của ứng dụng.
- Bản cài cá nhân bỏ Stop hook tự chạy web gate và bổ sung hướng dẫn chỉ áp dụng nguyên tắc thị giác cho Java Swing, không tạo web frontend hay cài thêm UI framework. Taste Skill vốn tập trung vào frontend; browser checker không kiểm thử được Swing.
- Không thay đổi source code hay cấu hình Maven của project. Chưa thực hiện redesign GUI trong lượt này.

# Cập nhật mới nhất (2026-11-08, lượt 4) — Live Screen responsive và quan sát nhiều máy

- **Viewer chi tiết:** ảnh màn hình tự co vừa vùng hiển thị, giữ đúng tỷ lệ và không bị cắt khi cửa sổ nhỏ; thêm nút phóng to/khôi phục.
- **Quan sát tất cả:** Dashboard có nút mở lưới các session đang online; mỗi máy có preview 480×270, 2 FPS, chọn tile rồi mở xem chi tiết. Đóng lưới hoặc chuyển sang xem riêng sẽ gửi STOP cho các stream preview.
- Không thay đổi schema/giao thức; tiếp tục dùng `STREAM_CONTROL` hiện có. Có unit test headless cho fit ảnh (3 test).
- **Kiểm thử:** `mvn -DskipClean=true test -DforkCount=1` → **BUILD SUCCESS, 515/515 test pass** (29 common + 249 server + 237 client); `git diff --check` sạch.
- **Chưa xác minh:** thao tác GUI thật trên Windows và streaming đồng thời từ nhiều máy vật lý; khi Server/Client cùng chạy trên một desktop, ảnh có thể lặp vô hạn do capture cửa sổ quan sát.

## Cập nhật mới nhất (2026-11-08, lượt 3) — Điều tra 3 luồng chặn domain/process/pause

- **Nguyên nhân gốc YouTube vẫn mở:** Client không có quyền Administrator nên `HostsFileManager` không ghi được hosts, nhưng `handleConfigSync` bỏ qua kết quả và Server/GUI chỉ biết "đã gửi". Máy hiện tại: `net session` exit 2, `IsAdmin=False`; hosts 827 byte, 0 marker; DNS YouTube trả IP thật; `curl https://youtube.com` = 301; không có rule firewall/QUIC và không có policy `URLBlocklist`/`DnsOverHttpsMode`; Cốc Cốc `browser.exe` vẫn chạy. Đây là bằng chứng enforcement chưa áp dụng, không phải bằng chứng request mới đã bị chặn.
- **Đã sửa:** `HostsFileManager.ApplyResult` + `clearBlocksDetailed` trả kết quả thật; `TcpClientEngine` gửi ACK CONFIG_SYNC kèm `configRevision/configStatus/configMessage`; Server lưu ACK vào `ClientSession` và Dashboard log `[!] ... CHƯA ĐẦY ĐỦ`. `BrowserBypassEnforcer` chỉ coi khóa đủ khi CẢ DoH + QUIC (+ URLBlocklist nếu có domain) thành công, thêm policy `URLBlocklist` (phủ subdomain/alias), rollback bypass nếu ghi hosts thất bại. `ProcessBlockerManager` không báo thành công khi persist lỗi hoặc `taskkill` Access Denied. `WindowsNetshEnforcer` xác minh rule sau add/delete, không chuyển ACTIVE khi rule còn, và có dead-man auto-resume 60 phút (`-Dparental.pause.maxMinutes`). Hosts chống injection newline/URL và không nuốt nội dung khi marker thiếu end.
- **Test:** `mvn -DskipClean=true test -DforkCount=1` → **BUILD SUCCESS, 512/512** (29 common + 246 server + 237 client), 0 failure/error/skip. Regression mới: `WindowsNetshRuleVerificationTest` (4), `HostsFileManagerTest` +3, `BrowserBypassEnforcerTest` +2, `ProcessBlockerManagerTest` +2, `ActionDispatcherTest` +1, `ConfigSyncHostsIntegrationTest` +1 (ACK APPLIED/PARTIAL). `git diff --check` sạch. **Chưa commit/push.**
- **Chưa xác minh:** chạy Client elevated trên Windows thật, Cốc Cốc có đọc policy `Policies\Chromium`/`URLBlocklist` hay không, và request YouTube mới sau khi hosts/policy thực sự áp dụng. Không tuyên bố "đã khắc phục hoàn toàn" khi thiếu các bước này.

## Cập nhật trước (2026-11-08, lượt 2) — Sửa lỗi STREAM_FRAME/firewall + 3 tính năng mới

- **Baseline thực tế không xanh:** `mvn -DskipClean=true test -DforkCount=1` chạy 449 test nhưng `TcpClientEngineIntegrationTest.stopShutsDownCleanly` FAIL do race `awaitHandshake()` trả về trước khi connector set `connected=true`. Đã sửa test chờ trạng thái bằng `awaitCondition` (không nới assertion); lỗi không tái diễn.
- **Bug A — STREAM_FRAME hỏng làm chết handler:** `ClientHandler` nay validate payload trước khi lưu: null/sai kiểu, `jpegBase64` null/rỗng, Base64 sai bảng chữ/padding, không phải JPEG (`/9j/`), cạnh > 4096px, > 8.000.000 pixel, Base64 > 4MB. Frame hỏng chỉ log WARN + bỏ, handler/session vẫn sống. Test: `StreamFrameValidationTest` (9) + 1 test TCP thật trong `TcpServerEngineIntegrationTest` (frame rỗng/sai/khổng lồ rồi frame hợp lệ + HEARTBEAT vẫn ACK).
- **Bug B — firewall rule sót sau kill cứng:** `WindowsNetshEnforcer.cleanupStaleRulesOnStartup()` chạy trong `ClientApp.startBackgroundEngine()` TRƯỚC khi engine kết nối; chỉ kiểm tra/xóa đúng 3 rule `ParentalControlBlockTCP`, `ParentalControlBlockUDP`, `ParentalControlBlockQUIC` bằng tên chính xác (không wildcard), bỏ qua nếu không tồn tại; thiếu quyền/timeout chỉ log. Test seam: `WindowsNetshStartupCleanupTest` (5, không chạy netsh thật).
- **Tính năng 3.1 — Biểu đồ thống kê:** `MetricsDao.getDailyUsage` đọc `metrics_daily_usage` (delta, không cộng snapshot), `ActivityDao.countByProcess` đếm số lần xuất hiện (KHÔNG suy ra thời lượng); `UsageStatistics` điền ngày trống = 0, tổng ngày/tuần, 7 ngày gần nhất/trước đó, xử lý đổi tháng/năm/năm nhuận; `UsageChartDialog` + `UsageBarChartPanel` + nút "Thống kê sử dụng" trên Dashboard, hiển thị múi giờ/khoảng/nguồn, trạng thái rỗng/lỗi. Test: `UsageStatisticsTest` (8), `UsageStatisticsDaoTest` (7) + sửa `purgeOlderThan` (xem dưới).
- **Lỗi phát hiện thêm khi làm 3.1:** sqlite-jdbc lưu `recorded_at` dạng epoch MILLIS (INTEGER) nên `DATE(recorded_at)` = NULL và `purgeOlderThan` so sánh INTEGER với TEXT (có thể xóa nhầm toàn bộ). Đã sửa bằng biểu thức `DATE(recorded_at/1000,'unixepoch','localtime')` (fallback TEXT legacy) cho cả đếm theo tiến trình và purge; test `purgeOlderThanHandlesEpochMillis`.
- **Tính năng 3.2 — Adaptive Live Screen:** `AdaptiveStreamController` (server) đo encoded chars/s + latency trong cửa sổ 3s, biên FPS 1..10 / quality 0.35..0.85 / width 640..1280, cần 2 lần xấu hoặc 3 lần tốt liên tiếp, cooldown 4s; `RemoteScreenDialog` chỉ decode frame mới (theo seqNo), gửi lại `STREAM_CONTROL START` với tham số mới, reset khi đóng/mất kết nối. Không thêm field/message — dùng schema 3.10 sẵn có. Test: `AdaptiveStreamControllerTest` (8).
- **Tính năng 3.4 — Điều khiển nguồn/phiên:** thêm 4 `ActionType` (`LOCK_SESSION`, `LOGOFF_SESSION`, `RESTART_DEVICE`, `SHUTDOWN_DEVICE`), cập nhật `PROTOCOL.md` Mục 3.3 (allowlist, ACK, tương thích client cũ). Client `WindowsPowerCommandExecutor` chỉ chạy 4 lệnh cố định (`rundll32 LockWorkStation`, `shutdown /l`, `/r /t 5`, `/s /t 5`), timeout 10s, OS khác/thiếu quyền/exit≠0 → không ACK; `RuleEvaluationEngine.sendPowerCommand` chỉ allowlist + ghi `command_logs`; Dashboard nút "Điều khiển nguồn..." xác nhận 2 bước. Test: `WindowsPowerCommandExecutorTest` (6), `ActionDispatcherTest` +3, `ManualControlApiTest` +3; không chạy lệnh tắt máy thật.
- Người dùng hỏi cơ chế của hộp thoại điều khiển nguồn/phiên: xác nhận luồng là Dashboard xác nhận hai bước → gửi `COMMAND` qua TCP session tới Client → Client dispatch action allowlist và gọi lệnh Windows cố định; giải thích không dùng RDP hoặc shell tùy ý. Không sửa code.
- **Test cuối:** `mvn -DskipClean=true test -DforkCount=1` → **BUILD SUCCESS, 499/499** (29 common + 246 server + 224 client), 0 failure/error/skip. `git diff --check` sạch. **Chưa commit/push.**
- **Chưa triển khai trong lượt này (có lý do, không tạo placeholder):** 3.3 ảnh bằng chứng (cần consent/thông báo hiển thị + lưu trữ/xem/xóa ảnh, chưa thể kiểm chứng GUI headless), 3.5 file explorer (cần chunking nhị phân + sandbox/symlink + audit, chưa thiết kế framing), 3.6 chuột/bàn phím (cần consent session + chỉ báo + kill switch + input injection; rủi ro cao, không bật khi chưa có đủ cơ chế an toàn). Chi tiết blocker trong báo cáo cuối.

## Cập nhật trước (2026-11-08) — Rà soát & sửa lỗi Live Screen / đồng bộ cấu hình / quota ngày

- Rà soát lại toàn bộ 6 nhóm lỗi từng ghi nhận (quota lưu lượng, quota thời gian theo ngày, migration SQLite, chụp nhiều màn hình, reconnect/backoff, Live Screen). Các mục quota lưu lượng + counter reset, migration/backfill, tương thích Client cũ, multi-monitor/scale/JPEG và reconnect đã được xác nhận là ĐÃ sửa và có test (không sửa lại).
- **Đã sửa lỗi nghiêm trọng: Live Screen không bao giờ chạy** — `TcpClientEngine` luôn gán `screenCaptureService = null` nên `STREAM_CONTROL START` bị bỏ qua, client không gửi `STREAM_FRAME`. Nay engine luôn khởi tạo `ScreenCaptureService` (có constructor inject cho test).
- **Đã sửa lỗi nghiêm trọng: `RemoteScreenDialog` không bật stream** — dialog modal nên `setVisible(true)` block constructor; `startStreamIfOnline()` nằm sau đó chỉ chạy khi dialog đã đóng. Đã đảo thứ tự (START trước `setVisible`) và đặt `DISPOSE_ON_CLOSE` để bấm X dừng stream (trước đây HIDE_ON_CLOSE khiến client chụp/gửi frame mãi).
- **Đã sửa: START lặp tạo nhiều scheduler** capture (frame trùng, gấp đôi băng thông) — scheduler cũ được dừng trước khi tạo mới; `stop()` cũng dừng `ScreenCaptureService`.
- **Đã sửa: mất kết nối khi đang stream → client vẫn chụp và gửi frame lại sau reconnect** (dialog không gửi được STOP khi session đã bị gỡ). Nay `closeConnectionQuietly()` dừng scheduler + `ScreenCaptureService`; chỉ một lệnh START mới bật lại.
- **Đã sửa: `ScreenCaptureService.start()` để `HeadlessException` (RuntimeException) thoát ra** làm chết luồng đọc socket ở môi trường không có display — nay bắt cả `AWTException` lẫn `RuntimeException`, tắt stream an toàn.
- **Đã sửa: chính sách không được đồng bộ sau reconnect/restart** — server chỉ gửi `CONFIG_SYNC` khi phụ huynh bấm Lưu. Nay `TcpServerEngine` đăng ký listener `onClientConnected` (trước accept loop) và đẩy `CONFIG_SYNC` ngay sau HANDSHAKE.
- **Đã sửa: quota thời gian bị reset khi client cũ restart** — Rule Engine dùng thẳng `sessionDurationSeconds` cho client không gửi `sessionStartTimestamp`. Nay ưu tiên tổng `metrics_daily_usage` của ngày (fallback về duration khi DB chưa có dữ liệu). Dashboard cũng hiển thị tổng thời gian trong ngày thay vì duration phiên.
- Test: `mvn -DskipClean=true test -DforkCount=1` → **BUILD SUCCESS, 449/449 test pass** (29 common + 210 server + 210 client). Regression mới: `ScreenStreamingEngineTest` (4), `ScreenCaptureServiceTest` +1, `ConfigSyncOnReconnectIntegrationTest` (3), `RuleEvaluationEngineTest` +1; cập nhật `ServerDatabaseIntegrationTest` (bỏ qua CONFIG_SYNC tự động khi chờ UNPAIR). `git diff --check` sạch.
- **Chưa xác minh được trong môi trường này:** GUI thật, Robot/multi-monitor, quyền OS (hosts/netsh/registry). Cần người dùng kiểm tra Live Screen thủ công trên 2 máy có màn hình.

## Cập nhật trước (2026-11-07)

- Bổ sung `.gitignore` cho `out/`, file SQLite WAL/SHM và `.freebuff`; đã kiểm tra các mẫu ignore. Repo local đang ở nhánh `master`, chưa cấu hình remote; người dùng sẽ rà soát staging rồi tự đẩy lên GitHub.
- Theo yêu cầu, bốn tài liệu `docs/BAO_CAO_DO_AN.md`, `docs/PROJECT_STATE.md`, `docs/PROTOCOL.md` và `docs/ROADMAP.md` được giữ local và loại khỏi Git index; `.gitignore` chặn stage lại.
- Theo yêu cầu ngày 2026-11-07, `AGENTS.md` cũng được loại khỏi Git index nhưng giữ bản local; `.gitignore` chặn add lại.
- Đã xóa toàn bộ `parental-android/` theo xác nhận của người dùng, bao gồm cả các thay đổi chưa commit trong thư mục.
- Tạo `docs/BAO_CAO_DO_AN.md` tổng hợp nội dung báo cáo, ánh xạ TCP/OSI/TCP-IP vào mã nguồn, hướng dẫn demo, tài liệu tham khảo và phân biệt rõ tính năng hiện có với đề xuất tương lai.
- Cập nhật `docs/ROADMAP.md` với sáu nhóm tính năng tương lai do người dùng đề xuất; tất cả được đánh dấu chưa triển khai.
- Đã sửa các lỗi quota lưu lượng/thời gian theo ngày, chụp và nén ảnh màn hình, và reconnect backoff; cập nhật schema tương thích ngược tại `docs/PROTOCOL.md`, migration SQLite và regression tests.
- Chạy lại `mvn -DskipClean=true test -DforkCount=1`: **BUILD SUCCESS, 440/440 test pass** (29 common + 206 server + 205 client; 2026-11-03). `git diff --check` hiện báo trailing whitespace tại `parental-server/pom.xml:69`; không chỉnh sửa vì nằm ngoài phạm vi cập nhật báo cáo/trạng thái.
- Test tự động không xác minh GUI/Robot trên màn hình thật. Việc còn lại là kiểm tra live screen trên máy có GUI, bổ sung ảnh demo và thông tin IDE/phần cứng do người thực hiện xác nhận.

## 1. Project Snapshot

- **Current Phase:** Phase 2 (Core Server & Client TCP Networking) — HOÀN THÀNH.
- **Current Status:** `mvn -DskipClean=true test -DforkCount=1` — BUILD SUCCESS, 577/577 test pass (33 common + 3 desktop-ui + 266 server + 275 client; 2026-12-14). Các lỗi quota, capture, reconnect backoff, Live Screen, CONFIG_SYNC sau handshake và enforcement domain/process/pause đã được sửa và có regression tests; enforcement thật vẫn cần Client chạy Administrator.
- **Active Task:** Không có — Task 2.1, 2.2, Mở rộng 3.10 (Live Screen Streaming) và Mở rộng 3.6 (điều khiển chuột/bàn phím có đồng ý) đã hoàn tất phần code/test; còn kiểm tra GUI/Robot thật trên Windows.

## 2. Completed Tasks

- [x] Tạo file AGENTS.md, PROTOCOL.md, ROADMAP.md.
- [x] **Task 1.1** — Maven Multi-Module: root `pom.xml` (groupId `com.parental`, dependencyManagement cho Jackson 2.17.2, SLF4J 2.0.13, sqlite-jdbc 3.46.1.0, oshi-core 6.6.5, JUnit 5.10.2) + 3 module `parental-common` (Jackson, SLF4J), `parental-server` (common, sqlite-jdbc, SLF4J), `parental-client` (common, oshi-core, SLF4J). Xác minh: `mvn clean compile` → BUILD SUCCESS cả 4 reactor module.
- [x] **Task 1.2** — Models/Enums/DTOs trong `parental-common` (package `com.parental.common.protocol`): `MessageType` (6 giá trị), `ActionType` (3 giá trị), `BaseMessage<T>` (type, clientId, timestamp epoch-seconds, payload) và 4 DTO record package `...protocol.payload`: `HandshakePayload`, `MetricsPayload`, `CommandPayload`, `ConfigSyncPayload`.
- [x] Cập nhật `PROTOCOL.md` bổ sung **Mục 3 Payload Schemas** (bảng field + ví dụ JSON cho 4 payload; HEARTBEAT/ACK dùng payload rỗng `{}`).
- [x] **Task 2.1** — Server TCP Networking Engine trong `parental-server` (package `com.parental.server.network`):
  - `ClientSession`: đại diện 1 kết nối — clientId, deviceInfo (HandshakePayload), Socket, BufferedReader, PrintWriter, lastHeartbeatTimestamp; `send()` thread-safe (synchronized writeLock + `checkError()` do PrintWriter nuốt IOException); `close()` ĐÓNG SOCKET TRƯỚC để đánh thức `readLine()` đang block rồi mới đóng stream (fix deadlock monitor, socket read không phản ứng với interrupt trên Windows).
  - `ClientSessionManager`: `ConcurrentHashMap<String, ClientSession>`; register (đóng phiên cũ khi reconnect đè), remove, removeSession (CAS remove(k,v) tránh xóa nhầm phiên mới), get, getAllSessions (snapshot), broadcast (gỡ dead session khi gửi lỗi), sweepDeadSessions(timeoutSeconds) theo heartbeat.
  - `ClientHandler`: Runnable trong pool — bắt buộc gói đầu tiên là HANDSHAKE (timeout 30s, sai → từ chối); HEARTBEAT → cập nhật heartbeat + phản hồi ACK; METRICS_REPORT chỉ log; bắt SocketException/IOException khi client ngắt đột ngột → cleanup session trong finally + log SLF4J rõ ràng.
  - `TcpServerEngine`: mặc định cổng 8888 (constructor overload cho port động); `ServerSocket` bind trên background daemon thread accept loop; `ExecutorService` fixed pool (kích thước `availableProcessors()*2`, tối thiểu 4); scheduled sweeper quét dead session mỗi timeout/2; `stop()` graceful shutdown — đóng listener, remove toàn bộ session, chờ pool tối đa 5s; `getPort()` trả về cổng thực (hỗ trợ port động = 0).
  - Integration test `TcpServerEngineIntegrationTest` (9 test): dynamic port; handshake đăng ký đúng clientId/deviceInfo; gói đầu không phải HANDSHAKE bị từ chối; HEARTBEAT→ACK + cập nhật timestamp; 2 client đồng thời; disconnect → cleanup tự động; server chủ động đẩy COMMAND qua `session.send()`; sweep session quá hạn heartbeat; `stop()` shutdown sạch sẽ. Kết quả: **9/9 PASS** — tổng toàn dự án **27/27 test pass** (`mvn clean test`).
- [x] **Task 1.3** — Protocol Engine trong `parental-common` (package `com.parental.common.protocol`):
  - `JsonProtocolParser`: ObjectMapper an toàn (`FAIL_ON_UNKNOWN_PROPERTIES = false`); `toLine(BaseMessage<?>)` serialize + đảm bảo kết thúc `\n` (Framing Rule LDJSON); `fromLine(String)` tách frame `\n`/`\r\n`, kiểm tra 4 field bắt buộc `type`/`clientId`/`timestamp`/`payload` (Mục 2), parse payload polymorphic: HANDSHAKE→`HandshakePayload`, METRICS_REPORT→`MetricsPayload`, COMMAND→`CommandPayload`, CONFIG_SYNC→`ConfigSyncPayload`, HEARTBEAT/ACK→`Map` rỗng; field DTO thiếu nhận default lenient.
  - `ProtocolParseException`: bọc `JsonProcessingException`, không để exception thô của Jackson văng ra ngoài.
  - Unit test JUnit 5 (`JsonProtocolParserTest`): 18 test / 3 nhóm — Round-trip 4 payload chính + HEARTBEAT/ACK; Framing Rule (kết thúc đúng 1 `\n`, dòng có/không `\n`, ranh giới gói tin khi stream nhiều dòng); Error handling (JSON hỏng, thiếu type/clientId/timestamp/payload, type lạ, payload sai schema, dòng rỗng, unknown field bị bỏ qua). Kết quả: **18/18 PASS** (`mvn clean test`).
- [x] **Task 2.2** — Client TCP: kết nối TCP, gửi `HANDSHAKE` ngay khi kết nối, vòng lặp gửi `HEARTBEAT` mỗi 5s, auto-reconnect exponential backoff. Client dùng `JsonProtocolParser` + DTO từ `parental-common`. Xây trên `parental-common` đã chạy được (không sửa code server).
  - `TcpClientEngine` (Java, không Android-specific): constructor 11 tham số bắt buộc `ClientConfig`, `DeviceInfoCollector`, `JsonProtocolParser`, `ServerCommandHandler`; các phụ thuộc còn lại nullable để test/parent apps không buộc phải đưa hết.
  - Vòng đời: `start()` spawn daemon connector thread làm `connectLoop`; `stop()` idempotent — clear `running`, unregister shutdown hook, shutdown mọi scheduler (heartbeat/watchdog/metrics/activity/screen-capture), `closeConnectionQuietly()` set `connected=false`, đóng socket FIRST (đánh thức `readLine()` block trên Windows), interrupt connector nếu đang ngủ backoff, join thread có giới hạn, log rõ ràng, không quăng exception, không treo tiến trình.
  - Kết nối + HANDSHAKE: `openConnection()` tạo `Socket` với `SO_TIMEOUT`, `TCP_NODELAY`; `performHandshake()` thu thập `DeviceInfoCollector.collect()`, gửi 1 dòng LDJSON HANDSHAKE qua `writeLock` synchronized, log kết quả; handshake thất bại → retry theo backoff.
  - Heartbeat + Watchdog: `startHeartbeatScheduler()` chạy 2 task độc lập trên 1 `ScheduledExecutorService` — gửi HEARTBEAT định kỳ `heartbeatIntervalMs` và quét `checkServerSilence` mỗi `heartbeatTimeoutMs/4`; watchdog đo im lặng TỪ inbound cuối cùng (`lastServerActivityMs`), không đo từ mốc gửi, để tránh false negative khi heartbeat còn gửi được; phát hiện im lặng quá timeout → đóng socket để `connectLoop` reconnect ngay.
  - Inbound reader: `spawnAndAwaitReader()` chạy `runInboundLoop` trên thread riêng, đọc LDJSON liên tục, cập nhật `lastServerActivityMs` mỗi byte nhận được, dispatch theo `MessageType` (ACK, COMMAND→`ActionDispatcher`+`ServerCommandHandler`, CONFIG_SYNC→`HostsFileManager`+`ProcessBlockerManager`+`ServerCommandHandler`, UNPAIR→restore network + xóa identity + stop engine, STREAM_CONTROL/STREAM_FRAME cho live screen streaming), không bao giờ ném exception làm chết thread đọc.
  - Auto-reconnect: `connectLoop` vòng + exponential backoff `sleepBackoff` (x2, chặn max), reset về initial khi handshake thành công; reconnect khi server chết đột ngột, khi server chưa sẵn sàng, khi watchdog phát hiện zombie, khi disconnect tự nhiên — đều dùng chung cơ chế, không lặp code.
  - Integration test `TcpClientEngineIntegrationTest` (10 test, dùng `FakeTcpServer` trên dynamic port): HANDSHAKE hợp lệ; HEARTBEAT định kỳ + nhận ACK; auto-reconnect sau server chết+mở lại cùng port; retry khi server chưa có rồi connect khi xuất hiện; server đẩy COMMAND + CONFIG_SYNC xuống client→listener được gọi đúng payload; `stop()` clean shutdown (fast, không heartbeat sau stop, no zombie); double start/stop an toàn; watchdog phát hiện server silent + reconnect.
  - Kết quả: trước sửa có 1 failure (`stopShutsDownCleanly` kỳ vọng `isConnected()==false` ngay lập tức mà state chưa được refresh); đã sửa bằng cách (1) di chuyển `connected.set(false)` vào `connectLoop` ngay sau `spawnAndAwaitReader()` để state đồng bộ với việc `reader.readLine()` nhận null/EOF, (2) bọc `openConnection()` bằng try/catch IOException riêng để tránh `Unreported exception` khi phá bỏ finally-block復元, (3) bọc `spawnAndAwaitReader()` bằng try/catch InterruptedException để tránh compilation error khi bỏ finally block. Sau sửa: **10/10 PASS**, tổng toàn dự án **27/27 test pass** (`mvn clean test`).
- [x] **Mở rộng Screen Streaming (Mục 3.10 — Live Screen Streaming) — Triển khai code:**
  - **Protocol (`parental-common`):** MessageType đã có sẵn `STREAM_CONTROL` + `STREAM_FRAME`; payload `StreamControlPayload` + `ScreenFramePayload` đã có sẵn; `JsonProtocolParser` đã parse 2 loại payload mới (không cần thêm file mới). Không tạo file mới trong `parental-common`.
  - **Client (`parental-client`):** `ScreenCaptureService` đã sẵn — chụp màn hình bằng `Robot.createScreenCapture()`, nén JPEG qua `ImageIO`, encode Base64, trả `ScreenFramePayload`. Sửa lỗi logic tính height theo tỉ lệ 16:9 khi width=0 (đề bài yêu cầu chất lượng 0.5f, kích thước hợp lý); để đáp ứng băng thông LAN, mặc định width 960, height theo tỉ lệ 16:9 (~540px), quality 0.7; `TcpClientEngine` đã có sẵn `handleStreamControl()` bật/tắt `ScreenCaptureService` + scheduler riêng `sendScreenFrame()` (không block heartbeat/reader).
  - **Server (`parental-server`):** `RemoteScreenDialog` (JDialog) đã sẵn — nhận `ClientSessionManager`, khi mở/xử lý gửi `STREAM_CONTROL {action=START}`, poll `session.getLastStreamFrame()` mỗi 500ms, decode Base64→`BufferedImage`→hiển thị trên `JLabel` bằng `ImageIcon` qua `SwingUtilities.invokeLater` (EDT), gửi `STREAM_CONTROL {action=STOP}` khi đóng dialog hoặc mất kết nối. `ClientSession`/`ClientHandler` đã có sẵn lưu `lastStreamFrame` mỗi khi nhận `STREAM_FRAME`. `ServerDashboardFrame` đã có sẵn nút "Xem màn hình" (2 nút duplicate trong code cũ → Đã dọn: chỉ giữ 1).
  - **Test lịch sử:** các lần chạy trước đó ghi nhận **198/198 PASS** trước khi có regression tests cho các sửa lỗi audit; xem kết quả hiện tại **440/440 PASS** ở phần cập nhật mới nhất.

## 3. Work In Progress (WIP)

- Phần code làm mới toàn bộ giao diện Server/Client đã hoàn tất và build/test pass; còn bước kiểm tra trực quan trên desktop thật. Live Screen Streaming và các sửa lỗi audit đã hoàn tất:
  - Client: `ScreenCaptureService` + `TcpClientEngine.handleStreamControl/sendScreenFrame`.
  - Server: `RemoteScreenDialog` + `ServerDashboardFrame` nút "Xem màn hình" (sạch, 1 nút).
  - Protocol: `STREAM_CONTROL` + `STREAM_FRAME` đã có sẵn trong `parental-common` + parser.
  - Dọn dẹp: đã xóa nút duplicate trong `buildSidebar()`.
  - Audit fixes: tính quota theo delta/ngày, migration dữ liệu cũ, chia thời lượng qua nửa đêm, capture toàn desktop và scale/JPEG quality, một lần backoff cho mỗi lỗi kết nối.

## 4. Next Action Items (Dành cho phiên tiếp theo)

- **Kiểm tra GUI redesign trên Windows desktop:** mở Server Dashboard, lần lượt kiểm tra ghép đôi, cấu hình chính sách, thống kê, nhật ký mở rộng, xem màn hình đơn/toàn bộ; mở Client pairing và kiểm tra kích thước/tiếng Việt. Xác nhận không có nội dung bị cắt trên kích thước cửa sổ thực tế.
- **Kiểm tra GUI thực tế (BẮT BUỘC trước khi kết luận Live Screen hoạt động):** chạy `parental-server` dashboard trên máy có màn hình, chọn thiết bị ONLINE → bấm "Xem màn hình" → xác nhận `RemoteScreenDialog` hiển thị hình liên tục, bấm X đóng thì client DỪNG gửi frame (log client không còn `STREAM_FRAME`). Đã sửa thứ tự START/`setVisible` và `DISPOSE_ON_CLOSE` nhưng môi trường test headless không dựng được JDialog.
- **Kiểm tra multi-monitor thật (nếu có):** `ScreenCaptureService.unionScreenBounds` + `fitWithin` đã có unit test thuần, nhưng chưa chụp desktop 2 màn hình thật trong phiên này. Cần xác nhận ảnh gồm toàn bộ vùng desktop và giữ tỉ lệ.
- **Tăng độ phủ test GUI (tùy chọn):** `RemoteScreenDialog` chưa có test vì Surefire chạy `java.awt.headless=true`; muốn kiểm thử tự động cần profile riêng bật display hoặc tách logic poll/decode thành helper thuần.
- **Lưu ý kiến trúc (chưa sửa):** nếu client bị kill cứng khi đang PAUSE_NETWORK, firewall rule có thể còn sót vì cleanup chỉ chạy trong shutdown hook; cần xác minh trên Windows thật trước khi thiết kế cơ chế tự dọn lúc khởi động.
- **Hoàn thiện bản báo cáo nộp:** bổ sung ảnh chụp màn hình do người thực hiện tự chụp và thông tin IDE/phần cứng thực tế; không suy đoán các dữ liệu này từ môi trường kiểm thử.
- **Lệnh test đã xác minh:** `mvn -DskipClean=true test -DforkCount=1` — BUILD SUCCESS, 449/449 test pass (2026-11-08).

## 5. Known Issues / Blockers

- `PROTOCOL.md` ban đầu chưa có schema payload → đã bổ sung Mục 3 (do người dùng cung cấp schema chuẩn). Không còn blocker.
- Đã cấu hình `forkedProcessTimeoutInSeconds=300` cho surefire (root `pom.xml`) — tự hủy forked JVM treo, phòng ngừa zombie process giữ khóa `target/` trên Windows (đã gặp và xử lý: deadlock ClientSession.close() khi thread handler block trong socket read không interruptible).
- Một số editor/JVM trên Windows có thể hiển thị kết quả test khác nhau nếu chạy song song; để ổn định nên chạy `forkCount=1` hoặc `-Dparallel=methods -DthreadCount=4` như các phiên trước. Không phải blocker, chỉ là hướng dùng để reproduce.
- Trong môi trường Windows hiện tại, `mvn clean` từng thất bại do quyền/khóa một số file trong `target/`; lần xác minh hiện tại dùng `-DskipClean=true`. Đây là giới hạn thao tác clean, không phải lỗi test hay lỗi logic đã biết.
- GUI xem màn hình/Robot chưa được xác minh thủ công trên máy có màn hình; cần kiểm tra thực tế trước khi khẳng định hoạt động trên mọi cấu hình/multi-monitor.

## Ghi chú nhỏ: tự cập nhật + thiết bị + cửa sổ mở rộng cho bảng cảnh báo (2026-12-15)
- Chỉ sửa giao diện và luồng cập nhật trực tiếp của "Giám sát cảnh báo (chỉ quan sát)"; không thêm MessageType/field protocol/loại cảnh báo/AI call/enforcement. Không gửi COMMAND/CONFIG_SYNC. Không đổi schema DB (tên thiết bị lấy từ bảng `clients` sẵn có).
- Thêm `MonitorAlertFeed` (đọc cảnh báo ngoài EDT bằng `SwingWorker`, đẩy kết quả về EDT, gộp yêu cầu, timer dự phòng 5 giây) và `MonitorAlertView` (nhãn thiết bị = alias/tên máy + 8 ký tự clientId; dòng bảng; tooltip ô bị cắt). `MonitorRuleEngine` phát sự kiện sau khi ghi cảnh báo thành công; dialog đăng ký/hủy listener theo vòng đời cửa sổ.
- `MonitorConfigDialog`: bảng "Cảnh báo gần đây" tự cập nhật (sự kiện là chính, timer dự phòng), nút "Làm mới cảnh báo" giữ làm dự phòng, cột "Thiết bị" rộng hơn và dễ đọc, có tooltip, có nút "Mở rộng". Cửa sổ mới `MonitorAlertsWindow` resize/maximize được, tự cập nhật, dừng timer và truy vấn nền khi đóng.
- Test mới: `MonitorAlertFeedTest` (5) — nạp cảnh báo không bấm refresh, timer bắt cảnh báo mới, truy vấn ngoài EDT, stop dừng timer/chặn đọc, bỏ kết quả về muộn; `MonitorAlertViewTest` (10) — nhãn thiết bị ổn định, máy offline, máy không còn trong danh sách, tên trùng, nội dung không bị cắt.
- Full reactor `mvn -DskipClean=true -DforkCount=1 test` → **BUILD SUCCESS, exit 0**, tổng **635 test** (common 35, desktop-ui 3, server 310, client 287), 0 failure/error/skipped. Log: `out/full-test-monitor-ui.log`.
- **CHƯA XÁC MINH:** chưa mở giao diện thật (test chạy headless `java.awt.headless=true`); chưa xem trực quan cửa sổ nhỏ/lớn, tooltip và resize/maximize trên máy có màn hình.

## Ghi chú kiểm tra: truy cập domain sau khi tải lại (2026-12-15)
- Rà source khi người dùng báo đã chặn domain nhưng tải lại trang vẫn truy cập được. `TcpClientEngine.handleConfigSync()` chỉ ACK `APPLIED` nếu hosts ghi/xác minh được, flush DNS thành công, process config và bypass (DoH/QUIC/URLBlocklist) đều báo thành công. Dashboard hiện ACK theo `configRevision`; `PARTIAL`/`FAILED` có `configMessage` giải thích lỗi.
- Có một kết quả điều tra Windows đã ghi ở mục 2026-11-08: Client không chạy Administrator (`IsAdmin=False`), hosts không có marker chặn, DNS YouTube vẫn trả IP thật và request mới nhận HTTP 301. Hotfix thêm ACK thật nhưng không tự nâng quyền Client.
- Người dùng xác nhận Client đang chạy Administrator; hiện tượng vẫn lúc chặn/lúc không và đóng/mở Cốc Cốc đôi khi mới chặn. Rà source: CONFIG_SYNC được xử lý tuần tự bằng single-thread executor, chưa thấy race do các lần sync chạy song song. Ứng dụng Client không kill browser; đóng cửa sổ có thể chưa thoát tiến trình chạy nền.
- **Bằng chứng lần thử mới nhất do người dùng cung cấp:** Client log `config rev 2 (APPLIED)`, `DoH=off; QUIC=blocked; URLBlocklist=applied`, hosts file được ghi và DNS cache flush thành công. Người dùng báo YouTube hiện không có kết nối mạng sau lần này và đã thoát hẳn browser trước khi mở lại. Điều này xác nhận một lần áp dụng thành công, chưa giải thích được lần thỉnh thoảng vẫn truy cập.
- Người dùng kiểm tra trang policy và xác nhận `URLBlocklist` không xuất hiện trong Cốc Cốc. Đây là bằng chứng cụ thể cho thấy log `URLBlocklist policy applied` mới xác nhận lệnh ghi registry thành công, chưa xác nhận trình duyệt nạp policy; generic Chromium policy path chưa hoạt động/được nhận diện trong Cốc Cốc theo lần kiểm tra này. Các lần bị chặn hiện vẫn có thể do hosts/DNS, còn nguyên nhân của lần truy cập lọt chưa được bắt đúng thời điểm.
- Bước tiếp: khi tái hiện truy cập lọt, đối chiếu ACK revision mới nhất và kiểm tra hosts/DNS cùng trang policy; cần xác minh một cách enforcement tương thích Cốc Cốc trước khi tuyên bố chặn ổn định. Chưa sửa Java/protocol/schema và chưa chạy test trong lần rà soát này.

## Ghi chú kiểm tra: hộp thoại đồng ý điều khiển từ xa không hiện (2026-12-15)
- Ảnh Server hiển thị “Client không hỗ trợ/không thể hiện hộp thoại đồng ý”; chuỗi này được `ServerRemoteInputController` đặt khi nhận INPUT_ACK `UNAVAILABLE`, không phải dấu hiệu viewer Server không mở được hộp thoại.
- Trong `RemoteInputController.handleStartRequest()`, Client trả `UNAVAILABLE` nếu không có GUI/consent prompter/indicator hoặc Robot không sẵn sàng; driver hiện từ chối khi headless hoặc phát hiện secure desktop (Lock screen/UAC). Client cũ không hiểu INPUT_CONTROL thường không gửi ACK và Server sẽ hết timeout, là trường hợp khác.
- Log Client người dùng cung cấp xác nhận nhiều lần `INPUT_CONTROL REQUEST ... -> UNAVAILABLE`, ACK `UNAVAILABLE`, kèm `Client không có phiên tương tác để xin phép`; không phải Client cũ bỏ qua protocol hay timeout chờ. Dialog không được gọi vì guard `available` thất bại trước `SwingConsentPrompter.requestConsent()`.
- `available` phụ thuộc `RobotInputInjectionDriver.isReady()` (headless/secure-desktop guard) cùng consent prompter/indicator. Vì Client đang capture bằng Robot nhưng vẫn trả `UNAVAILABLE`, guard quét mọi process Windows là nguyên nhân khả dĩ: có thể nhầm `LockApp`/`LogonUI` từ session khác. Đã thay bằng Win32 `OpenInputDesktop` + `GetUserObjectInformationW`; chỉ desktop `Default` được phép, desktop bảo mật hoặc lỗi truy vấn vẫn fail-closed. Thêm khai báo JNA trực tiếp cho Client.
- Test tập trung `WindowsSecureDesktopGuardTest` + `RemoteInputControllerTest`: **19/19 pass**. Smoke test JNA/Win32 chỉ đọc trên Windows hiện tại trả `secureDesktopLikely=false` (desktop tương tác `Default`); xác nhận API native chạy được trong phiên này, nhưng chưa xác nhận hộp thoại consent trên tiến trình Client sau sửa. Bước tiếp: dừng hẳn Client cũ, chạy lại từ IntelliJ để nạp class mới và xác nhận hộp thoại hiện. Không đổi protocol/schema và không bypass desktop bảo mật.

## Ghi chú kiểm tra: remote input khi Client/Server cùng máy (2026-12-15)
- Client log người dùng cung cấp kết nối tới Server bằng `127.0.0.1`; ảnh Live Screen lặp vô hạn cho thấy Client đang capture cùng desktop với Server.
- `RemoteScreenDialog` quy đổi tọa độ khung ảnh về pixel frame; Client dùng `Robot` di chuyển con trỏ trên desktop thật. Khi hai tiến trình dùng cùng desktop, con trỏ được inject cũng là con trỏ điều khiển cửa sổ viewer; gần mép ảnh nó có thể rời khỏi viewer và ngừng nhận các sự kiện chuột tiếp theo. Đây là test tự phản chiếu, không đại diện cho hai máy vật lý.
- Test đúng cần Server và Client trên hai máy riêng; Client phải trỏ tới IP LAN/Tailscale có thể truy cập của Server, không dùng `127.0.0.1`. Chưa có xác minh điều khiển thực giữa hai máy sau sửa guard; chưa sửa code trong lượt này.

## Hướng dẫn kết nối Server và Client vật lý (2026-12-15)
- Source xác nhận Server mặc định lắng nghe TCP `8888`; `ServerApp` nhận port tùy chọn qua tham số đầu tiên. Client nhận `serverHost serverPort` tùy chọn, mặc định port `8888`; với máy khác phải dùng IP LAN/Tailscale của Server, không dùng `127.0.0.1`.
- Client là bên khởi tạo kết nối tới Server, nên cần cho phép **inbound TCP 8888 trên máy Server**. Không cần mở inbound port trên Client khi Windows Firewall dùng cấu hình outbound mặc định.
- Bridge extension trình duyệt lắng nghe `127.0.0.1:8765` trên chính Client và không cần/không được mở ra LAN. Những luồng protocol (ghép đôi, heartbeat, cấu hình, stream/input) dùng kết nối TCP tới Server; chưa có yêu cầu cổng ứng dụng UDP riêng.
- Kịch bản cùng LAN: dùng IPv4 adapter LAN của Server, cho phép inbound TCP 8888 trên profile Private, kiểm tra từ Client bằng `Test-NetConnection`.
- Kịch bản khác mạng: khuyến nghị hai máy cùng Tailscale/VPN và Client dùng IP Tailscale/VPN của Server; giới hạn firewall theo IP VPN của Client. Không port-forward TCP 8888 ra Internet công khai.

## Kiểm tra database SQLite local (2026-12-15 07:38)
- Đọc-only file `parental_control.db` tại thư mục gốc repo, dung lượng 8192 bytes. `PRAGMA integrity_check` trả `ok`, nhưng `sqlite_master` rỗng (không có bảng/schema), `page_count=2`, `journal_mode=delete`; không có dữ liệu ứng dụng để xem trong file này.
- Không phát hiện tiến trình `java.exe`/`javaw.exe` đang chạy lúc kiểm tra. Source `ServerApp` dự kiến tạo schema khi khởi tạo `DatabaseManager`; khả năng file hiện tại mới được tạo nhưng Server chưa khởi tạo thành công, hoặc Server chạy với working directory khác. Chưa ghi/xóa/sửa database.
- Ảnh DB Browser for SQLite người dùng gửi xác nhận đang mở đúng đường dẫn file ở thư mục repo và GUI hiển thị `Tables (0)`, `Indexes (0)`, `Views (0)`, `Triggers (0)`. Đây là database rỗng về schema; cần chạy Server thành công rồi Refresh/reopen để xem các bảng do ứng dụng khởi tạo.
- Ảnh Dashboard tiếp theo hiển thị `Server Online - 8888` nhưng `0 thiết bị kết nối (0 online)`. Kiểm tra local cho thấy TCP listener port 8888 đang mở nhưng không có established connection tại thời điểm kiểm tra; Client chưa kết nối tới Server hoặc chưa ghép đôi với DB/instance này. Chưa xác minh log Client vật lý.
- Kiểm tra read-only lại lúc 07:56: DB root hiện có schema đầy đủ, `integrity_check=ok`, `clients=0`, 4 pairing session đều `is_used=0`; file DB đã được Server khởi tạo sau lần mở DB Browser trước đó (file 163840 bytes). TCP 8888 đang LISTEN, không có established connection.
- `client_identity.json` ở working directory hiện có `paired=true`, `serverHost=127.0.0.1`, port 8888 (không đọc/ghi/hiển thị token). Nếu đây là identity của Client cần kết nối từ máy vật lý khác, host loopback là sai; ngoài ra token hiện tại không được đăng ký trong DB Server (`clients=0`). `ClientHandler` xác thực HANDSHAKE bằng clientId + deviceToken trong DB và im lặng từ chối nếu không hợp lệ. Cần ghép đôi Client với Server instance/DB đang chạy; không thể chỉ đổi host cho identity token thuộc DB khác.
- Người dùng xác nhận máy vật lý Client khác chưa giao tiếp được với Server. Chưa có kết quả `Test-NetConnection` từ máy đó; bước chẩn đoán kế tiếp là kiểm tra reachability TCP/8888 trước, sau đó xử lý host `127.0.0.1` và ghép đôi lại nếu TCP đã thông.
