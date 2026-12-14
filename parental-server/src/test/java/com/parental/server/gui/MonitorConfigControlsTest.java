package com.parental.server.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.parental.server.monitor.MonitorMode;
import com.parental.server.monitor.MonitorProfile;

/**
 * Test HEADLESS cho logic trạng thái điều khiển của hộp thoại
 * “Giám sát cảnh báo (chỉ quan sát)”. Không dựng JDialog, không gọi API nào.
 */
class MonitorConfigControlsTest {

    private static MonitorProfile stored() {
        return new MonitorProfile(MonitorMode.MANUAL, true,
                EnumSet.of(DayOfWeek.TUESDAY), LocalTime.of(7, 30),
                LocalTime.of(10, 45), ZoneId.of("Asia/Ho_Chi_Minh"),
                240, 720, 9, false);
    }

    // ------------------------------------------------------------------
    // MANUAL / SCHEDULED
    // ------------------------------------------------------------------

    @Test
    @DisplayName("MANUAL: trường lịch khóa và có lý do hiển thị")
    void manualDisablesScheduleInputsWithReason() {
        assertFalse(MonitorConfigControls.scheduleInputsEnabled(MonitorMode.MANUAL));
        String hint = MonitorConfigControls.scheduleHint(MonitorMode.MANUAL);
        assertNotNull(hint);
        assertFalse(hint.isBlank());
        assertTrue(hint.contains("Thủ công"), "Phải nói rõ đang ở chế độ Thủ công");
        assertTrue(hint.contains("SCHEDULED"), "Phải chỉ cách bật lịch");
        assertFalse(MonitorConfigControls.scheduleFieldTooltip(MonitorMode.MANUAL).isBlank());
    }

    @Test
    @DisplayName("SCHEDULED: trường lịch bật và không cần lý do khóa")
    void scheduledEnablesScheduleInputs() {
        assertTrue(MonitorConfigControls.scheduleInputsEnabled(MonitorMode.SCHEDULED));
        assertFalse(MonitorConfigControls.scheduleHint(MonitorMode.SCHEDULED).isBlank());
    }

    @Test
    @DisplayName("Bật/Tạm dừng chỉ bật ở MANUAL, ở SCHEDULED có tooltip giải thích")
    void manualButtonsFollowMode() {
        assertTrue(MonitorConfigControls.manualButtonsEnabled(MonitorMode.MANUAL));
        assertNull(MonitorConfigControls.manualButtonsTooltip(MonitorMode.MANUAL));

        assertFalse(MonitorConfigControls.manualButtonsEnabled(MonitorMode.SCHEDULED));
        String tip = MonitorConfigControls.manualButtonsTooltip(MonitorMode.SCHEDULED);
        assertNotNull(tip);
        assertTrue(tip.contains("Thủ công"));
    }

    // ------------------------------------------------------------------
    // Khối AI
    // ------------------------------------------------------------------

    @Test
    @DisplayName("Checkbox AI chỉ bật khi có kho khóa + khóa + model, kèm lý do khi khóa")
    void aiToggleNeedsKeyAndModel() {
        assertTrue(MonitorConfigControls.aiToggleEnabled(true, true, true));
        assertNull(MonitorConfigControls.aiToggleTooltip(true, true, true));

        assertFalse(MonitorConfigControls.aiToggleEnabled(false, true, true));
        assertTrue(MonitorConfigControls.aiToggleTooltip(false, true, true).contains("DPAPI"));

        assertFalse(MonitorConfigControls.aiToggleEnabled(true, false, true));
        assertTrue(MonitorConfigControls.aiToggleTooltip(true, false, true).contains("API key"));

        assertFalse(MonitorConfigControls.aiToggleEnabled(true, true, false));
        assertTrue(MonitorConfigControls.aiToggleTooltip(true, true, false).contains("model"));
    }

    @Test
    @DisplayName("Combo model và ba nút khóa tắt khi thiếu dữ liệu/bận, có tooltip")
    void modelAndKeyButtonsState() {
        assertFalse(MonitorConfigControls.modelComboEnabled(false));
        assertFalse(MonitorConfigControls.modelComboTooltip(false).isBlank());
        assertTrue(MonitorConfigControls.modelComboEnabled(true));

        assertFalse(MonitorConfigControls.keyButtonsEnabled(false, false));
        assertFalse(MonitorConfigControls.keyButtonsEnabled(true, true));
        assertTrue(MonitorConfigControls.keyButtonsEnabled(true, false));
        assertTrue(MonitorConfigControls.keyButtonsTooltip(true, true).contains("Đang"));
        assertNull(MonitorConfigControls.keyButtonsTooltip(true, false));
    }

    // ------------------------------------------------------------------
    // Dựng cấu hình
    // ------------------------------------------------------------------

    @Test
    @DisplayName("MANUAL: bỏ qua chữ rác trong ô lịch bị khóa, giữ ngày/giờ/timezone đã lưu")
    void manualIgnoresScheduleText() {
        MonitorConfigControls.ProfileDraft draft = MonitorConfigControls.buildProfile(
                MonitorMode.MANUAL, EnumSet.of(DayOfWeek.TUESDAY),
                "không-phải-giờ", "", "Sai/Zone", 100, 600, 12, stored());

        assertTrue(draft.ok(), draft.error());
        MonitorProfile profile = draft.profile();
        assertEquals(MonitorMode.MANUAL, profile.mode());
        assertEquals(LocalTime.of(7, 30), profile.startTime());
        assertEquals(LocalTime.of(10, 45), profile.endTime());
        assertEquals(ZoneId.of("Asia/Ho_Chi_Minh"), profile.zoneId());
        assertEquals(Set.of(DayOfWeek.TUESDAY), profile.scheduleDays());
        assertEquals(100, profile.cooldownSeconds());
        assertEquals(600, profile.patternWindowSeconds());
        assertEquals(12, profile.patternSwitchThreshold());
        assertTrue(profile.manualEnabled(), "Cờ bật tay đang lưu phải được giữ");
        assertFalse(profile.aiEnabled());
    }

    @Test
    @DisplayName("MANUAL không cần ngày nào cũng hợp lệ")
    void manualWithoutDaysIsValid() {
        MonitorConfigControls.ProfileDraft draft = MonitorConfigControls.buildProfile(
                MonitorMode.MANUAL, EnumSet.noneOf(DayOfWeek.class),
                "", "", "", 300, 600, 12, stored());

        assertTrue(draft.ok(), draft.error());
        assertTrue(draft.profile().scheduleDays().isEmpty());
    }

    @Test
    @DisplayName("SCHEDULED: giờ sai định dạng → báo lỗi HH:mm")
    void scheduledRejectsBadTime() {
        MonitorConfigControls.ProfileDraft draft = MonitorConfigControls.buildProfile(
                MonitorMode.SCHEDULED, EnumSet.of(DayOfWeek.MONDAY),
                "8h", "11:00", "Asia/Ho_Chi_Minh", 300, 600, 12, stored());

        assertFalse(draft.ok());
        assertTrue(draft.error().contains("HH:mm"));
    }

    @Test
    @DisplayName("SCHEDULED: múi giờ sai → báo lỗi")
    void scheduledRejectsBadZone() {
        MonitorConfigControls.ProfileDraft draft = MonitorConfigControls.buildProfile(
                MonitorMode.SCHEDULED, EnumSet.of(DayOfWeek.MONDAY),
                "08:00", "11:00", "Asia/Sai_Zone", 300, 600, 12, stored());

        assertFalse(draft.ok());
        assertTrue(draft.error().contains("Múi giờ"));
    }

    @Test
    @DisplayName("SCHEDULED: chưa chọn ngày → báo lỗi")
    void scheduledRequiresDay() {
        MonitorConfigControls.ProfileDraft draft = MonitorConfigControls.buildProfile(
                MonitorMode.SCHEDULED, EnumSet.noneOf(DayOfWeek.class),
                "08:00", "11:00", "Asia/Ho_Chi_Minh", 300, 600, 12, stored());

        assertFalse(draft.ok());
        assertTrue(draft.error().contains("ngày"));
    }

    @Test
    @DisplayName("SCHEDULED: giờ bắt đầu trùng giờ kết thúc → báo lỗi")
    void scheduledRejectsEqualTimes() {
        MonitorConfigControls.ProfileDraft draft = MonitorConfigControls.buildProfile(
                MonitorMode.SCHEDULED, EnumSet.of(DayOfWeek.MONDAY),
                "08:00", "08:00", "Asia/Ho_Chi_Minh", 300, 600, 12, stored());

        assertFalse(draft.ok());
        assertNull(draft.profile());
    }

    @Test
    @DisplayName("SCHEDULED hợp lệ: dùng đúng ngày/giờ/timezone vừa nhập")
    void scheduledAcceptsValidInput() {
        MonitorConfigControls.ProfileDraft draft = MonitorConfigControls.buildProfile(
                MonitorMode.SCHEDULED,
                EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.SUNDAY),
                " 21:15 ", "01:30", " UTC ", 120, 900, 7, stored());

        assertTrue(draft.ok(), draft.error());
        MonitorProfile profile = draft.profile();
        assertEquals(MonitorMode.SCHEDULED, profile.mode());
        assertEquals(Set.of(DayOfWeek.MONDAY, DayOfWeek.SUNDAY), profile.scheduleDays());
        assertEquals(LocalTime.of(21, 15), profile.startTime());
        assertEquals(LocalTime.of(1, 30), profile.endTime());
        assertEquals(ZoneId.of("UTC"), profile.zoneId());
        assertEquals(120, profile.cooldownSeconds());
        assertEquals(7, profile.patternSwitchThreshold());
        assertTrue(profile.manualEnabled());
    }

    @Test
    @DisplayName("Không có cấu hình đã lưu vẫn dựng được profile")
    void buildWithoutStoredProfileUsesDefaults() {
        MonitorConfigControls.ProfileDraft draft = MonitorConfigControls.buildProfile(
                MonitorMode.MANUAL, EnumSet.of(DayOfWeek.MONDAY),
                "", "", "", 300, 600, 12, null);

        assertTrue(draft.ok(), draft.error());
        assertEquals(MonitorProfile.defaults().startTime(), draft.profile().startTime());
        assertEquals(MonitorProfile.defaults().zoneId(), draft.profile().zoneId());
    }

    // ------------------------------------------------------------------
    // Watchlist
    // ------------------------------------------------------------------

    @Test
    @DisplayName("Watchlist tách theo phẩy/chấm phẩy/khoảng trắng, bỏ rỗng và trùng")
    void watchlistParsing() {
        assertEquals(List.of("a.test", "b.test", "c.test"),
                MonitorConfigControls.parseWatchlist(" a.test, b.test; c.test ,, "));
        assertEquals(List.of("one.test"),
                MonitorConfigControls.parseWatchlist("one.test one.test"));
        assertTrue(MonitorConfigControls.parseWatchlist(null).isEmpty());
        assertTrue(MonitorConfigControls.parseWatchlist("   ").isEmpty());
    }
}
