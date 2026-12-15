package com.sysora.app.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.sysora.app.core.common.AppSettings
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.PlanDialog
import com.sysora.app.core.design.SysoraTheme
import com.sysora.app.core.design.TunableCard
import com.sysora.app.core.optimization.Category
import com.sysora.app.core.optimization.Change
import com.sysora.app.core.optimization.Constraint
import com.sysora.app.core.optimization.OpKind
import com.sysora.app.core.optimization.Plan
import com.sysora.app.core.optimization.PlanItem
import com.sysora.app.core.optimization.Target
import com.sysora.app.core.optimization.Tunable
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.app.Application

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class) // keep the real app container out of component tests
class ComponentsUiTest {
    @get:Rule val rule = createComposeRule()

    private val governor = Tunable(Target.SysFile("/sys/devices/system/cpu/cpufreq/policy0/scaling_governor"), "Governor", "CPU governor", Category.CPU,
        Constraint.Choice(listOf("schedutil", "performance")))

    @Test fun missingValuesShowUnavailableNotZero() {
        rule.setContent { SysoraTheme(AppSettings()) { InfoRow("Temperature", null) } }
        rule.onNodeWithText("Unavailable").assertExists()
    }

    @Test fun lockedTunableExplainsWhyAndCannotApply() {
        rule.setContent {
            SysoraTheme(AppSettings()) {
                TunableCard(governor, "schedutil", null, "Root access is required to modify kernel parameters.", false, onApply = {}, onRestore = {})
            }
        }
        rule.onNodeWithText("Root access is required to modify kernel parameters.").assertExists()
        rule.onNodeWithText("Apply").assertDoesNotExist()
        rule.onNodeWithText("performance").assertDoesNotExist() // no picker either
    }

    @Test fun sharedLockReasonIsHiddenOnTheCard() {
        rule.setContent {
            SysoraTheme(AppSettings()) {
                TunableCard(governor, "schedutil", null, "Root access is required to modify kernel parameters.", false, showLockReason = false, onApply = {}, onRestore = {})
            }
        }
        rule.onNodeWithText("Root access is required to modify kernel parameters.").assertDoesNotExist()
        rule.onNodeWithText("Apply").assertDoesNotExist()
    }

    @Test fun unreadableTunableShowsUnavailable() {
        rule.setContent { SysoraTheme(AppSettings()) { TunableCard(governor, null, null, null, false, onApply = {}, onRestore = {}) } }
        rule.onNodeWithText("Current value cannot be read at this privilege level.").assertExists()
    }

    @Test fun selectingNewValueEnablesApplyAndEmitsIt() {
        var applied: String? = null
        rule.setContent { SysoraTheme(AppSettings()) { TunableCard(governor, "schedutil", "schedutil", null, false, onApply = { applied = it }, onRestore = {}) } }
        rule.onNodeWithText("Apply").assertIsNotEnabled()
        rule.onNodeWithText("performance").performClick()
        rule.onNodeWithText("Apply").assertIsEnabled().performClick()
        assertEquals("performance", applied)
    }

    @Test fun planDialogShowsErrorsAndDisablesApplyWhenNothingApplies() {
        val plan = Plan(OpKind.CHANGE, "Change Governor", listOf(
            PlanItem(Change(governor.target, "performance", "Governor", governor.constraint, governor), null, "Root access is required to modify kernel parameters."),
        ))
        rule.setContent { SysoraTheme(AppSettings()) { PlanDialog(plan, {}, {}) } }
        rule.onNodeWithText("None of these changes can be applied.").assertExists()
        rule.onNodeWithText("Apply").assertIsNotEnabled()
    }

    @Test fun planDialogPreviewsOldAndNewValues() {
        var confirmed = false
        val plan = Plan(OpKind.CHANGE, "Change Governor", listOf(PlanItem(Change(governor.target, "performance", "Governor", governor.constraint, governor), "schedutil", null)))
        rule.setContent { SysoraTheme(AppSettings()) { PlanDialog(plan, { confirmed = true }, {}) } }
        rule.onNodeWithText("schedutil  →  performance").assertExists()
        rule.onNodeWithText("Apply 1").performClick()
        assertEquals(true, confirmed)
    }
}
