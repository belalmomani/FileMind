package com.filemind.smartmanager.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("filemind_settings")

enum class ThemeMode { LIGHT, DARK, SYSTEM }
enum class ViewMode { LIST, GRID, DETAILS }

class SettingsRepository(private val ctx: Context) {
    private val themeKey = stringPreferencesKey("theme_mode")
    private val rootsKey = stringSetPreferencesKey("saf_roots")
    private val favKey = stringSetPreferencesKey("favorites")
    private val browserViewKey = stringPreferencesKey("browser_view")
    private val browserHiddenKey = booleanPreferencesKey("browser_hidden")
    private val backupKey = booleanPreferencesKey("backup_on_replace")
    private val indexTimeKey = longPreferencesKey("index_time")
    private val reviewKey = intPreferencesKey("review_months")
    private val retentionKey = intPreferencesKey("log_retention_days")
    private val confirmDeleteKey = booleanPreferencesKey("confirm_delete")
    private val crashKey = booleanPreferencesKey("crash_reports")
    private val trashDaysKey = intPreferencesKey("trash_days")
    private val showThumbsKey = booleanPreferencesKey("show_thumbs")
    private val photoMapKey = booleanPreferencesKey("photo_map_enabled")
    private val photoThumbKey = intPreferencesKey("photo_thumb_dp")
    private val photoGridKey = booleanPreferencesKey("photo_grid")
    private val openModeKey = androidx.datastore.preferences.core.stringPreferencesKey("open_mode")
    private val monthStyleKey = androidx.datastore.preferences.core.stringPreferencesKey("month_style")
    private val listSortKey = androidx.datastore.preferences.core.stringPreferencesKey("list_sort")
    private val browserSortKey = androidx.datastore.preferences.core.stringPreferencesKey("browser_sort")
    private val iconSizeKey = intPreferencesKey("icon_size_dp")
    private val adStateKey = androidx.datastore.preferences.core.stringPreferencesKey("ad_state")
    private val storageHistoryKey = androidx.datastore.preferences.core.stringPreferencesKey("storage_history")
    private val gridColsKey = intPreferencesKey("grid_columns")

    val themeMode = ctx.store.data.map { p -> p[themeKey]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM }
    val roots = ctx.store.data.map { it[rootsKey] ?: emptySet() }
    val favorites = ctx.store.data.map { it[favKey] ?: emptySet() }
    val browserView = ctx.store.data.map { p -> p[browserViewKey]?.let { runCatching { ViewMode.valueOf(it) }.getOrNull() } ?: ViewMode.LIST }
    val browserShowHidden = ctx.store.data.map { it[browserHiddenKey] ?: false }
    val backupOnReplace = ctx.store.data.map { it[backupKey] ?: false }
    val indexTime = ctx.store.data.map { p -> p[indexTimeKey]?.takeIf { it > 0 } }
    val reviewMonths = ctx.store.data.map { it[reviewKey] ?: 6 }
    val logRetentionDays = ctx.store.data.map { it[retentionKey] ?: 0 }   // 0 = keep forever
    val confirmDelete = ctx.store.data.map { it[confirmDeleteKey] ?: true }
    val iconSize = ctx.store.data.map { it[iconSizeKey] ?: 40 }          // base icon size (dp): 32 / 40 / 56
    val gridColumns = ctx.store.data.map { it[gridColsKey] ?: 0 }        // 0 = automatic
    val photoThumbDp = ctx.store.data.map { (it[photoThumbKey] ?: 96).coerceIn(56, 2000) }   // size of photo thumbnails chosen with the slider
    val listSort = ctx.store.data.map { it[listSortKey] ?: "DATE_DESC" }          // archives + trash
    val browserSort = ctx.store.data.map { it[browserSortKey] ?: "NAME_ASC" }
    val monthStyle = ctx.store.data.map { it[monthStyleKey] ?: "STANDARD" }
    val openMode = ctx.store.data.map { it[openModeKey] ?: "ASK" }
    val photoGrid = ctx.store.data.map { it[photoGridKey] ?: false }   // photo lists: false = list, true = grid
    val photoMapEnabled = ctx.store.data.map { it[photoMapKey] ?: false }   // opt-in: OFF until the user agrees
    val showThumbs = ctx.store.data.map { it[showThumbsKey] ?: true }
    val trashDays = ctx.store.data.map { it[trashDaysKey] ?: 30 }   // 0 = trash disabled (permanent delete as before)
    val crashReports = ctx.store.data.map { it[crashKey] ?: false }   // opt-in: default OFF

    suspend fun setTheme(m: ThemeMode) { ctx.store.edit { it[themeKey] = m.name } }
    suspend fun addRoot(uri: String) { ctx.store.edit { it[rootsKey] = (it[rootsKey] ?: emptySet()) + uri } }
    suspend fun removeRoot(uri: String) { ctx.store.edit { it[rootsKey] = (it[rootsKey] ?: emptySet()) - uri } }
    suspend fun toggleFavorite(key: String) { ctx.store.edit { val s = it[favKey] ?: emptySet(); it[favKey] = if (key in s) s - key else s + key } }
    suspend fun setBrowserView(m: ViewMode) { ctx.store.edit { it[browserViewKey] = m.name } }
    suspend fun setBrowserShowHidden(v: Boolean) { ctx.store.edit { it[browserHiddenKey] = v } }
    suspend fun setBackupOnReplace(v: Boolean) { ctx.store.edit { it[backupKey] = v } }
    suspend fun setIndexTime(t: Long) { ctx.store.edit { it[indexTimeKey] = t } }
    suspend fun setReviewMonths(m: Int) { ctx.store.edit { it[reviewKey] = m } }
    suspend fun setLogRetention(days: Int) { ctx.store.edit { it[retentionKey] = days } }
    suspend fun setConfirmDelete(v: Boolean) { ctx.store.edit { it[confirmDeleteKey] = v } }
    suspend fun setIconSize(dp: Int) { ctx.store.edit { it[iconSizeKey] = dp } }
    suspend fun setGridColumns(n: Int) { ctx.store.edit { it[gridColsKey] = n } }
    suspend fun setPhotoThumbDp(v: Int) { ctx.store.edit { it[photoThumbKey] = v.coerceIn(56, 2000) } }
    /** Sort order remembered per screen (key = screen name). Empty string = not chosen yet. */
    fun sortFor(key: String) = ctx.store.data.map { it[androidx.datastore.preferences.core.stringPreferencesKey("sort_$key")] ?: "" }
    suspend fun setSortFor(key: String, v: String) { ctx.store.edit { it[androidx.datastore.preferences.core.stringPreferencesKey("sort_$key")] = v } }
    suspend fun setListSort(v: String) { ctx.store.edit { it[listSortKey] = v } }
    suspend fun setBrowserSort(v: String) { ctx.store.edit { it[browserSortKey] = v } }
    suspend fun setMonthStyle(v: String) { ctx.store.edit { it[monthStyleKey] = v } }
    suspend fun setOpenMode(v: String) { ctx.store.edit { it[openModeKey] = v } }
    suspend fun setPhotoGrid(v: Boolean) { ctx.store.edit { it[photoGridKey] = v } }
    suspend fun setPhotoMapEnabled(v: Boolean) { ctx.store.edit { it[photoMapKey] = v } }
    suspend fun setShowThumbs(v: Boolean) { ctx.store.edit { it[showThumbsKey] = v } }
    suspend fun setTrashDays(d: Int) { ctx.store.edit { it[trashDaysKey] = d } }
    val storageHistory = ctx.store.data.map { it[storageHistoryKey] ?: "" }
    suspend fun setStorageHistory(v: String) { ctx.store.edit { it[storageHistoryKey] = v } }
    val adState = ctx.store.data.map { it[adStateKey] ?: "" }
    suspend fun setAdState(v: String) { ctx.store.edit { it[adStateKey] = v } }
    suspend fun setCrashReports(v: Boolean) { ctx.store.edit { it[crashKey] = v } }
    // TODO: per-section view mode, review period (6 months default), log retention days.
}
