package com.libexil.androforge

import android.app.Application
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.provider.AlarmClock
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.libexil.androforge.data.AppItem
import com.libexil.androforge.data.AppKey
import com.libexil.androforge.data.DragSource
import com.libexil.androforge.data.DropTarget
import com.libexil.androforge.data.FolderItem
import com.libexil.androforge.data.HomeItem
import com.libexil.androforge.data.IconRef
import com.libexil.androforge.data.LauncherSettings
import com.libexil.androforge.data.LauncherState
import com.libexil.androforge.data.LayoutOps
import com.libexil.androforge.data.WidgetItem
import com.libexil.androforge.data.moved
import com.libexil.androforge.data.BELOW_DOCK
import com.libexil.androforge.data.resized
import com.libexil.androforge.data.isResizable
import com.libexil.androforge.data.ForgeKind
import com.libexil.androforge.data.ForgeWidgetItem
import com.libexil.androforge.data.defaultLook
import com.libexil.androforge.data.newId
import com.libexil.androforge.update.CheckResult
import com.libexil.androforge.update.UpdateInfo
import com.libexil.androforge.update.UpdateNotifier
import com.libexil.androforge.update.UpdateWorker
import com.libexil.androforge.update.Updater
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

sealed interface MenuTarget {
    data class Home(val item: HomeItem, val inDock: Boolean) : MenuTarget
    data class DrawerApp(val app: AppKey) : MenuTarget
    data class FolderApp(val folderId: String, val app: AppKey) : MenuTarget
    data class Background(val page: Int) : MenuTarget
}

data class MenuRequest(val anchor: Offset, val target: MenuTarget)

sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Available(val info: UpdateInfo) : UpdateUi
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateUi
    data class Installing(val info: UpdateInfo) : UpdateUi
    data class Error(val message: String, val info: UpdateInfo? = null) : UpdateUi
}

sealed interface UiEvent {
    data object OpenDrawer : UiEvent
    data object CloseDrawer : UiEvent
    data class ScrollToPage(val page: Int) : UiEvent
    data class Gesture(val slot: com.libexil.androforge.data.GestureSlot) : UiEvent
    /** An app is opening over the launcher. */
    data object AppLaunched : UiEvent
    /** You came back to the home screen (play the rebuild animation). */
    data class HomeReturn(val rebuild: Boolean) : UiEvent
}

class LauncherViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LauncherApp
    val store = app.store
    val repo = app.apps
    val state = store.state
    val apps = repo.apps

    // ---- overlay / dialog state
    var menu by mutableStateOf<MenuRequest?>(null)
    var openFolderId by mutableStateOf<String?>(null)
    var settingsOpen by mutableStateOf(false)
    var settingsPage by mutableStateOf<com.libexil.androforge.ui.SettingsPage?>(null)
    var widgetPickerPage by mutableStateOf<Int?>(null)
    var editApp by mutableStateOf<AppKey?>(null)
    var iconPickerFor by mutableStateOf<AppKey?>(null)
    var renameFolderId by mutableStateOf<String?>(null)
    var resizeWidgetId by mutableStateOf<String?>(null)
    var movingWidgetId by mutableStateOf<String?>(null)
    var hiddenAppsOpen by mutableStateOf(false)
    var editForgeId by mutableStateOf<String?>(null)
    var paletteBrowserOpen by mutableStateOf(false)
    /** The palette studio, when open. */
    var studio by mutableStateOf<com.libexil.androforge.ui.StudioRequest?>(null)
    private var studioFromSettings = false

    fun openStudio(start: com.libexil.androforge.data.ForgePalette, editing: String?) {
        studioFromSettings = settingsOpen
        settingsOpen = false // so your real home screen is the preview
        studio = com.libexil.androforge.ui.StudioRequest(start, editing)
    }

    fun closeStudio() {
        studio = null
        com.libexil.androforge.data.Palettes.previewOverride.value = null
        if (studioFromSettings) settingsOpen = true
        studioFromSettings = false
    }

    /** Saves a palette from the studio (replacing [editing] if given) and switches to it. */
    fun savePalette(p: com.libexil.androforge.data.ForgePalette, editing: String?) {
        updateSettings { s ->
            val others = s.customPalettes.filter { it.name != editing }
            val name = uniqueName(p.name, others.map { it.name })
            val saved = p.copy(name = name)
            val list = if (editing != null && s.customPalettes.any { it.name == editing }) {
                s.customPalettes.map { if (it.name == editing) saved else it }
            } else {
                s.customPalettes + saved
            }
            s.copy(
                customPalettes = list,
                customPaletteName = name,
                paletteSource = com.libexil.androforge.data.PaletteSource.CUSTOM,
                themeMode = com.libexil.androforge.data.ThemeMode.PALETTE,
            )
        }
        toast("Saved \u201c${p.name}\u201d")
        closeStudio()
    }
    var privateOpen by mutableStateOf(false)
    var gistDialogOpen by mutableStateOf(false)
    var whatsNew by mutableStateOf<String?>(null)
    var crashLog by mutableStateOf<String?>(null)
    /** The activity, while it exists (permissions, fingerprint prompt, pickers). */
    var host: LauncherHost? = null

    /** Opens hidden apps, asking for a fingerprint first if that's turned on. */
    fun unlockPrivate(onOk: () -> Unit) {
        if (!state.value.settings.privateLock) {
            onOk()
            return
        }
        val h = host
        if (h == null) {
            toast("Couldn't show the fingerprint prompt")
            return
        }
        h.authenticate("Unlock private apps", onOk)
    }
    var searchFocusTick by mutableIntStateOf(0)
    var currentPage by mutableIntStateOf(0)

    /** Cell size in px, published by the home grid (needed to size new widgets). */
    var cellWidthPx = 1
    var cellHeightPx by mutableIntStateOf(1)

    // ---- multi-select in the drawer
    var selecting by mutableStateOf(false)
    var selected by mutableStateOf<List<AppKey>>(emptyList())
    var newFolderDialog by mutableStateOf(false)
    /** Folder whose app picker is open ("" = picking apps for a brand-new folder). */
    var folderPickerFor by mutableStateOf<String?>(null)
    var folderPickerPage = 0

    fun startSelecting(first: AppKey?) {
        selecting = true
        selected = listOfNotNull(first)
    }

    fun toggleSelected(key: AppKey) {
        selected = if (key in selected) selected - key else selected + key
    }

    fun stopSelecting() {
        selecting = false
        selected = emptyList()
    }

    /** Puts [apps] in a new folder on the current page (one app = just the app). */
    fun createFolder(name: String, apps: List<AppKey>, page: Int = currentPage) {
        val list = apps.distinct()
        if (list.isEmpty()) return
        val item: HomeItem = if (list.size == 1) {
            AppItem(newId(), app = list[0])
        } else {
            FolderItem(newId(), name = name.ifBlank { "Folder" }, apps = list)
        }
        store.update { LayoutOps.addToHome(it, item, page) }
        if (page != currentPage) emit(UiEvent.ScrollToPage(page))
        toast(if (list.size == 1) "Added to home screen" else "Folder \u201c${name.ifBlank { "Folder" }}\u201d created with ${list.size} apps")
    }

    fun addSelectedToHome() {
        selected.forEach { k -> store.update { LayoutOps.addToHome(it, AppItem(newId(), app = k), currentPage) } }
        toast("Added ${selected.size} apps to home")
        stopSelecting()
        emit(UiEvent.CloseDrawer)
    }

    fun hideSelected() {
        val ids = selected.map { it.id }
        store.update { it.copy(hidden = it.hidden + ids) }
        stopSelecting()
    }

    /** Replace a folder's apps (from the multi-select picker). */
    fun setFolderApps(folderId: String, apps: List<AppKey>) = store.update { s ->
        fun fix(list: List<HomeItem>) = list.mapNotNull { item ->
            if (item.id != folderId || item !is FolderItem) return@mapNotNull item
            val keep = item.apps.filter { it in apps }
            val merged = keep + apps.filter { it !in keep }
            when {
                merged.isEmpty() -> null
                merged.size == 1 -> AppItem(item.id, item.page, item.x, item.y, merged[0])
                else -> item.copy(apps = merged)
            }
        }
        s.copy(items = fix(s.items), dock = fix(s.dock).mapIndexed { i, it -> it.moved(-1, i, 0) })
    }

    fun moveBelowDock(id: String) {
        val s = state.value
        val item = s.items.firstOrNull { it.id == id } ?: return
        val cols = s.settings.columns
        val rows = s.settings.belowDockRows
        if (rows <= 0) {
            toast("Turn on \u201cWidgets under the dock\u201d in settings first")
            return
        }
        val sx = item.spanX.coerceAtMost(cols)
        val sy = item.spanY.coerceAtMost(rows)
        for (y in 0..(rows - sy)) for (x in 0..(cols - sx)) {
            if (LayoutOps.fits(s, BELOW_DOCK, x, y, sx, sy, cols, rows, ignoreId = id)) {
                store.update { st -> st.copy(items = st.items.map { if (it.id == id) it.resized(sx, sy).moved(BELOW_DOCK, x, y) else it }) }
                return
            }
        }
        toast("No room under the dock")
    }

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events

    fun emit(e: UiEvent) {
        _events.tryEmit(e)
    }

    fun toast(msg: String) = Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()

    init {
        val s0 = state.value
        if (s0.lastSeenVersion < Updater.currentVersionCode) {
            // Only people who were already using AndroForge get "What's new".
            if (s0.initialized && s0.lastSeenVersion != 0 || s0.initialized && s0.lastUpdateCheck > 0) {
                whatsNew = runCatching {
                    app.resources.openRawResource(R.raw.whats_new).bufferedReader().readText()
                }.getOrNull()
            }
            store.update { it.copy(lastSeenVersion = Updater.currentVersionCode) }
        }
        crashLog = CrashReporter.pending(app)
        if (s0.fixesApplied < 1) {
            // The bar visualizer was on by default and doubled up with Samsung's own media chip.
            store.update { st -> st.copy(fixesApplied = 1, settings = st.settings.copy(barViz = com.libexil.androforge.data.BarViz.OFF)) }
        }
        if (s0.fixesApplied < 2) {
            // With AndroForge's own bar, Samsung's clock/battery shouldn't show through it.
            val hide = s0.settings.barMode == com.libexil.androforge.data.BarMode.ISLAND_BAR && com.libexil.androforge.live.SystemOverride.canWrite(app)
            store.update { st -> st.copy(fixesApplied = 2, settings = if (hide) st.settings.copy(hideSystemIcons = true) else st.settings) }
            if (hide) com.libexil.androforge.live.SystemOverride.apply(app, state.value.settings)
        }
        viewModelScope.launch {
            repo.loaded.first { it }
            if (!state.value.initialized) seedDefaults()
        }
    }

    // ---------------------------------------------------------------- GitHub backup

    var gistBusy by mutableStateOf(false)
        private set

    fun gistBackup(silent: Boolean = false) {
        if (gistBusy) return
        gistBusy = true
        viewModelScope.launch {
            val r = com.libexil.androforge.data.GistBackup.backup(app, store.exportJson())
            gistBusy = false
            when (r) {
                is com.libexil.androforge.data.GistBackup.Result.Ok -> {
                    store.update { it.copy(lastGistBackup = System.currentTimeMillis()) }
                    if (!silent) toast(r.message)
                }
                is com.libexil.androforge.data.GistBackup.Result.Failed -> if (!silent) toast(r.message)
            }
        }
    }

    fun gistRestore() {
        if (gistBusy) return
        gistBusy = true
        viewModelScope.launch {
            val (text, error) = com.libexil.androforge.data.GistBackup.fetch(app)
            gistBusy = false
            if (text == null) {
                toast(error ?: "Restore failed")
                return@launch
            }
            if (store.importJson(text)) {
                repo.invalidateIcons()
                toast("Restored from GitHub (widgets from other apps need re-adding)")
                gistDialogOpen = false
            } else {
                toast("That backup couldn't be read")
            }
        }
    }

    /** Once a day, when the launcher goes to the background. */
    fun maybeAutoBackup() {
        val s = state.value
        if (!s.settings.autoGistBackup || com.libexil.androforge.data.GistBackup.token(app) == null) return
        if (System.currentTimeMillis() - s.lastGistBackup < 20 * 60 * 60 * 1000L) return
        gistBackup(silent = true)
    }

    /** First run: fill the dock with the default phone/messages/browser/camera apps. */
    private fun seedDefaults() {
        val pm = app.packageManager
        val intents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY),
        )
        val dockApps = intents.mapNotNull { intent ->
            @Suppress("DEPRECATION")
            val pkg = pm.resolveActivity(intent, 0)?.activityInfo?.packageName
            pkg?.takeIf { it != "android" }?.let { repo.findByPackage(it)?.key }
        }.distinct().take(5)
        val homeApps = listOf(
            Intent(AlarmClock.ACTION_SHOW_ALARMS),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MAPS),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC),
            Intent(android.provider.Settings.ACTION_SETTINGS),
        ).mapNotNull { intent ->
            @Suppress("DEPRECATION")
            val pkg = pm.resolveActivity(intent, 0)?.activityInfo?.packageName
            pkg?.takeIf { it != "android" }?.let { repo.findByPackage(it)?.key }
        }.distinct().filter { it !in dockApps }
        store.update { s ->
            var next = s.copy(
                dock = dockApps.mapIndexed { i, k -> AppItem(newId(), -1, i, 0, k) },
                initialized = true,
            )
            val rows = next.settings.rows
            homeApps.forEachIndexed { i, k ->
                next = next.copy(items = next.items + AppItem(newId(), 0, i % next.settings.columns, rows - 1, k))
            }
            next
        }
    }

    // ---------------------------------------------------------------- apps

    /** Where the last app was launched from (its icon), for the "landing" effect on return. */
    var lastLaunchRect: android.graphics.Rect? = null

    fun launch(key: AppKey, bounds: android.graphics.Rect? = null) {
        lastLaunchRect = bounds?.let { android.graphics.Rect(it) }
        val opts = runCatching { host?.launchOptions(bounds) }.getOrNull()
        if (repo.launch(key, bounds, opts)) emit(UiEvent.AppLaunched)
    }

    fun addToHome(key: AppKey) {
        store.update { LayoutOps.addToHome(it, AppItem(newId(), app = key), currentPage) }
        toast("Added to home screen")
    }

    fun addToDock(key: AppKey) {
        val s = state.value
        if (s.dock.size >= s.settings.dockMaxIcons) {
            toast("The dock is full")
            return
        }
        store.update { it.copy(dock = it.dock + AppItem(newId(), -1, it.dock.size, 0, key)) }
    }

    fun setHidden(key: AppKey, hidden: Boolean) =
        store.update { it.copy(hidden = if (hidden) it.hidden + key.id else it.hidden - key.id) }

    fun setLabel(key: AppKey, label: String?) = store.update {
        it.copy(labels = if (label.isNullOrBlank()) it.labels - key.id else it.labels + (key.id to label.trim()))
    }

    fun setIcon(key: AppKey, ref: IconRef?) = store.update {
        it.copy(icons = if (ref == null) it.icons - key.id else it.icons + (key.id to ref))
    }

    // ---------------------------------------------------------------- items

    fun removeItem(id: String, host: LauncherHost?) {
        val s = state.value
        (s.items.firstOrNull { it.id == id } as? WidgetItem)?.let { host?.deleteWidget(it.widgetId) }
        store.update { st -> st.copy(items = st.items.filterNot { it.id == id }, dock = st.dock.filterNot { it.id == id }.mapIndexed { i, it -> it.moved(-1, i, 0) }) }
    }

    fun renameFolder(id: String, name: String) = store.update { s ->
        fun f(list: List<HomeItem>) = list.map { if (it.id == id && it is FolderItem) it.copy(name = name.ifBlank { "Folder" }) else it }
        s.copy(items = f(s.items), dock = f(s.dock))
    }

    fun setFolderColor(id: String, color: Long?) = store.update { s ->
        fun f(list: List<HomeItem>) = list.map { if (it.id == id && it is FolderItem) it.copy(color = color) else it }
        s.copy(items = f(s.items), dock = f(s.dock))
    }

    /** Moves [key] to position [index] inside its folder. */
    fun reorderFolder(folderId: String, key: AppKey, index: Int) = store.update { s ->
        fun fix(list: List<HomeItem>) = list.map { item ->
            if (item.id != folderId || item !is FolderItem || key !in item.apps) return@map item
            val rest = item.apps - key
            item.copy(apps = rest.toMutableList().apply { add(index.coerceIn(0, rest.size), key) })
        }
        s.copy(items = fix(s.items), dock = fix(s.dock))
    }

    fun removeFromFolder(folderId: String, key: AppKey) =
        store.update { LayoutOps.removeSource(it, DragSource.Folder(folderId, key)) }

    fun addPage() = store.update { it.copy(pageCount = (it.pageCount + 1).coerceAtMost(12)) }

    fun removePage(page: Int, host: LauncherHost?) {
        state.value.items.filter { it.page == page && it is WidgetItem }
            .forEach { host?.deleteWidget((it as WidgetItem).widgetId) }
        store.update { LayoutOps.removePage(it, page) }
    }

    fun updateSettings(transform: (LauncherSettings) -> LauncherSettings) {
        val before = state.value.settings
        store.update { s ->
            val next = s.copy(settings = transform(s.settings))
            if (next.settings.columns != s.settings.columns || next.settings.rows != s.settings.rows ||
                next.settings.belowDockRows != s.settings.belowDockRows
            ) {
                LayoutOps.reflow(next)
            } else {
                next
            }
        }
        val after = state.value.settings
        if (before.iconPack != after.iconPack || before.iconShape != after.iconShape) repo.invalidateIcons()
        if (before.autoCheckUpdates != after.autoCheckUpdates) UpdateWorker.schedule(app, after.autoCheckUpdates)
        if (before.hideSystemPopups != after.hideSystemPopups || before.hideSystemIcons != after.hideSystemIcons) {
            com.libexil.androforge.live.SystemOverride.apply(app, after)
        }
    }

    // ---------------------------------------------------------------- drag & drop

    fun finishDrag(drag: com.libexil.androforge.ui.DragState, host: LauncherHost?) {
        val src = drag.source
        if (src == null || !drag.moved) {
            drag.clear()
            return
        }
        val target = drag.target()
        val payload = drag.item
        menu = null
        val appKey = (payload as? AppItem)?.app
        when (target) {
            DropTarget.Info -> appKey?.let(repo::openAppInfo)
            DropTarget.Uninstall -> appKey?.let(repo::uninstall)
            DropTarget.Remove -> {
                if (payload is FolderItem || src is DragSource.Folder || src is DragSource.Home || src is DragSource.Dock) {
                    if (src is DragSource.Home || src is DragSource.Dock) {
                        (state.value.items.firstOrNull { it.id == payload?.id } as? WidgetItem)?.let { host?.deleteWidget(it.widgetId) }
                    }
                    store.update { LayoutOps.removeSource(it, src) }
                }
            }
            else -> {
                if (target is DropTarget.HomeCell && target.page >= state.value.pageCount) addPage()
                var message: String? = null
                store.update { s ->
                    val r = LayoutOps.drop(s, src, target)
                    message = r.message
                    r.state
                }
                message?.let(::toast)
            }
        }
        if (src is DragSource.Drawer) emit(UiEvent.CloseDrawer)
        if (src is DragSource.Folder) {
            // Close the folder if it dissolved, otherwise keep it hidden after dragging out.
            openFolderId = null
        }
        drag.clear()
    }

    // ---------------------------------------------------------------- AndroForge widgets

    fun addForgeWidget(kind: ForgeKind, page: Int) {
        val s = state.value
        val item = ForgeWidgetItem(
            id = newId(),
            spanX = kind.w.coerceAtMost(s.settings.columns),
            spanY = kind.h.coerceAtMost(s.settings.rows),
            kind = kind,
            look = defaultLook(kind),
        )
        store.update { LayoutOps.addToHome(it, item, page) }
        if (page != currentPage) emit(UiEvent.ScrollToPage(page))
    }

    fun updateForge(id: String, transform: (ForgeWidgetItem) -> ForgeWidgetItem) = store.update { s ->
        s.copy(items = s.items.map { if (it.id == id && it is ForgeWidgetItem) transform(it) else it })
    }

    // ---------------------------------------------------------------- palette

    fun addCustomPalette(p: com.libexil.androforge.data.ForgePalette) {
        updateSettings { s ->
            val name = uniqueName(p.name, s.customPalettes.map { it.name })
            s.copy(
                customPalettes = s.customPalettes + p.copy(name = name),
                customPaletteName = name,
                paletteSource = com.libexil.androforge.data.PaletteSource.CUSTOM,
            )
        }
    }

    /** One tap: theme everything (palette, accent, dock, island, bar) from the current wallpaper. */
    private var pendingWallpaperMatch: Boolean? = null

    /** Called when the launcher comes back to the front: finishes a match that was waiting on access. */
    fun resumeWallpaperMatch() {
        val save = pendingWallpaperMatch ?: return
        pendingWallpaperMatch = null
        com.libexil.androforge.data.Palettes.clearWallpaperCache()
        if (com.libexil.androforge.data.Palettes.canReadWallpaper(app)) matchWallpaper(save)
        else toast("Still can't read the wallpaper \u2014 turn on \u201cAllow access to manage all files\u201d for AndroForge")
    }

    fun matchWallpaper(saveCopy: Boolean = false) {
        com.libexil.androforge.data.Palettes.clearWallpaperCache()
        if (!com.libexil.androforge.data.Palettes.canReadWallpaper(app) && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
            !android.os.Environment.isExternalStorageManager()
        ) {
            // Android only hands out the wallpaper image to apps with file access.
            try {
                app.startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:" + app.packageName),
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                pendingWallpaperMatch = saveCopy
                toast("Turn on \u201cAllow access\u201d so AndroForge can read your wallpaper, then come back")
                return
            } catch (_: Exception) {
                // No such screen on this phone: fall through to what Android shares.
            }
        }
        val p = com.libexil.androforge.data.Palettes.fromWallpaper(app, allowSystemPalette = false)
        if (p == null) {
            // Can't read it at all: let you pick the wallpaper image instead (same result).
            toast("Your phone won't share the wallpaper \u2014 pick your wallpaper image and it'll match that")
            host?.pickPaletteImage()
            return
        }
        // Even if the theme already follows the wallpaper, recolor everything now.
        com.libexil.androforge.data.Palettes.wallpaperTick.value = com.libexil.androforge.data.Palettes.wallpaperTick.value + 1
        updateSettings {
            it.copy(
                paletteSource = com.libexil.androforge.data.PaletteSource.WALLPAPER,
                themeMode = com.libexil.androforge.data.ThemeMode.PALETTE,
                dockAdaptiveColor = true,
                labelColor = 0xFFFFFFFF,
                islandColor = if (it.islandColor == com.libexil.androforge.data.IslandColor.BLACK) it.islandColor else com.libexil.androforge.data.IslandColor.PALETTE,
                barText = com.libexil.androforge.data.ColorRole.FOREGROUND,
            )
        }
        if (saveCopy) {
            val stamp = java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(java.util.Date())
            addCustomPalette(p.copy(name = "Wallpaper $stamp"))
            toast("Saved your wallpaper's colors as a theme")
        } else {
            toast("Matched to your wallpaper")
        }
    }

    fun deleteCustomPalette(name: String) = updateSettings { s ->
        val left = s.customPalettes.filterNot { it.name == name }
        s.copy(
            customPalettes = left,
            customPaletteName = if (s.customPaletteName == name) left.firstOrNull()?.name else s.customPaletteName,
            paletteSource = if (left.isEmpty() && s.paletteSource == com.libexil.androforge.data.PaletteSource.CUSTOM) {
                com.libexil.androforge.data.PaletteSource.WALLPAPER
            } else {
                s.paletteSource
            },
        )
    }

    private fun uniqueName(base: String, taken: List<String>): String {
        if (base !in taken) return base
        var i = 2
        while ("$base $i" in taken) i++
        return "$base $i"
    }

    // ---------------------------------------------------------------- widgets

    fun placeWidget(widgetId: Int, info: AppWidgetProviderInfo, page: Int) {
        val s = state.value
        val cols = s.settings.columns
        val rows = s.settings.rows
        val density = app.resources.displayMetrics.density
        // minWidth/minHeight are px; add a little padding allowance per cell.
        val cw = (cellWidthPx - 8 * density).coerceAtLeast(1f)
        val ch = (cellHeightPx - 8 * density).coerceAtLeast(1f)
        val spanX = Math.ceil(info.minWidth / cw.toDouble()).toInt().coerceIn(1, cols)
        val spanY = Math.ceil(info.minHeight / ch.toDouble()).toInt().coerceIn(1, rows)
        val item = WidgetItem(
            id = newId(), spanX = spanX, spanY = spanY, widgetId = widgetId,
            provider = info.provider.flattenToString(),
        )
        store.update { LayoutOps.addToHome(it, item, page) }
    }

    fun resizeWidget(id: String, spanX: Int, spanY: Int): Boolean {
        val s = state.value
        val w = s.items.firstOrNull { it.id == id }?.takeIf { it.isResizable } ?: return false
        if (!LayoutOps.fits(s, w.page, w.x, w.y, spanX, spanY, s.settings.columns, LayoutOps.rowsFor(s, w.page), ignoreId = id)) {
            toast("Not enough room - move things out of the way first")
            return false
        }
        store.update { st -> st.copy(items = st.items.map { if (it.id == id) it.resized(spanX, spanY) else it }) }
        return true
    }

    fun moveWidgetTo(page: Int, x: Int, y: Int) {
        val id = movingWidgetId ?: return
        val s = state.value
        val w = s.items.firstOrNull { it.id == id }?.takeIf { it.isResizable } ?: return
        if (!LayoutOps.fits(s, page, x, y, w.spanX, w.spanY, s.settings.columns, LayoutOps.rowsFor(s, page), ignoreId = id)) {
            toast("It doesn't fit there")
            return
        }
        store.update { st -> st.copy(items = st.items.map { if (it.id == id) it.moved(page, x, y) else it }) }
        movingWidgetId = null
    }

    // ---------------------------------------------------------------- back / home

    /** Returns true if something was closed. */
    fun closeTopOverlay(): Boolean {
        when {
            studio != null -> closeStudio()
            menu != null -> menu = null
            newFolderDialog -> newFolderDialog = false
            folderPickerFor != null -> folderPickerFor = null
            selecting -> stopSelecting()
            editForgeId != null -> editForgeId = null
            paletteBrowserOpen -> paletteBrowserOpen = false
            privateOpen -> privateOpen = false
            gistDialogOpen -> gistDialogOpen = false
            whatsNew != null -> whatsNew = null
            iconPickerFor != null -> iconPickerFor = null
            editApp != null -> editApp = null
            renameFolderId != null -> renameFolderId = null
            resizeWidgetId != null -> resizeWidgetId = null
            movingWidgetId != null -> movingWidgetId = null
            hiddenAppsOpen -> hiddenAppsOpen = false
            widgetPickerPage != null -> widgetPickerPage = null
            settingsOpen && settingsPage != null -> settingsPage = null
            settingsOpen -> settingsOpen = false
            openFolderId != null -> openFolderId = null
            else -> return false
        }
        return true
    }

    fun closeEverything() {
        while (closeTopOverlay()) Unit
        emit(UiEvent.CloseDrawer)
    }

    // ---------------------------------------------------------------- updates

    var update by mutableStateOf<UpdateUi>(UpdateUi.Idle)
        private set
    var showUpdateDialog by mutableStateOf(false)
    private var updateJob: Job? = null

    fun checkForUpdates(manual: Boolean) {
        if (update is UpdateUi.Checking || update is UpdateUi.Downloading) return
        updateJob = viewModelScope.launch {
            update = UpdateUi.Checking
            val result = Updater.check()
            store.update { it.copy(lastUpdateCheck = System.currentTimeMillis()) }
            update = when (result) {
                is CheckResult.Available -> {
                    if (manual || result.info.versionCode != state.value.skippedVersion) showUpdateDialog = true
                    UpdateUi.Available(result.info)
                }
                CheckResult.UpToDate -> UpdateUi.UpToDate
                is CheckResult.Failed -> {
                    if (manual) toast("Update check failed: ${result.message}")
                    UpdateUi.Error(result.message)
                }
            }
        }
    }

    fun maybeAutoCheck() {
        val s = state.value
        if (!s.settings.autoCheckUpdates) return
        if (System.currentTimeMillis() - s.lastUpdateCheck < 3 * 60 * 60 * 1000L) return
        checkForUpdates(manual = false)
    }

    fun skipUpdate(info: UpdateInfo) {
        store.update { it.copy(skippedVersion = info.versionCode) }
        showUpdateDialog = false
    }

    fun installUpdate(info: UpdateInfo) {
        if (!Updater.canInstall(app)) {
            toast("Allow AndroForge to install updates, then tap Update again")
            Updater.openInstallPermissionSettings(app)
            return
        }
        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            try {
                update = UpdateUi.Downloading(info, 0f)
                val apk = Updater.download(app, info) { p -> update = UpdateUi.Downloading(info, p) }
                update = UpdateUi.Installing(info)
                UpdateNotifier.cancel(app)
                store.flush()
                Updater.install(app, apk)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                update = UpdateUi.Error(e.message ?: "Update failed", info)
            }
        }
    }
}

/** Things only the Activity can do (widget binding, activity results). */
interface LauncherHost {
    fun widgetView(item: WidgetItem): android.view.View?
    fun pickWidget(info: AppWidgetProviderInfo, page: Int)
    fun deleteWidget(widgetId: Int)
    fun pickWallpaper()
    fun requestDefaultLauncher()
    fun isDefaultLauncher(): Boolean
    fun exportLayout()
    fun importLayout()
    fun requestPermission(permission: String)
    fun openNotificationAccess()
    fun openAccessibility()
    fun importPalette()
    fun exportPalette(palette: com.libexil.androforge.data.ForgePalette)
    fun pickPaletteImage()
    fun pickIconPhoto(key: AppKey)
    fun pickWidgetPhoto(itemId: String)
    /** ActivityOptions for opening an app with the chosen animation (from [bounds] = the icon). */
    fun launchOptions(bounds: android.graphics.Rect?): android.os.Bundle?
    fun authenticate(title: String, onSuccess: () -> Unit)
}
