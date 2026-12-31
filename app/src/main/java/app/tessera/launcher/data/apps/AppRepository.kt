package app.tessera.launcher.data.apps

import app.tessera.logic.util.LabelOrder
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import app.tessera.launcher.data.db.TesseraDatabase
import app.tessera.launcher.data.db.NewAppEntity
import app.tessera.launcher.data.db.TabMembershipEntity
import app.tessera.logic.tabs.RememberedMembers
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Stable identity of a launchable activity for one user profile. */
data class AppKey(val componentKey: String, val userSerial: Long) {
    val component: ComponentName get() = ComponentName.unflattenFromString(componentKey)!!
    val packageName: String get() = component.packageName
    override fun toString() = "$componentKey#$userSerial"

    companion object {
        fun parse(s: String): AppKey? {
            val i = s.lastIndexOf('#')
            if (i < 0) return null
            return AppKey(s.substring(0, i), s.substring(i + 1).toLongOrNull() ?: return null)
        }
    }
}

/** A launchable app as seen by LauncherApps (before user overrides). */
data class AppInfo(
    val key: AppKey,
    val label: String,
    val user: UserHandle,
    /** [ApplicationInfo.category] (e.g. CATEGORY_GAME), -1 if undefined. */
    val category: Int,
    val firstInstallTime: Long,
    val isWorkProfile: Boolean,
    val activityInfo: LauncherActivityInfo,
) {
    val packageName: String get() = key.packageName
    val component: ComponentName get() = activityInfo.componentName
    /**
     * Changes with every install of the app, also a reinstall with the same version code (the APK's
     * folder is new each time), so caches of its icon can tell an updated icon from the old one.
     */
    val installStamp: String get() = Integer.toHexString(activityInfo.applicationInfo.sourceDir.orEmpty().hashCode())
}

sealed interface AppEvent {
    data class Added(val packageName: String, val user: UserHandle) : AppEvent
    data class Removed(val packageName: String, val user: UserHandle) : AppEvent
    data class Changed(val packageName: String, val user: UserHandle) : AppEvent
}

/**
 * All launchable apps across profiles, kept up to date via [LauncherApps.Callback].
 * Newly installed apps get a "new/uncategorized" marker ([NewAppEntity]).
 */
class AppRepository(
    private val context: Context,
    private val db: TesseraDatabase,
    private val scope: CoroutineScope,
) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)

    private val _apps = MutableStateFlow<List<AppInfo>>(emptyList())
    val apps: StateFlow<List<AppInfo>> = _apps.asStateFlow()

    private val _events = MutableSharedFlow<AppEvent>(extraBufferCapacity = 32)
    /** Install / remove / update events (e.g. for the categorization flow). */
    val events: SharedFlow<AppEvent> = _events.asSharedFlow()

    /** Apps currently carrying the "new" dot (kept live for synchronous menu checks). */
    private val _newKeys = MutableStateFlow<Set<AppKey>>(emptySet())
    val newKeys: StateFlow<Set<AppKey>> = _newKeys.asStateFlow()

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageAdded(packageName: String, user: UserHandle) {
            reload()
            scope.launch(Dispatchers.IO) {
                val serial = serialOf(user)
                val activities = launcherApps.getActivityList(packageName, user).map { it.componentName.flattenToString() }
                restoreTabs(packageName, serial, activities)
                if (!isGenuinelyNew(packageName, user, serial)) return@launch
                activities.forEach { db.newApps().mark(NewAppEntity(it, serial)) }
            }
            _events.tryEmit(AppEvent.Added(packageName, user))
        }

        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            reload()
            // Uninstalled: drop it from home/dock, folders and the "new" markers. Overrides and tab
            // memberships are kept, so a reinstall gets its custom label/icon back and lands in its tabs
            // (the drawer shows installed apps only). Updates and replacing installs don't come here.
            val serial = serialOf(user)
            scope.launch(Dispatchers.IO) {
                db.homeItems().deletePackage(packageName, serial)
                db.folders().deletePackageSlots(packageName, serial)
                db.folders().deleteEmptyFolderItems()
                db.folders().deleteEmptyFolders()
                db.newApps().clearPackage(packageName, serial)
            }
            _events.tryEmit(AppEvent.Removed(packageName, user))
        }

        override fun onPackageChanged(packageName: String, user: UserHandle) {
            reload()
            _events.tryEmit(AppEvent.Changed(packageName, user))
        }

        override fun onPackagesAvailable(p: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesUnavailable(p: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesSuspended(p: Array<out String>, user: UserHandle) = reload()
        override fun onPackagesUnsuspended(p: Array<out String>, user: UserHandle) = reload()
    }

    /** Locales the labels were loaded in; app names come in Tessera's language (per-app or system). */
    @Volatile private var labelLocales = context.resources.configuration.locales

    init {
        launcherApps.registerCallback(callback, Handler(Looper.getMainLooper()))
        // Tessera's language changed (per-app language or the system's): load the names again in it.
        // A configuration change covers both; the broadcast is a fallback for the system language.
        context.registerComponentCallbacks(object : android.content.ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) = reloadIfLocaleChanged(newConfig.locales)
            @Deprecated("Deprecated in Java") override fun onLowMemory() = Unit
        })
        androidx.core.content.ContextCompat.registerReceiver(context, object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) = reloadIfLocaleChanged(context.resources.configuration.locales)
        }, android.content.IntentFilter(android.content.Intent.ACTION_LOCALE_CHANGED), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch(Dispatchers.IO) {
            db.newApps().observeAll().collect { l -> _newKeys.value = l.map { AppKey(it.componentKey, it.userSerial) }.toSet() }
        }
        reload()
    }

    /**
     * Only a first-time install gets the "new" dot. Updates/replace-installs (which may also arrive
     * through [LauncherApps.Callback.onPackageAdded]) have lastUpdateTime > firstInstallTime, and a
     * package we already know (tab, home/dock, folder, custom override) is not new either — this
     * covers uninstall + reinstall, which resets firstInstallTime.
     */
    private suspend fun isGenuinelyNew(pkg: String, user: UserHandle, serial: Long): Boolean {
        val updated = runCatching {
            val pi = if (user == Process.myUserHandle()) context.packageManager.getPackageInfo(pkg, 0) else null
            pi != null && pi.lastUpdateTime - pi.firstInstallTime > 2_000
        }.getOrDefault(false)
        if (updated) return false
        return db.tabs().countPackageMembership(pkg, serial) == 0 &&
            db.homeItems().countPackage(pkg, serial) == 0 &&
            db.folders().countPackageSlots(pkg, serial) == 0 &&
            db.overrides().countPackage(pkg, serial) == 0
    }

    /**
     * A reinstalled package whose remembered tab rows name an activity that no longer exists (the
     * new version launches through another one): move those rows to its activity, so it still
     * lands in its tabs.
     */
    private suspend fun restoreTabs(pkg: String, serial: Long, activities: List<String>) {
        // LIKE in the query is case-insensitive and treats '_' as a wildcard: keep this package's rows only
        val rows = db.tabs().getPackageMembership(pkg, serial).filter { it.componentKey.startsWith("$pkg/") }
        if (rows.isEmpty()) return
        val remap = RememberedMembers.remap(rows.map { RememberedMembers.Row(it.tabId, it.componentKey, it.position) }, activities)
        if (remap.isEmpty) return
        db.withTransaction {
            db.tabs().removeMembers(remap.remove.map { TabMembershipEntity(it.tabId, it.componentKey, serial, it.position) })
            db.tabs().addMembers(remap.add.map { TabMembershipEntity(it.tabId, it.componentKey, serial, it.position) })
        }
    }

    /** Clears the "new" dot of one app (launch, "Mark as seen"). */
    fun markSeen(key: AppKey) {
        scope.launch(Dispatchers.IO) { db.newApps().clear(key.componentKey, key.userSerial) }
    }

    fun serialOf(user: UserHandle): Long = userManager.getSerialNumberForUser(user)
    fun userOf(serial: Long): UserHandle? = userManager.getUserForSerialNumber(serial)

    fun keyOf(component: ComponentName, user: UserHandle = Process.myUserHandle()) =
        AppKey(component.flattenToString(), serialOf(user))

    fun find(key: AppKey): AppInfo? = _apps.value.firstOrNull { it.key == key }

    private fun reloadIfLocaleChanged(locales: android.os.LocaleList) {
        if (locales == labelLocales) return
        labelLocales = locales
        reload()
    }

    fun reload() {
        scope.launch(Dispatchers.IO) {
            val me = Process.myUserHandle()
            val list = userManager.userProfiles.flatMap { user ->
                if (userManager.isQuietModeEnabled(user) && user != me) return@flatMap emptyList()
                val serial = serialOf(user)
                launcherApps.getActivityList(null, user).map { info ->
                    AppInfo(
                        key = AppKey(info.componentName.flattenToString(), serial),
                        label = info.label.toString(),
                        user = user,
                        category = info.applicationInfo.category,
                        firstInstallTime = info.firstInstallTime,
                        isWorkProfile = user != me,
                        activityInfo = info,
                    )
                }
            }.filter { it.packageName != context.packageName }
                .sortedWith(compareBy(LabelOrder.comparator()) { it.label })
            _apps.value = list
        }
    }

    fun launch(key: AppKey, sourceBounds: android.graphics.Rect? = null, opts: android.os.Bundle? = null) {
        val user = userOf(key.userSerial) ?: return
        runCatching { launcherApps.startMainActivity(key.component, user, sourceBounds, opts) }
        markSeen(key)
    }

    /** A pinned/dynamic/manifest shortcut by id, or null if gone (or we lack the host permission). */
    fun shortcut(pkg: String, id: String, userSerial: Long): android.content.pm.ShortcutInfo? = runCatching {
        if (!launcherApps.hasShortcutHostPermission()) return null
        val user = userOf(userSerial) ?: return null
        val q = LauncherApps.ShortcutQuery().setPackage(pkg).setShortcutIds(listOf(id)).setQueryFlags(
            LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_CACHED)
        launcherApps.getShortcuts(q, user)?.firstOrNull()
    }.getOrNull()

    fun launchShortcut(pkg: String, id: String, userSerial: Long, sourceBounds: android.graphics.Rect? = null, opts: android.os.Bundle? = null): Boolean {
        val user = userOf(userSerial) ?: return false
        val ok = runCatching { launcherApps.startShortcut(pkg, id, sourceBounds, opts, user) }.isSuccess
        if (ok) markPackageSeen(pkg, userSerial)
        return ok
    }

    /** Launching any shortcut of a package counts as seeing the app. */
    fun markPackageSeen(pkg: String, userSerial: Long) {
        scope.launch(Dispatchers.IO) { db.newApps().clearPackage(pkg, userSerial) }
    }

    /** False for system apps that can't be uninstalled (updated system apps can roll back, so true). */
    fun canUninstall(key: AppKey): Boolean {
        val user = userOf(key.userSerial) ?: return false
        val ai = runCatching { launcherApps.getApplicationInfo(key.packageName, 0, user) }.getOrNull() ?: return false
        val system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0
        val updated = ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
        return !system || updated
    }

    /** Starts the system uninstall flow (user confirms). Returns false if not possible. */
    fun uninstall(key: AppKey): Boolean {
        if (!canUninstall(key)) return false
        val user = userOf(key.userSerial) ?: return false
        val intent = android.content.Intent(android.content.Intent.ACTION_DELETE, android.net.Uri.fromParts("package", key.packageName, null))
            .putExtra(android.content.Intent.EXTRA_USER, user)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    fun openAppInfo(key: AppKey) {
        val user = userOf(key.userSerial) ?: return
        runCatching { launcherApps.startAppDetailsActivity(key.component, user, null, null) }
    }
}
