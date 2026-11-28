package com.filemind.smartmanager.data

import android.content.Context
import com.filemind.smartmanager.core.VaultStore
import java.io.File

object VaultManager {
    @Volatile private var store: VaultStore? = null
    fun get(ctx: Context): VaultStore = store ?: synchronized(this) {
        store ?: VaultStore(File(ctx.applicationContext.filesDir, "vault"), VaultKeys.dataKey(ctx.applicationContext)).also { store = it }
    }
}
