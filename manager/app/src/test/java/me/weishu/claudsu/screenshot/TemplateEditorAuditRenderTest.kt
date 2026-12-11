package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.data.model.TemplateInfo
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.templateeditor.TemplateEditorActions
import me.weishu.claudsu.ui.screen.templateeditor.TemplateEditorScreenMaterial
import me.weishu.claudsu.ui.screen.templateeditor.TemplateEditorUiState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.workspace.LocalWorkspaceProbe
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The template editor at every width, with its geometry gates asserted on the rendered boxes.
 *
 * Two structural facts decide the fixture. First, the page carries one card of text fields and then
 * hands the rest of its height to RootProfileConfig, whose six panels expose no probe at all - the
 * gates therefore stop at the field card and the page proportions, and never claim to have measured
 * the root panels. Second, the id field only exists while creating, so the same screen composes a
 * different card in its two modes; both are covered.
 *
 * Nothing here touches the Natives object: a [TemplateInfo] is a plain data class whose defaults
 * are compile time constants and enum ordinals, and the Material root panel reads only enums and
 * the profile data class. The one native call in that area lives in the SELinux dialog, which is
 * built on click and is never composed by a snapshot.
 */
class TemplateEditorAuditRenderTest : RenderTestBase(widthDp = 360, heightDp = HEIGHT) {

    private companion object {
        /**
         * The field card plus six root panels run past a phone viewport; the frame is taller than
         * the device so a gate can still tell "laid out below the fold" from "laid out over the
         * fields". 320 is a small phone, 480 a small tablet.
         */
        const val HEIGHT = 1400

        val WIDTHS = listOf(320, 360, 411, 424, 480)

        const val NAME = "网络加速"
        const val ID = "netfix"
        const val AUTHOR = "weishu"
        const val DESCRIPTION = "把 hosts 指到本地，改完立即生效。"

        const val LONG_NAME = "ChinaMobileCustomizedSyncServicePartnerPushProviderInternal"
        const val LONG_ID = "com.chinamobile.customized.syncservice.partnerpush.provider"
        const val LONG_AUTHOR = "weishu-and-the-whole-claudsu-maintainer-collective"
    }

    // --- fixtures -------------------------------------------------------------------------

    private fun template(
        id: String = ID,
        name: String = NAME,
        author: String = AUTHOR,
        description: String = DESCRIPTION,
    ) = TemplateInfo(id = id, name = name, author = author, description = description)

    private fun state(
        current: TemplateInfo = template(),
        initial: TemplateInfo = current,
        readOnly: Boolean = false,
        isCreation: Boolean = true,
        idErrorHint: String = "",
    ) = TemplateEditorUiState(
        template = current,
        initialTemplate = initial,
        readOnly = readOnly,
        isCreation = isCreation,
        idErrorHint = idErrorHint,
    )

    private val actions = TemplateEditorActions(
        onBack = {},
        onDelete = {},
        onSave = {},
        onNameChange = {},
        onIdChange = {},
        onAuthorChange = {},
        onDescriptionChange = {},
        onProfileChange = {},
    )

    // --- harness --------------------------------------------------------------------------

    private var scene: Scene? = null

    private class Scene(
        val probes: AuditProbes,
        val measurer: TextMeasurer,
        val density: Density,
    )

    @Composable
    private fun auditScope(content: @Composable () -> Unit) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val probes = remember(density) { AuditProbes(density) }
        SideEffect { scene = Scene(probes, measurer, density) }
        CompositionLocalProvider(
            LocalWorkspaceProbe provides { name, modifier -> modifier.then(probes.node(name)) },
        ) {
            content()
        }
    }

    @Composable
    private fun Frame(skin: UiSkin, dark: Boolean, content: @Composable () -> Unit) {
        LumiSUTheme(
            appSettings = AppSettings(
                colorMode = if (dark) ColorMode.DARK else ColorMode.LIGHT,
                keyColor = 0,
                paletteStyle = PaletteStyle.TonalSpot,
                colorSpec = ColorSpec.SpecVersion.SPEC_2021,
            ),
            uiMode = UiMode.Material,
            skin = skin,
        ) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                auditScope(content)
            }
        }
    }

    private fun cell(
        name: String,
        widthDp: Int,
        skin: UiSkin,
        fontScale: Float = 1.0f,
        dark: Boolean = true,
        height: Int = HEIGHT,
        gates: (Cell) -> Unit,
        content: @Composable () -> Unit,
    ) {
        scene = null
        paparazzi.at(widthDp = widthDp, heightDp = height, fontScale = fontScale)
        paparazzi.snapshot(name = name) { Frame(skin, dark) { content() } }
        val produced = scene ?: error("$name rendered without a probe scope")
        val names = produced.probes.names().toList()
        val audit = GeometryAudit(widthDp.toFloat(), height.toFloat())
        gates(Cell(audit, produced, widthDp, height, names))
        assertTrue("$name: no probe node was recorded", names.isNotEmpty())
        println(
            "AUDIT|$name|${skin.value}|$widthDp|$fontScale|" +
                "${audit.violations().size}|dup=${produced.probes.duplicateNames().size}"
        )
        assertTrue("$name\n" + audit.report(), !audit.failed())
    }

    private class Cell(
        val audit: GeometryAudit,
        val scene: Scene,
        val widthDp: Int,
        val heightDp: Int,
        private val names: Collection<String>,
    ) {
        val root = AuditBox("root", 0f, 0f, widthDp.toFloat(), heightDp.toFloat())

        fun has(name: String) = name in names

        fun box(name: String) = scene.probes.box(name)

        /** Boxes exist only for what the page composed; every gate skips a missing node. */
        fun opt(name: String): AuditBox? = if (has(name)) scene.probes.box(name) else null

        fun nest(child: String, parent: String) {
            val outer = opt(parent) ?: return
            val inner = opt(child) ?: return
            audit.childInsideParent(inner, outer)
        }

        fun separate(first: String, second: String) {
            val a = opt(first) ?: return
            val b = opt(second) ?: return
            audit.siblingsDoNotOverlap(a, b)
        }

        fun line(name: String, fontSizeSp: Float, lineCount: Int = 1) {
            val target = opt(name) ?: return
            audit.rowHeightIsReadable(name, target, fontSizeSp, lineCount)
        }

        fun inside(vararg nodeNames: String) {
            for (node in nodeNames) {
                val target = opt(node) ?: continue
                // Content below the fold is legitimately laid out past the viewport.
                if (target.y > heightDp || target.bottom > heightDp + 0.5f) continue
                audit.childInsideParent(target, root)
            }
        }

        fun text(
            name: String,
            content: String,
            style: TextStyle,
            availableWidthDp: Float,
            ellipsized: Boolean = false,
        ) {
            if (!has(name)) return
            audit.textFits(
                name = name,
                text = content,
                style = style,
                measurer = scene.measurer,
                density = scene.density,
                availableWidthDp = availableWidthDp,
                ellipsized = ellipsized,
            )
        }

        private fun fmt(value: Float) = "%.1f".format(value)

        /**
         * The bar absorbs the status inset and the page scrolls under it. The probe sits at the end
         * of the modifier chain, past verticalScroll, so its height is the whole scrollable content
         * rather than the viewport - only the top edge and the width are gated here.
         */
        fun pageBelowTopBar(pageName: String, barName: String) {
            val page = opt(pageName) ?: return
            val bar = opt(barName) ?: return
            println(
                "MEASURE|bar|bottom=${fmt(bar.bottom)}|pageTop=${fmt(page.y)}" +
                    "|pageW=${fmt(page.w)}|pageH=${fmt(page.h)}"
            )
            assertTrue(
                "$pageName starts at ${fmt(page.y)} dp, above the bar bottom " +
                    "${fmt(bar.bottom)} dp",
                page.y + 0.5f >= bar.bottom,
            )
            assertTrue(
                "$pageName is ${fmt(page.w)} dp wide in a $widthDp dp viewport",
                page.w + 0.5f >= widthDp - 0.5f && page.w <= widthDp + 0.5f,
            )
        }
    }

    // --- gates ----------------------------------------------------------------------------

    private fun fieldsGates(creating: Boolean, name: String = NAME): (Cell) -> Unit = { c ->
        c.pageBelowTopBar("templateeditor.page", "templateeditor.topbar")
        c.inside("templateeditor.fields")
        // The four rows are rows of one card, not cards of their own.
        c.nest("templateeditor.name", "templateeditor.fields")
        c.nest("templateeditor.author", "templateeditor.fields")
        c.nest("templateeditor.description", "templateeditor.fields")
        if (creating) {
            // The id field is the one row that only a new template has; its absence is the state
            // the edit screen renders, so both halves are asserted rather than skipped.
            c.nest("templateeditor.id", "templateeditor.fields")
            c.separate("templateeditor.name", "templateeditor.id")
            c.separate("templateeditor.id", "templateeditor.author")
            c.line("templateeditor.id", 16f, 2)
            c.opt("templateeditor.id")?.let { row ->
                println("MEASURE|row|id|x=${row.x}|y=${row.y}|w=${row.w}|h=${row.h}")
            }
        } else {
            assertTrue(
                "templateeditor.id must not exist when editing a saved template",
                !c.has("templateeditor.id"),
            )
        }
        c.separate("templateeditor.name", "templateeditor.author")
        c.separate("templateeditor.author", "templateeditor.description")
        // A 16 sp label with the field under it needs two lines of room in every row.
        c.line("templateeditor.name", 16f, 2)
        c.line("templateeditor.author", 16f, 2)
        c.line("templateeditor.description", 16f, 2)
        c.opt("templateeditor.name")?.let { row ->
            println("MEASURE|row|name|x=${row.x}|y=${row.y}|w=${row.w}|h=${row.h}")
            c.text("templateeditor.name", name, TextStyle(fontSize = 16.sp), row.w)
        }
        c.opt("templateeditor.author")?.let { row ->
            println("MEASURE|row|author|x=${row.x}|y=${row.y}|w=${row.w}|h=${row.h}")
        }
        c.opt("templateeditor.description")?.let { row ->
            println("MEASURE|row|description|x=${row.x}|y=${row.y}|w=${row.w}|h=${row.h}")
        }
        c.opt("templateeditor.fields")?.let { fields ->
            println("MEASURE|fields|y=${fields.y}|w=${fields.w}|h=${fields.h}")
        }
    }

    // --- tests ----------------------------------------------------------------------------

    @Test
    fun creatingAllWidths() {
        val subject = state()
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in WIDTHS) {
                cell(
                    name = "templateeditor_create_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    gates = fieldsGates(creating = true),
                ) { TemplateEditorScreenMaterial(subject, actions) }
            }
        }
    }

    @Test
    fun editingAllWidths() {
        // The saved-template screen drops the id row; the bar keeps its title and the two action
        // buttons, so the page still has to start under it.
        val saved = template()
        val subject = state(current = saved, initial = saved, isCreation = false)
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            for (width in listOf(320, 411, 480)) {
                cell(
                    name = "templateeditor_edit_${skin.value}_$width",
                    widthDp = width,
                    skin = skin,
                    gates = fieldsGates(creating = false),
                ) { TemplateEditorScreenMaterial(subject, actions) }
            }
        }
    }

    @Test
    fun readOnly() {
        // Read-only hides both bar actions, the one state where the top bar carries nothing but
        // the title and the back arrow.
        val saved = template()
        val subject = state(current = saved, initial = saved, readOnly = true, isCreation = false)
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            cell(
                name = "templateeditor_readonly_${skin.value}_411",
                widthDp = 411,
                skin = skin,
                gates = fieldsGates(creating = false),
            ) { TemplateEditorScreenMaterial(subject, actions) }
        }
    }

    @Test
    fun invalidId() {
        // A taken id draws the hint under the field; the row may grow, it must not push the author
        // row out of the card. The hint itself has no probe, so this only gates the row below it.
        val subject = state(idErrorHint = "ID 已被占用")
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            cell(
                name = "templateeditor_badid_${skin.value}_360",
                widthDp = 360,
                skin = skin,
                gates = fieldsGates(creating = true),
            ) { TemplateEditorScreenMaterial(subject, actions) }
        }
    }

    @Test
    fun overlongTextAndScale() {
        val long = template(id = LONG_ID, name = LONG_NAME, author = LONG_AUTHOR)
        val subject = state(current = long, initial = long)
        for (skin in listOf(UiSkin.Classic, UiSkin.Coui)) {
            // 56 characters in a 320 dp field: the single-line field scrolls horizontally, so
            // clipping is the expected outcome rather than a defect.
            cell(
                name = "templateeditor_long_${skin.value}_320",
                widthDp = 320,
                skin = skin,
                gates = { c ->
                    fieldsGates(creating = true, name = LONG_NAME)(c)
                    c.opt("templateeditor.name")?.let { row ->
                        c.text(
                            name = "templateeditor.name",
                            content = LONG_NAME,
                            style = TextStyle(fontSize = 16.sp),
                            availableWidthDp = row.w,
                            ellipsized = true,
                        )
                    }
                },
            ) { TemplateEditorScreenMaterial(subject, actions) }

            // 200 percent text: the rows grow, the card must keep growing with them.
            cell(
                name = "templateeditor_${skin.value}_360_font200",
                widthDp = 360,
                skin = skin,
                fontScale = 2.0f,
                height = 2400,
                gates = fieldsGates(creating = true),
            ) { TemplateEditorScreenMaterial(subject, actions) }

            cell(
                name = "templateeditor_${skin.value}_360_light",
                widthDp = 360,
                skin = skin,
                dark = false,
                gates = fieldsGates(creating = true),
            ) { TemplateEditorScreenMaterial(subject, actions) }
        }
    }
}
