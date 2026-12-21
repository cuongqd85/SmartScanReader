package com.smartscan.reader.domain.onboarding

sealed interface OnboardingDecision {
    data object AlreadyCompleted : OnboardingDecision
    data class AutoCompleteExistingUser(val enableEnglishAddon: Boolean) : OnboardingDecision
    data object ShowOnboardingDialog : OnboardingDecision
}

/**
 * Quyết định hiển thị hộp thoại chọn chế độ lần đầu hay tự động giữ cấu hình
 * cho người dùng nâng cấp từ v1.0–v1.8 (đã có tài liệu hoặc từ vựng trong Room).
 */
object OnboardingResolver {
    fun resolve(
        hasCompletedOnboarding: Boolean,
        vocabCount: Int,
        documentCount: Int
    ): OnboardingDecision {
        if (hasCompletedOnboarding) {
            return OnboardingDecision.AlreadyCompleted
        }
        if (vocabCount > 0 || documentCount > 0) {
            return OnboardingDecision.AutoCompleteExistingUser(enableEnglishAddon = true)
        }
        return OnboardingDecision.ShowOnboardingDialog
    }
}
