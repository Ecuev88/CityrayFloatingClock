package ru.ecuev.cityrayfloatingclock

import android.app.Activity
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings

/** Obtains a new system capture token after a device owner has granted PROJECT_MEDIA. */
class ScreenContrastRestoreActivity : Activity() {
    companion object {
        private const val PROJECT_MEDIA = "android:project_media"
        private const val REQUEST_CAPTURE = 1

        internal fun canRestore(context: Context): Boolean {
            if (Build.VERSION.SDK_INT != Build.VERSION_CODES.R || !OverlayService.isActive ||
                !ScreenContrastPreference.needsConsent(context, OverlayService.screenCaptureActive) ||
                !Prefs.boolean(context, "overlayEnabled", true) || !Settings.canDrawOverlays(context) ||
                !context.getSystemService(PowerManager::class.java).isInteractive ||
                context.getSystemService(KeyguardManager::class.java).isDeviceLocked
            ) return false
            return try {
                val ops = context.getSystemService(AppOpsManager::class.java)
                ops.unsafeCheckOpRawNoThrow(PROJECT_MEDIA, context.applicationInfo.uid, context.packageName) ==
                    AppOpsManager.MODE_ALLOWED
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!canRestore(this)) {
            finish()
            return
        }
        if (savedInstanceState == null) {
            try {
                val projection = getSystemService(MediaProjectionManager::class.java)
                startActivityForResult(projection.createScreenCaptureIntent(), REQUEST_CAPTURE)
            } catch (error: RuntimeException) {
                DiagnosticLog.record(this, "contrast", "auto_restore_request_failed", error.javaClass.simpleName)
                finish()
            }
        }
    }

    @Deprecated("Activity result callback used with platform Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CAPTURE) return
        try {
            if (resultCode == RESULT_OK && data != null && canRestore(this)) {
                startForegroundService(Intent(this, OverlayService::class.java)
                    .setAction(OverlayService.ACTION_START_SCREEN_CONTRAST)
                    .putExtra(OverlayService.EXTRA_CAPTURE_DATA, data))
            } else {
                DiagnosticLog.record(this, "contrast", "auto_restore_not_granted")
            }
        } catch (error: RuntimeException) {
            DiagnosticLog.record(this, "contrast", "auto_restore_start_failed", error.javaClass.simpleName)
        } finally {
            finish()
        }
    }
}
