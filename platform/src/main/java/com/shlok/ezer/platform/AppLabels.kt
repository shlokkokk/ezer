package com.shlok.ezer.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.core.content.ContextCompat
import com.shlok.ezer.core.engine.root.ROOT_CONFIRM_APP
import com.shlok.ezer.diag.traceSection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform

/**
 * Resolves and caches user-facing app labels, including work-profile copies,
 * and clears cached entries when packages are installed, updated, or removed.
 */
object AppLabels {
    private data class Key(val packageName: String, val userId: Int?)

    private val cache = ConcurrentHashMap<Key, String>()
    private val registered = AtomicBoolean(false)

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_LOCALE_CHANGED) {
                clear()
                return
            }
            val pkg = intent?.data?.schemeSpecificPart
            if (pkg.isNullOrBlank()) clear() else invalidate(pkg)
        }
    }

    /** Registers package-change and locale-change receivers on [context]'s application context once. */
    fun register(context: Context) {
        val app = context.applicationContext ?: return
        if (!registered.compareAndSet(false, true)) return
        val pkgFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        val localeFilter = IntentFilter(Intent.ACTION_LOCALE_CHANGED)
        runCatching {
            ContextCompat.registerReceiver(app, packageReceiver, pkgFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
            ContextCompat.registerReceiver(app, packageReceiver, localeFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure {
            registered.set(false)
        }
    }

    fun clear() {
        cache.clear()
    }

    fun invalidate(packageName: String) {
        cache.keys.removeIf { it.packageName == packageName }
    }

    fun label(context: Context, packageName: String, userId: Int? = null): String =
        traceSection("Ezer:AppLabel.load") {
            if (packageName == ROOT_CONFIRM_APP) return@traceSection S.platform.confirmRootWhere
            register(context)
            val key = Key(packageName, userId)
            cache[key]?.let { return@traceSection it }
            val resolved = resolveLabel(context, packageName, userId)
            cache.putIfAbsent(key, resolved)
            resolved
        }

    private fun resolveLabel(context: Context, packageName: String, userId: Int?): String {
        val pm = context.packageManager
        val base = try {
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString().ifBlank { packageName }
        } catch (_: PackageManager.NameNotFoundException) {
            if (userId != null) {
                runCatching {
                    pm.getApplicationLabel(
                        pm.getApplicationInfo(packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES),
                    ).toString().ifBlank { packageName }
                }.getOrDefault(packageName)
            } else {
                packageName
            }
        }
        if (userId == null) return base
        val myUser = Process.myUserHandle().hashCode()
        if (userId == myUser) return base
        val handle = findUserHandle(context, userId) ?: return base
        return runCatching {
            pm.getUserBadgedLabel(base, handle).toString().ifBlank { base }
        }.getOrDefault(base)
    }

    private fun findUserHandle(context: Context, userId: Int): UserHandle? {
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
        val matched = um?.userProfiles?.firstOrNull { it.hashCode() == userId }
        if (matched != null) return matched
        return if (userId >= 0) UserHandle.getUserHandleForUid(userId * 100_000) else null
    }
}
