package com.smartscan.reader.domain.security

import com.smartscan.reader.ui.viewer.PageOrganizerGridMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockControllerTest {

    @Test
    fun coldStartLocksImmediatelyWhenEnabledAndUnlocksAfterAuthentication() {
        var nowMs = 1_000L
        val controller = AppLockController(clock = { nowMs })

        // Mặc định khi chưa bật khóa -> không khóa
        controller.syncSettings(enabled = false, timeoutSeconds = 60, canAuthenticate = true)
        assertFalse(controller.state.value.isLocked)

        // Khi bật khóa từ dữ liệu lưu sẵn (cold start) -> phải khóa ngay lập tức!
        controller.syncSettings(enabled = true, timeoutSeconds = 60, canAuthenticate = true)
        assertTrue(controller.state.value.isLocked)

        // Người dùng bấm Hủy trên hộp thoại vân tay -> vẫn giữ khóa + báo lỗi rõ ràng
        controller.onAuthenticationStarted()
        assertTrue(controller.state.value.isAuthenticating)
        controller.onAuthenticationFailedOrCancelled("Đã hủy xác thực")
        assertTrue(controller.state.value.isLocked)
        assertFalse(controller.state.value.isAuthenticating)
        assertEquals("Đã hủy xác thực", controller.state.value.errorMessage)

        // Xác thực vân tay thành công -> mở khóa sạch
        controller.onAuthenticationStarted()
        controller.onAuthenticationSucceeded()
        assertFalse(controller.state.value.isLocked)
        assertFalse(controller.state.value.isAuthenticating)
        assertNull(controller.state.value.errorMessage)
    }

    @Test
    fun backgroundTimeoutHonorsThresholdAndDoesNotRelockDuringSystemPinPrompt() {
        var nowMs = 10_000L
        val controller = AppLockController(clock = { nowMs })

        // Người dùng vừa bật công tắc trong Cài đặt -> không khóa ngay giữa phiên đang thao tác
        controller.syncSettings(
            enabled = true,
            timeoutSeconds = 60,
            canAuthenticate = true,
            unlockedBySettingsToggle = true
        )
        assertFalse(controller.state.value.isLocked)

        // Ẩn ứng dụng 59 giây (< 60s) -> quay lại vẫn mở
        controller.onAppBackgrounded()
        nowMs += 59_000L
        controller.onAppForegrounded()
        assertFalse(controller.state.value.isLocked)

        // Ẩn ứng dụng đủ 60 giây (>= 60s) -> quay lại tự động khóa!
        controller.onAppBackgrounded()
        nowMs += 60_000L
        controller.onAppForegrounded()
        assertTrue(controller.state.value.isLocked)

        // Trên Android 8-10, màn hình nhập PIN hệ thống có thể gọi onStop/onStart của Activity khi đang isAuthenticating
        controller.onAuthenticationStarted()
        controller.onAppBackgrounded()
        nowMs += 5_000L
        controller.onAppForegrounded()
        controller.onAuthenticationSucceeded()
        assertFalse(controller.state.value.isLocked)

        // Timeout = 0 giây ("Ngay lập tức") -> vừa ẩn rồi mở lại là khóa ngay
        controller.syncSettings(enabled = true, timeoutSeconds = 0, canAuthenticate = true)
        controller.onAppBackgrounded()
        nowMs += 50L
        controller.onAppForegrounded()
        assertTrue(controller.state.value.isLocked)

        // Nếu thiết bị bị gỡ hết khóa màn hình (canAuthenticate = false) -> tự hạ khóa an toàn, tránh kẹt chết app
        controller.syncSettings(enabled = true, timeoutSeconds = 0, canAuthenticate = false)
        assertFalse(controller.state.value.isLocked)
    }

    @Test
    fun pageOrganizerGridMathHandles3ColumnHitTestMoveAndLastPageProtection() {
        val cells = listOf(
            PageOrganizerGridMath.GridCellBounds(index = 0, left = 0, top = 0, width = 100, height = 140),
            PageOrganizerGridMath.GridCellBounds(index = 1, left = 110, top = 0, width = 100, height = 140),
            PageOrganizerGridMath.GridCellBounds(index = 2, left = 220, top = 0, width = 100, height = 140),
            PageOrganizerGridMath.GridCellBounds(index = 3, left = 0, top = 150, width = 100, height = 140)
        )
        assertEquals(2, PageOrganizerGridMath.findTargetCellIndex(cells, 250f, 60f))
        assertEquals(3, PageOrganizerGridMath.findTargetCellIndex(cells, 45f, 200f))
        assertNull(PageOrganizerGridMath.findTargetCellIndex(cells, 500f, 500f))

        assertEquals(
            listOf("p3", "p1", "p2", "p4"),
            PageOrganizerGridMath.moveItem(listOf("p1", "p2", "p3", "p4"), fromIndex = 2, toIndex = 0)
        )
        assertFalse(PageOrganizerGridMath.canDeleteSelection(totalPages = 1, selectedCount = 1))
        assertFalse(PageOrganizerGridMath.canDeleteSelection(totalPages = 3, selectedCount = 3))
        assertFalse(PageOrganizerGridMath.canDeleteSelection(totalPages = 3, selectedCount = 0))
        assertTrue(PageOrganizerGridMath.canDeleteSelection(totalPages = 3, selectedCount = 2))
    }
}
