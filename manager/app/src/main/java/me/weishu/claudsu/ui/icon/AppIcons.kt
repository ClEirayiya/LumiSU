package me.weishu.claudsu.ui.icon

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import me.weishu.claudsu.R

/**
 * The launcher icon, chosen by the owner.
 *
 * Android resolves an app's icon from its component, and a component's icon cannot be
 * changed at runtime — `PackageManager` has no such call. So every icon in the set is its
 * own `<activity-alias>` pointing at the same `MainActivity`, and switching means enabling
 * one alias and disabling the other fourteen. That is why the manifest carries fifteen
 * aliases and why `MainActivity` itself has no `LAUNCHER` filter: two enabled entries would
 * put two icons on the home screen.
 *
 * The enable call happens before the disable calls, so a process that dies halfway through
 * leaves two icons rather than none. An app with no launcher entry cannot be opened again.
 */
object AppIcons {

    const val DEFAULT = "icon_variant_00"

    /**
     * id, preview drawable, label, paper colour. The order is the order on screen; 00 is the main icon
     * (the one with the cat on her head) and the rest are alternatives from the same set.
     */
    val entries: List<Entry> = listOf(
        Entry("icon_variant_00", R.drawable.icon_variant_00, R.string.icon_variant_00, R.color.icon_bg_00),
        Entry("icon_variant_01", R.drawable.icon_variant_01, R.string.icon_variant_01, R.color.icon_bg_01),
        Entry("icon_variant_02", R.drawable.icon_variant_02, R.string.icon_variant_02, R.color.icon_bg_02),
        Entry("icon_variant_03", R.drawable.icon_variant_03, R.string.icon_variant_03, R.color.icon_bg_03),
        Entry("icon_variant_04", R.drawable.icon_variant_04, R.string.icon_variant_04, R.color.icon_bg_04),
        Entry("icon_variant_05", R.drawable.icon_variant_05, R.string.icon_variant_05, R.color.icon_bg_05),
        Entry("icon_variant_06", R.drawable.icon_variant_06, R.string.icon_variant_06, R.color.icon_bg_06),
        Entry("icon_variant_07", R.drawable.icon_variant_07, R.string.icon_variant_07, R.color.icon_bg_07),
        Entry("icon_variant_08", R.drawable.icon_variant_08, R.string.icon_variant_08, R.color.icon_bg_08),
        Entry("icon_variant_09", R.drawable.icon_variant_09, R.string.icon_variant_09, R.color.icon_bg_09),
        Entry("icon_variant_10", R.drawable.icon_variant_10, R.string.icon_variant_10, R.color.icon_bg_10),
        Entry("icon_variant_11", R.drawable.icon_variant_11, R.string.icon_variant_11, R.color.icon_bg_11),
        Entry("icon_variant_12", R.drawable.icon_variant_12, R.string.icon_variant_12, R.color.icon_bg_12),
        Entry("icon_variant_13", R.drawable.icon_variant_13, R.string.icon_variant_13, R.color.icon_bg_13),
        Entry("icon_variant_14", R.drawable.icon_variant_14, R.string.icon_variant_14, R.color.icon_bg_14),
    )

    data class Entry(val id: String, val preview: Int, val label: Int, val background: Int)

    val all: List<String> = entries.map { it.id }

    fun entryOf(id: String): Entry = entries.firstOrNull { it.id == id } ?: entries.first()

    fun apply(context: Context, id: String) {
        val chosen = if (id in all) id else DEFAULT
        val pm = context.packageManager
        setEnabled(pm, context, chosen, true)
        all.forEach { if (it != chosen) setEnabled(pm, context, it, false) }
    }

    /**
     * What the manifest should be showing right now. `getComponentEnabledSetting` reports
     * `DEFAULT` when nobody has touched the alias, which for alias 00 means enabled.
     */
    fun current(context: Context, stored: String): String {
        val pm = context.packageManager
        val enabled = all.filter { id ->
            val state = runCatching {
                pm.getComponentEnabledSetting(component(context, id))
            }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && id == DEFAULT)
        }
        return enabled.firstOrNull { it == stored } ?: enabled.firstOrNull() ?: stored
    }

    private fun setEnabled(pm: PackageManager, context: Context, id: String, on: Boolean) {
        val state = if (on) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            pm.setComponentEnabledSetting(component(context, id), state, PackageManager.DONT_KILL_APP)
        }
    }

    private fun component(context: Context, id: String) =
        ComponentName(context.packageName, context.packageName + ".IconVariant" + id.takeLast(2))
}
