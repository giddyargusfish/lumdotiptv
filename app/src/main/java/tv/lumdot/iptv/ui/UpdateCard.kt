package tv.lumdot.iptv.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.Release
import tv.lumdot.iptv.data.UpdateState
import tv.lumdot.iptv.data.Updates
import java.io.File

/** The Update card's actions: ask for a newer release, fetch it, hand it to Android's installer. */

fun MainActivity.checkForUpdate() {
    Updates.state = UpdateState.Checking
    render()
    val channel = app.store.updateChannel
    app.background({ Updates.check(BuildConfig.VERSION_NAME, Build.SUPPORTED_ABIS.toList(), channel) }) { result ->
        Updates.set(result.fold(
            { if (it == null) UpdateState.Current else UpdateState.Available(it) },
            { UpdateState.Failed("Couldn't check for updates. Check the connection and try again.") }))
    }
}

fun MainActivity.downloadUpdate(release: Release) {
    Updates.state = UpdateState.Downloading(release)
    render()
    val folder = File(cacheDir, "update")
    app.background({ Updates.download(release, folder) }) { result ->
        val file = result.getOrNull()
        Updates.set(if (file != null) UpdateState.Ready(release, file)
            else UpdateState.Failed("The download failed. Try again.", release))
        // Only open the installer by itself while the user is still waiting on this card.
        if (file != null && tab == Tab.SETTINGS && !isFinishing && !isDestroyed) installUpdate(release, file)
    }
}

/** Android TV answers screens it lacks with a stand-in that only says no app can do that. */
private fun Context.isStub(intent: Intent): Boolean =
    packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName?.endsWith("frameworkpackagestubs") == true

fun MainActivity.installUpdate(release: Release, file: File) {
    if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
        // Straight to the switch; resumeUpdate() carries on when the viewer comes back.
        remember(release, file)
        if (openAllowScreen()) return
        // No screen opened: the system installer has its own way to the switch.
        forgetPending()
    }
    // An install session asks the system installer directly; "open this file" finds no app on some TVs.
    runCatching { startSession(release, file) }.onFailure { openInstaller(release, file) }
}

private fun Context.pending() = getSharedPreferences("update-pending", Context.MODE_PRIVATE)

/** Kept on disk, because some Android versions restart the app when the install switch changes. */
private fun Context.remember(release: Release, file: File) = pending().edit()
    .putString("version", release.version).putString("url", release.url).putLong("size", release.size)
    .putString("sha256", release.sha256).putString("path", file.path).apply()

private fun Context.forgetPending() = pending().edit().clear().apply()

/** Back from the permission screen: install what was waiting, if the switch is now on. */
fun MainActivity.resumeUpdate() {
    val saved = pending()
    val version = saved.getString("version", null) ?: return
    val release = Release(version, saved.getString("url", "").orEmpty(), saved.getLong("size", 0), saved.getString("sha256", "").orEmpty())
    val file = File(saved.getString("path", "").orEmpty())
    forgetPending()
    if (!file.isFile || !Updates.newer(version, BuildConfig.VERSION_NAME)) return
    Updates.set(UpdateState.Ready(release, file))
    if (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) installUpdate(release, file)
}

/** The closest screen this device really has for "install unknown apps". */
private fun Activity.openAllowScreen(): Boolean {
    val own = Uri.parse("package:$packageName")
    return listOf(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, own),
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
        Intent(Settings.ACTION_SECURITY_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    ).any { !isStub(it) && runCatching { startActivity(it) }.isSuccess }
}

private fun Context.startSession(release: Release, file: File) {
    val installer = packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    params.setAppPackageName(packageName)
    val id = installer.createSession(params)
    try {
        installer.openSession(id).use { session ->
            session.openWrite("update.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val result = Intent(this, InstallReceiver::class.java)
                .putExtra("version", release.version).putExtra("path", file.path)
                .putExtra("url", release.url).putExtra("size", release.size).putExtra("sha256", release.sha256)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(this, id, result, flags).intentSender)
        }
    } catch (e: Exception) {
        runCatching { installer.abandonSession(id) }
        throw e
    }
}

/** The older way, for a device whose install session fails. */
private fun Context.openInstaller(release: Release, file: File) {
    val view = if (Build.VERSION.SDK_INT < 24) null else Intent(Intent.ACTION_VIEW)
        .setDataAndType(FileProvider.getUriForFile(this, "$packageName.files", file), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    if (view == null || isStub(view) || runCatching { startActivity(view) }.isFailure) installFailed(release, file)
}

private fun installFailed(release: Release, file: File, why: String = "This device wouldn't open its installer.") {
    Updates.set(UpdateState.Ready(release, file, "$why Choose Install to try again."))
}

/** Hears how an install session went. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val release = Release(intent.getStringExtra("version") ?: return, intent.getStringExtra("url").orEmpty(),
            intent.getLongExtra("size", 0), intent.getStringExtra("sha256").orEmpty())
        val file = File(intent.getStringExtra("path") ?: return)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm == null || runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure)
                    context.openInstaller(release, file)
            }
            PackageInstaller.STATUS_SUCCESS -> Updates.set(UpdateState.Current)
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updates.set(UpdateState.Ready(release, file, "The install was cancelled."))
            else -> installFailed(release, file, "The install didn't finish.")
        }
    }
}
