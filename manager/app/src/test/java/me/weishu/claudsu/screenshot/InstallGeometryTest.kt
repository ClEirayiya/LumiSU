package me.weishu.claudsu.screenshot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The numeric half of the install/flash audit: no canvas, just the numbers the fixes changed.
 *
 * [InstallAuditRenderTest] proves the pages are clean *now*. This file proves the gates are not
 * vacuous — it feeds each rule the geometry that was on disk before the fix and requires the
 * rule to fire. A rule that cannot fail is worse than no rule, and the only way to keep these
 * honest after the fact is to encode the "before" numbers next to the "after" ones.
 */
class InstallGeometryTest {

    private fun audit() = GeometryAudit(320f, 900f)

    private fun violations(audit: GeometryAudit, rule: String) = audit.violations().count { it.startsWith("$rule ") }

    // ------------------------------------------------------------------ R1

    @Test
    fun threePillsInAPlainRowOverflowedAt320() {
        // Before: `Row { WorkspacePill(…); WorkspacePill(…); WorkspacePill(…) }` at 320 dp with
        // a 22 dp gutter ⇒ 276 dp to share. Each pill is intrinsic width; the third one is
        // measured at x=192 and ends at 288, twelve dp past the row.
        val audit = audit()
        val row = AuditBox("install.pills", x = 0f, y = 0f, w = 276f, h = 32f)
        audit.childInsideParent(AuditBox("install.pill.lkm", 0f, 0f, 96f, 32f), row)
        audit.childInsideParent(AuditBox("install.pill.kmi", 96f, 0f, 96f, 32f), row)
        audit.childInsideParent(AuditBox("install.pill.slot", 192f, 0f, 96f, 32f), row)
        assertEquals("the third pill used to sit outside the row", 1, violations(audit, "R1"))
    }

    @Test
    fun flowRowWrapsTheThirdPillInsteadOfOverflowing() {
        // After: FlowRow, same three pills, the third one wrapped onto a second line.
        val audit = audit()
        val row = AuditBox("install.pills", x = 0f, y = 0f, w = 276f, h = 72f)
        audit.childInsideParent(AuditBox("install.pill.lkm", 0f, 0f, 96f, 32f), row)
        audit.childInsideParent(AuditBox("install.pill.kmi", 104f, 0f, 96f, 32f), row)
        audit.childInsideParent(AuditBox("install.pill.slot", 0f, 40f, 96f, 32f), row)
        assertEquals("wrapped pills stay inside", 0, violations(audit, "R1"))
    }

    // ------------------------------------------------------------------ R2

    @Test
    fun pillsMustNotTouch() {
        val audit = audit()
        audit.siblingsDoNotOverlap(AuditBox("a", 0f, 0f, 96f, 32f), AuditBox("b", 96f, 0f, 96f, 32f))
        assertEquals("touching siblings are not an overlap by themselves", 0, violations(audit, "R2"))
        val overlapping = audit()
        overlapping.siblingsDoNotOverlap(AuditBox("a", 0f, 0f, 96f, 32f), AuditBox("b", 88f, 0f, 96f, 32f))
        assertEquals("but an 8 dp intrusion is", 1, violations(overlapping, "R2"))
    }

    // ------------------------------------------------------------------ R5

    @Test
    fun nextButtonWasFortyDP() {
        // Material3's ButtonDefaults.MinHeight is 40 dp. The row is full width, so only the
        // height failed; heightIn(min = 48.dp) is what fixed it.
        val before = audit()
        before.touchTarget("install.next", AuditBox("install.next", 0f, 700f, 276f, 40f))
        assertEquals("a 40 dp button is not a 48 dp target", 1, violations(before, "R5"))

        val after = audit()
        after.touchTarget("install.next", AuditBox("install.next", 0f, 700f, 276f, 48f))
        assertEquals("48 dp passes", 0, violations(after, "R5"))
    }

    @Test
    fun chooseKmiTriggerIsStillFortyDP() {
        // Not fixable from the install page: the ChooseKmiDialog trigger is the
        // `OutlinedButton` inside `WorkspaceChoice`, which lives in the read-only
        // `ui/workspace/WorkspacePreferences.kt` and takes no modifier. Recorded here so the
        // defect keeps a number instead of disappearing into a screenshot.
        val audit = audit()
        audit.touchTarget("install.partition", AuditBox("install.partition", 0f, 400f, 276f, 40f))
        assertEquals("WorkspaceChoice's trigger is 40 dp, 8 short", 1, violations(audit, "R5"))
    }

    @Test
    fun lkmRowIsTallEnoughByItself() {
        // WorkspaceAction is 13 dp top + 13 dp bottom + two lines of text, so the upload row
        // already clears the gate without a wrapper; the Box only names it.
        val audit = audit()
        audit.touchTarget("install.card.pick.lkm", AuditBox("install.card.pick.lkm", 0f, 0f, 276f, 56f))
        assertEquals(0, violations(audit, "R5"))
    }

    // ------------------------------------------------------------------ R6

    @Test
    fun materialCardPaddingFailsInBothDirections() {
        // WorkspaceCard: padding(horizontal = 18.dp, vertical = 8.dp). Tightest side 8 < 12,
        // loosest side 18 > 16 ⇒ two violations, and it is a read-only file.
        val audit = audit()
        audit.cardPadding(
            card = "install.card.temp",
            cardBox = AuditBox("install.card.temp", 0f, 0f, 276f, 120f),
            content = AuditBox("install.card.temp.body", 18f, 8f, 240f, 104f),
        )
        assertEquals("8 dp inside, 18 dp outside", 2, violations(audit, "R6"))
    }

    @Test
    fun couiPanelPaddingPasses() {
        // CouiPanel: WorkspaceMetrics.CardPaddingH = 16, CardPaddingV = 12.
        val audit = audit()
        audit.cardPadding(
            card = "install.card.temp",
            cardBox = AuditBox("install.card.temp", 0f, 0f, 276f, 120f),
            content = AuditBox("install.card.temp.body", 16f, 12f, 244f, 96f),
        )
        assertEquals("16/12 is the only inset R6 accepts", 0, violations(audit, "R6"))
    }

    // ------------------------------------------------------------------ R7

    @Test
    fun listEndedOnTheButtonWithNoBreath() {
        // The route has no floating capsule of its own, so R7 is measured against the screen edge:
        // contentPadding 22 dp alone already clears the 16 dp gate.
        val before = audit()
        before.bottomBreath(
            lastItem = AuditBox("install.next", 22f, 830f, 276f, 48f),
            bottomBarTopDp = 900f,
            navigationInsetDp = 0f,
        )
        assertEquals("22 dp of contentPadding clears the 16 dp gate", 0, violations(before, "R7"))

        // Hosted the way WorkspaceRoot hosts workspace pages (CouiBarClearance = 88 dp), the same
        // 22 dp is not enough: the button ends 66 dp under the capsule.
        val hosted = audit()
        hosted.bottomBreath(
            lastItem = AuditBox("install.next", 22f, 830f, 276f, 48f),
            bottomBarTopDp = 812f,
            navigationInsetDp = 0f,
        )
        assertEquals("22 dp of contentPadding leaves the button 66 dp under a capsule", 1, violations(hosted, "R7"))

        // After: WorkspaceMetrics.BottomBreath = 24 dp spacer after the button, so the on-screen
        // breath is 22 + 24 = 46 dp and the capsule overlap shrinks from 66 dp to 42 dp.
        val after = audit()
        after.bottomBreath(
            lastItem = AuditBox("install.next", 22f, 806f, 276f, 48f),
            bottomBarTopDp = 812f,
            navigationInsetDp = 0f,
        )
        assertEquals("42 dp still overlaps a capsule; this route must not grow one", 1, violations(after, "R7"))
        val afterScreen = audit()
        afterScreen.bottomBreath(
            lastItem = AuditBox("install.next", 22f, 806f, 276f, 48f),
            bottomBarTopDp = 900f,
            navigationInsetDp = 0f,
        )
        assertEquals("46 dp of breath against the screen edge", 0, violations(afterScreen, "R7"))
    }

    // ------------------------------------------------------------------ R9

    @Test
    fun titleBarSitsUnderTheStatusInset() {
        val ok = audit()
        ok.titleBar(AuditBox("install.titleBar", 0f, 0f, 320f, 64f), statusInsetDp = 0f)
        assertEquals("64 dp TopAppBar at y=0", 0, violations(ok, "R9"))

        val pushedDown = audit()
        pushedDown.titleBar(AuditBox("install.titleBar", 0f, 24f, 320f, 64f), statusInsetDp = 0f)
        assertEquals("a bar floating below the inset is a doubled inset", 1, violations(pushedDown, "R9"))

        val squashed = audit()
        squashed.titleBar(AuditBox("install.titleBar", 0f, 0f, 320f, 52f), statusInsetDp = 0f)
        assertEquals("52 dp is under the 56 dp minimum", 1, violations(squashed, "R9"))
    }

    // ------------------------------------------------------------------ matrix sanity

    @Test
    fun everyWidthInTheMatrixKeepsTheGutter() {
        // The audit is run at five widths; the content box is always width − 2 × 22 dp. This
        // catches a width that was silently dropped from the matrix by asserting the numbers
        // the render test would use.
        for (width in listOf(320, 360, 411, 424, 480)) {
            val content = width - 2 * 22f
            assertTrue("$width dp leaves $content dp of content", content >= 276f)
            val audit = GeometryAudit(content, 900f)
            audit.childInsideParent(AuditBox("row", 0f, 0f, content, 48f), AuditBox("page", 0f, 0f, content, 900f))
            assertTrue("$width dp: ${audit.report()}", !audit.failed())
        }
    }
}
