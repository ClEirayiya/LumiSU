package me.weishu.claudsu.screenshot

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * One measured rectangle, in dp, in root coordinates.
 *
 * Every rule below is stated in dp because that is the unit the design is written in; the
 * renderer works in pixels and [AuditProbes] converts once, so a rule never has to know the
 * density.
 */
data class AuditBox(
    val name: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h

    fun contains(other: AuditBox, tolerance: Float = 0.5f): Boolean =
        other.x >= x - tolerance &&
            other.y >= y - tolerance &&
            other.right <= right + tolerance &&
            other.bottom <= bottom + tolerance

    /**
     * Overlap on **both** axes, larger than [tolerance].
     *
     * Edge-to-edge siblings are not an overlap: two buttons laid out by the same Row have
     * `first.right == second.left` up to float noise, and the first version of this predicate
     * (strict `<` on each edge) reported `intersects … by 0.0×51.3 dp` on every such pair. The
     * tolerance is the audit's own 0.5 dp, so a real overlap below half a dp is still reported
     * as clean — that is the smallest distance the gate can measure anyway.
     */
    fun intersects(other: AuditBox, tolerance: Float = 0.5f): Boolean {
        val dx = minOf(right, other.right) - maxOf(x, other.x)
        val dy = minOf(bottom, other.bottom) - maxOf(y, other.y)
        return dx > tolerance && dy > tolerance
    }

    override fun toString(): String =
        "$name[${x.fmt()},${y.fmt()} ${w.fmt()}×${h.fmt()}]"
}

private fun Float.fmt(): String = String.format("%.1f", this)

/**
 * Registers named nodes while a screen renders.
 *
 * Usage in a render test:
 * ```
 * val probes = AuditProbes(density)
 * paparazzi.snapshot {
 *     Frame {
 *         Box(probes.node("panel")) { ScreenBody(...) }
 *     }
 * }
 * probes.assertClean(audit)
 * ```
 *
 * The name has to be unique; a repeated name is itself a violation, because two nodes with the
 * same name means the test is measuring the wrong one.
 */
class AuditProbes(private val density: Density) {

    private val boxes = mutableStateMapOf<String, AuditBox>()
    private val duplicates = mutableSetOf<String>()

    fun node(name: String): Modifier = Modifier.onGloballyPositioned { coordinates ->
        val position: Offset = coordinates.positionInRoot()
        val size = coordinates.size
        val box = AuditBox(
            name = name,
            x = position.x / density.density,
            y = position.y / density.density,
            w = size.width / density.density,
            h = size.height / density.density,
        )
        if (boxes.put(name, box) != null) duplicates += name
    }

    fun box(name: String): AuditBox =
        boxes[name] ?: error("no node named '$name' was measured; known: ${boxes.keys.sorted()}")

    fun names(): List<String> = boxes.keys.sorted()

    fun all(): List<AuditBox> = boxes.values.sortedBy { it.name }

    fun duplicateNames(): Set<String> = duplicates
}

/**
 * The nine hard gates, as executable checks.
 *
 * A rule that cannot be decided from geometry alone is not faked here: text overflow is
 * measured with the same [TextMeasurer] the UI uses, and everything that needs to know which
 * node is a card or a dialog takes the two nodes as arguments. The caller therefore has to name
 * its nodes; an unnamed node cannot be audited, which is the point.
 */
class GeometryAudit(
    private val screenWidthDp: Float,
    private val screenHeightDp: Float,
) {

    private val violations = mutableListOf<String>()

    fun violations(): List<String> = violations.toList()

    fun failed(): Boolean = violations.isNotEmpty()

    /** Human-readable list, one violation per line, prefixed with the rule number. */
    fun report(): String = if (violations.isEmpty()) {
        "0 violations"
    } else {
        buildString {
            appendLine("${violations.size} violation(s):")
            violations.forEach { appendLine("  $it") }
        }.trimEnd()
    }

    fun assertClean(label: String) {
        check(!failed()) { "$label failed the geometry audit\n${report()}" }
    }

    private fun fail(rule: Int, message: String) {
        violations += "R$rule $message"
    }

    // R1 - a child must stay inside its parent's content box (0.5 dp tolerance).
    fun childInsideParent(child: AuditBox, parent: AuditBox, tolerance: Float = 0.5f) {
        if (!parent.contains(child, tolerance)) {
            fail(
                1,
                "${child.name} $child escapes ${parent.name} $parent " +
                    "(overflow left ${(parent.x - child.x).fmt()} top ${(parent.y - child.y).fmt()} " +
                    "right ${(child.right - parent.right).fmt()} bottom ${(child.bottom - parent.bottom).fmt()} dp)",
            )
        }
    }

    /**
     * R1 for rows that live inside a scrolling list: only the sides are comparable.
     *
     * The page probe sits on the viewport, so a row below the fold has a `bottom` past it by
     * construction. Measuring that as "escaping the page" turned scrolling into a violation, which
     * says nothing about the layout. Horizontal containment still catches the real defect - a row
     * wider than the screen.
     */
    fun insideHorizontally(child: AuditBox, parent: AuditBox, tolerance: Float = 0.5f) {
        val left = parent.x - child.x
        val right = child.right - parent.right
        if (left > tolerance || right > tolerance) {
            fail(1, "${child.name} $child escapes ${parent.name} horizontally " +
                "(overflow left ${left.fmt()} right ${right.fmt()} dp)")
        }
    }

    // R2 - siblings must not intersect (0 tolerance).
    fun siblingsDoNotOverlap(first: AuditBox, second: AuditBox) {
        if (first.intersects(second)) {
            val overlapX = minOf(first.right, second.right) - maxOf(first.x, second.x)
            val overlapY = minOf(first.bottom, second.bottom) - maxOf(first.y, second.y)
            fail(
                2,
                "${first.name} $first intersects ${second.name} $second " +
                    "by ${overlapX.fmt()}×${overlapY.fmt()} dp",
            )
        }
    }

    // R3 - text must fit: measured width <= available width, and either it fits vertically or
    // the caller declares an ellipsis/maxLines. `ellipsized` means the composable passed
    // `overflow = TextOverflow.Ellipsis`, which is allowed to cut.
    fun textFits(
        name: String,
        text: String,
        style: TextStyle,
        measurer: TextMeasurer,
        density: Density,
        availableWidthDp: Float,
        maxLines: Int = Int.MAX_VALUE,
        ellipsized: Boolean = false,
    ): TextLayoutResult {
        val widthPx = with(density) { availableWidthDp.dp.roundToPx() }
        val result = measurer.measure(
            text = text,
            style = style,
            maxLines = maxLines,
            constraints = Constraints(maxWidth = widthPx),
        )
        val measuredWidthDp = result.size.width / density.density
        if (measuredWidthDp > availableWidthDp + 0.5f && !ellipsized) {
            fail(
                3,
                "$name text is ${measuredWidthDp.fmt()} dp wide in ${availableWidthDp.fmt()} dp " +
                    "and has no ellipsis: \"${text.take(48)}\"",
            )
        }
        if (result.hasVisualOverflow && !ellipsized) {
            fail(3, "$name text overflows visually: \"${text.take(48)}\"")
        }
        return result
    }

    // R4 - a text row must be at least 1.2x its font size tall.
    fun rowHeightIsReadable(name: String, box: AuditBox, fontSizeSp: Float, lineCount: Int = 1) {
        val minimum = fontSizeSp * 1.2f * lineCount
        if (box.h + 0.5f < minimum) {
            fail(4, "$name is ${box.h.fmt()} dp tall for ${fontSizeSp.fmt()} sp × $lineCount (needs ${minimum.fmt()})")
        }
    }

    // R5 - anything clickable is at least 48x48 dp.
    fun touchTarget(name: String, box: AuditBox, minimum: Float = 48f) {
        if (box.w + 0.5f < minimum || box.h + 0.5f < minimum) {
            fail(5, "$name is ${box.w.fmt()}×${box.h.fmt()} dp, below ${minimum.fmt()}×${minimum.fmt()}")
        }
    }

    // R6 - card padding: at least 12 dp, and at most 16 dp when the content is a COUI row that
    // brings its own `insideMargin`.
    fun cardPadding(
        card: String,
        cardBox: AuditBox,
        content: AuditBox,
        minimum: Float = 12f,
        maximum: Float = 16f,
    ) {
        val left = content.x - cardBox.x
        val right = cardBox.right - content.right
        val top = content.y - cardBox.y
        val bottom = cardBox.bottom - content.bottom
        val tightest = minOf(left, right, top, bottom)
        if (tightest + 0.5f < minimum) {
            fail(6, "$card padding is ${tightest.fmt()} dp (left ${left.fmt()} right ${right.fmt()} top ${top.fmt()} bottom ${bottom.fmt()}), below ${minimum.fmt()}")
        }
        val loosest = maxOf(left, right, top, bottom)
        if (loosest > maximum + 0.5f) {
            fail(6, "$card padding is ${loosest.fmt()} dp on one side, above ${maximum.fmt()} (double inset)")
        }
    }

    // R7 - the last list item must clear the bottom bar by 16 dp plus the navigation inset.
    fun bottomBreath(lastItem: AuditBox, bottomBarTopDp: Float, navigationInsetDp: Float, minimum: Float = 16f) {
        val gap = bottomBarTopDp - lastItem.bottom
        val needed = minimum + navigationInsetDp
        if (gap + 0.5f < needed) {
            fail(7, "${lastItem.name} ends at ${lastItem.bottom.fmt()} dp, ${gap.fmt()} dp above the bar (needs ${needed.fmt()})")
        }
    }

    // R8 - a dialog is at most screen - 32 dp wide and stays inside the safe area.
    fun dialogFits(box: AuditBox, statusInsetDp: Float, navigationInsetDp: Float, margin: Float = 16f) {
        val maxWidth = screenWidthDp - 2 * margin
        if (box.w > maxWidth + 0.5f) {
            fail(8, "${box.name} is ${box.w.fmt()} dp wide, above ${maxWidth.fmt()} (screen ${screenWidthDp.fmt()} − 32)")
        }
        if (box.x + 0.5f < margin || box.right > screenWidthDp - margin + 0.5f) {
            fail(8, "${box.name} $box does not keep a ${margin.fmt()} dp side margin")
        }
        if (box.y + 0.5f < statusInsetDp || box.bottom > screenHeightDp - navigationInsetDp + 0.5f) {
            fail(8, "${box.name} $box is under a system bar (status ${statusInsetDp.fmt()}, nav ${navigationInsetDp.fmt()})")
        }
    }

    // R9 - a top bar is 56 dp tall and starts below the status bar.
    fun titleBar(bar: AuditBox, statusInsetDp: Float, height: Float = 56f) {
        if (bar.h + 0.5f < height) {
            fail(9, "${bar.name} is ${bar.h.fmt()} dp tall, below ${height.fmt()}")
        }
        if (abs(bar.y - statusInsetDp) > 0.5f) {
            fail(9, "${bar.name} starts at ${bar.y.fmt()} dp, status bar ends at ${statusInsetDp.fmt()}")
        }
    }
}

/** Convenience wrapper so a render test can name a subtree without importing [Box]. */
@Composable
fun AuditNode(probes: AuditProbes, name: String, content: @Composable () -> Unit) {
    Box(probes.node(name)) { content() }
}
