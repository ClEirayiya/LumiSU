package me.weishu.claudsu.ui.navigation3

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import me.weishu.claudsu.ui.screen.flash.FlashIt
import me.weishu.claudsu.ui.screen.modulerepo.RepoModuleArg
import me.weishu.claudsu.ui.screen.scriptrun.ScriptRunArg
import me.weishu.claudsu.ui.util.FlashItSerializer
import me.weishu.claudsu.ui.util.RepoModuleArgSerializer
import me.weishu.claudsu.ui.util.ScriptRunArgSerializer
import me.weishu.claudsu.ui.util.TemplateInfoSerializer
import me.weishu.claudsu.ui.viewmodel.TemplateViewModel
import top.yukonga.miuix.kmp.nav.core.NavKey

/**
 * Type-safe navigation keys for miuix-nav.
 * Each destination is a NavKey (data object/data class) and can be saved/restored in the back stack.
 */
@Serializable
sealed interface Route : NavKey, Parcelable {
    @Parcelize
    @Serializable
    data object Main : Route

    @Parcelize
    @Serializable
    data object Home : Route

    @Parcelize
    @Serializable
    data object SuperUser : Route

    @Parcelize
    @Serializable
    data object Module : Route

    @Parcelize
    @Serializable
    data object Settings : Route

    @Parcelize
    @Serializable
    data object About : Route

    @Parcelize
    @Serializable
    data object Sulog : Route

    /** Dedicated page for the built-in Zygisk engine. */
    @Parcelize
    @Serializable
    data object Zygisk : Route

    /** Keybox import, validation and removal. */
    @Parcelize
    @Serializable
    data object Keybox : Route

    /** SUSFS runtime control: hidden modules, mount prefixes, paths, logging. */
    @Parcelize
    @Serializable
    data object Susfs : Route

    /**
     * One entry point for the kernel-side extensions: SUSFS, AVC spoofing, boot
     * state, app hiding and the debug switches. Every row reads the kernel back,
     * so the page can say "forced by the boot config" instead of guessing.
     */
    @Parcelize
    @Serializable
    data object KernelCenter : Route

    /**
     * The security console: module-load / power / partition writes, one policy
     * table and one audit ring, plus the partition fingerprint baseline.
     */
    @Parcelize
    @Serializable
    data object SecurityCenter : Route

    @Parcelize
    @Serializable
    data object ColorPalette : Route

    @Parcelize
    @Serializable
    data object AppProfileTemplate : Route

    @Parcelize
    @Serializable
    data class TemplateEditor(
        @Serializable(with = TemplateInfoSerializer::class) val template: TemplateViewModel.TemplateInfo,
        val readOnly: Boolean
    ) : Route

    @Parcelize
    @Serializable
    data class AppProfile(val uid: Int) : Route

    @Parcelize
    @Serializable
    data object Install : Route

    @Parcelize
    @Serializable
    data class ModuleRepoDetail(@Serializable(with = RepoModuleArgSerializer::class) val module: RepoModuleArg) : Route

    @Parcelize
    @Serializable
    data object ModuleRepo : Route

    @Parcelize
    @Serializable
    data class Flash(@Serializable(with = FlashItSerializer::class) val flashIt: FlashIt) : Route

    @Parcelize
    @Serializable
    data class ExecuteModuleAction(val moduleId: String, val fromShortcut: Boolean = false) : Route

    @Parcelize
    @Serializable
    data class ScriptRun(@Serializable(with = ScriptRunArgSerializer::class) val arg: ScriptRunArg) : Route
}
