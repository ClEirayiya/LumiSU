package me.weishu.claudsu.data.scriptreview

import me.weishu.claudsu.R
import me.weishu.claudsu.ui.screen.scriptreview.scriptReviewBrokerLabel
import me.weishu.claudsu.ui.screen.scriptreview.scriptReviewKernelLabel
import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptReviewPanelStatusTest {
    @Test fun offlineBrokerStillLabelsTheKernelGateEnabled() {
        val state = ScriptReviewConfig(kernelEnabled = true, kernelActive = false).kernelState
        assertEquals(R.string.script_review_kernel_active, scriptReviewKernelLabel(state))
        assertEquals(R.string.script_review_broker_offline, scriptReviewBrokerLabel(state))
    }

    @Test fun onlyConfirmedDisabledStateGetsTheDisabledLabel() {
        val state = ScriptReviewConfig(kernelEnabled = false, kernelActive = false).kernelState
        assertEquals(R.string.script_review_kernel_inactive, scriptReviewKernelLabel(state))
        assertEquals(R.string.script_review_broker_not_required, scriptReviewBrokerLabel(state))
    }

    @Test fun missingAndConflictingReadbacksStayUnknown() {
        for (config in listOf(ScriptReviewConfig(), ScriptReviewConfig(kernelEnabled = false, kernelActive = true))) {
            assertEquals(R.string.script_review_unknown, scriptReviewKernelLabel(config.kernelState))
            assertEquals(R.string.script_review_unknown, scriptReviewBrokerLabel(config.kernelState))
        }
    }

    @Test fun activeGateAndBrokerHaveSeparateLabels() {
        val state = ScriptReviewConfig(kernelEnabled = true, kernelActive = true).kernelState
        assertEquals(R.string.script_review_kernel_active, scriptReviewKernelLabel(state))
        assertEquals(R.string.script_review_broker_online, scriptReviewBrokerLabel(state))
    }
}
