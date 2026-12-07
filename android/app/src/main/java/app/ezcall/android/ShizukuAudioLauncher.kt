package app.ezcall.android

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Process
import androidx.annotation.Keep
import androidx.core.content.pm.PackageInfoCompat
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import rikka.shizuku.Shizuku

@Keep
class ShizukuAudioLauncher(private val context: Context) : IShizukuAudioLauncher.Stub() {
    override fun start(port: Int, token: ByteArray) {
        check(Binder.getCallingUid() == context.applicationInfo.uid)
        val uid = Process.myUid()
        check(supportsUid(uid))
        val apk = context.applicationInfo.sourceDir
        val command = if (uid == 0) CallAudio.Setup.rootLaunchCommand(apk, port, token)
            else CallAudio.Setup.launchCommand(apk, port, token)
        CallAudio.Setup.runLauncher("/system/bin/sh", command, 3)
    }

    override fun grantSmsDeletion() {
        val app = context.applicationInfo
        check(Binder.getCallingUid() == app.uid && supportsUid(Process.myUid()))
        CallAudio.Setup.runLauncher("/system/bin/sh", SenderSmsInbox.deleteAccessCommand(app.packageName, app.uid), 5)
    }

    override fun destroy() {
        check(Binder.getCallingUid() == Process.myUid())
        exitProcess(0)
    }

    internal companion object {
        fun supportsUid(uid: Int) = uid == 0 || uid == Process.SHELL_UID

        fun supported() = !Shizuku.isPreV11() && Shizuku.getVersion() >= 13 &&
            supportsUid(Shizuku.getUid())

        fun authorized() = runCatching {
            Shizuku.pingBinder() && supported() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        fun launch(context: Context, port: Int, token: ByteArray) = useLauncher(context) { it.start(port, token) }

        fun grantSmsDeletion(context: Context) = useLauncher(context) { it.grantSmsDeletion() }

        private fun useLauncher(context: Context, action: (IShizukuAudioLauncher) -> Unit) {
            check(authorized())
            val args = Shizuku.UserServiceArgs(ComponentName(context, ShizukuAudioLauncher::class.java))
                .processNameSuffix("audio_launcher").daemon(false)
                .version(PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0)).toInt())
            val bound = CompletableFuture<IShizukuAudioLauncher>()
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    bound.complete(IShizukuAudioLauncher.Stub.asInterface(binder))
                }

                override fun onServiceDisconnected(name: ComponentName) {
                    bound.completeExceptionally(IOException("Shizuku disconnected"))
                }
            }
            try {
                Shizuku.bindUserService(args, connection)
                action(bound.get(7, TimeUnit.SECONDS))
            } finally {
                runCatching { Shizuku.unbindUserService(args, connection, true) }
                runCatching { Shizuku.unbindUserService(args, connection, false) }
            }
        }
    }
}
