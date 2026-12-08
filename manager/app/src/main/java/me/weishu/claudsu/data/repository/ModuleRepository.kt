package me.weishu.claudsu.data.repository

import me.weishu.claudsu.data.model.Module
import me.weishu.claudsu.data.model.ModuleUpdateInfo

interface ModuleRepository {
    suspend fun getModules(): Result<List<Module>>
    suspend fun checkUpdate(module: Module): Result<ModuleUpdateInfo>
}
