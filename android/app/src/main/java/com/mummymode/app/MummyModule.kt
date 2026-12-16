package com.mummymode.app

import android.app.Activity
import android.app.AppOpsManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import com.facebook.react.bridge.BaseActivityEventListener
import java.io.File
import android.util.Base64
import android.graphics.Canvas
import java.io.ByteArrayOutputStream
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableArray

/** Bridge between the React Native screen and the Kotlin service. */
class MummyModule(private val ctx: ReactApplicationContext) : ReactContextBaseJavaModule(ctx) {

    private val prefs = Prefs(ctx)
    private var pickPromise: Promise? = null
    private val photoFile get() = File(ctx.filesDir, "mom.jpg")

    init {
        ctx.addActivityEventListener(object : BaseActivityEventListener() {
            override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) {
                if (requestCode != PICK_PHOTO) return
                val promise = pickPromise ?: return
                pickPromise = null
                val uri = data?.data
                if (resultCode != Activity.RESULT_OK || uri == null) {
                    promise.resolve(false)
                    return
                }
                Thread {
                    try {
                        savePhoto(uri)
                        promise.resolve(true)
                    } catch (e: Exception) {
                        promise.reject("SAVE_FAILED", e)
                    }
                }.start()
            }
        })
    }

    /** Downscale (max 1600px), fix EXIF rotation, and store as mom.jpg in app storage. */
    private fun savePhoto(uri: Uri) {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 3200) sample *= 2
        var bmp = cr.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IllegalStateException("Could not read image")
        val rotation = cr.openInputStream(uri)!!.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }
        val scale = minOf(1f, 1600f / maxOf(bmp.width, bmp.height))
        if (rotation != 0f || scale < 1f) {
            val m = Matrix().apply { postRotate(rotation); postScale(scale, scale) }
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        }
        photoFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }

    override fun getName() = "MummyModule"

    @ReactMethod
    fun getSettings(promise: Promise) {
        // "On" but the service died (force-stop, crash, reboot)? Bring the watcher back.
        if (prefs.enabled && hasUsageAccess() && Settings.canDrawOverlays(ctx)) {
            try {
                ctx.startForegroundService(Intent(ctx, MummyService::class.java))
            } catch (_: Exception) {
            }
        }
        val map = Arguments.createMap()
        map.putBoolean("enabled", prefs.enabled)
        map.putBoolean("testMode", prefs.testMode)
        map.putInt("startMin", prefs.startMin)
        map.putInt("endMin", prefs.endMin)
        val arr = Arguments.createArray()
        prefs.blocked.forEach { arr.pushString(it) }
        map.putArray("blocked", arr)
        map.putString("photoUri", if (photoFile.exists()) "file://${photoFile.path}?t=${photoFile.lastModified()}" else null)
        map.putInt("todayCount", prefs.catchesFor(prefs.nightKey()))
        val hist = Arguments.createArray()
        val dow = java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault())
        val now = System.currentTimeMillis()
        for (i in 6 downTo 0) {
            val t = now - i * 24 * 3600_000L
            val h = Arguments.createMap()
            h.putString("day", dow.format(java.util.Date(t - 6 * 3600_000L)))
            h.putInt("count", prefs.catchesFor(prefs.nightKey(t)))
            hist.pushMap(h)
        }
        map.putArray("history", hist)
        map.putBoolean("hasUsage", hasUsageAccess())
        map.putBoolean("canOverlay", Settings.canDrawOverlays(ctx))
        promise.resolve(map)
    }

    @ReactMethod
    fun saveSettings(testMode: Boolean, startMin: Int, endMin: Int, blocked: ReadableArray) {
        prefs.testMode = testMode
        prefs.startMin = startMin
        prefs.endMin = endMin
        prefs.blocked = (0 until blocked.size()).mapNotNull { blocked.getString(it) }
    }

    @ReactMethod
    fun setEnabled(enabled: Boolean) {
        prefs.enabled = enabled
        val i = Intent(ctx, MummyService::class.java)
        if (enabled) ctx.startForegroundService(i) else ctx.stopService(i)
    }

    /** Launchable apps on the phone: [{pkg, label, icon(base64 png)}], sorted by name. */
    @ReactMethod
    fun getInstalledApps(promise: Promise) {
        Thread {
            try {
                val pm = ctx.packageManager
                val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val list = pm.queryIntentActivities(launch, 0)
                    .map { it.activityInfo.packageName to it }
                    .distinctBy { it.first }
                    .filter { it.first != ctx.packageName }
                    .sortedBy { it.second.loadLabel(pm).toString().lowercase() }
                val out = Arguments.createArray()
                for ((pkg, ri) in list) {
                    val m = Arguments.createMap()
                    m.putString("pkg", pkg)
                    m.putString("label", ri.loadLabel(pm).toString())
                    m.putString("icon", iconBase64(ri.loadIcon(pm)))
                    out.pushMap(m)
                }
                promise.resolve(out)
            } catch (e: Exception) {
                promise.reject("APPS_FAILED", e)
            }
        }.start()
    }

    private fun iconBase64(d: android.graphics.drawable.Drawable): String {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(bmp))
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 90, bos)
        return Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }

    @ReactMethod
    fun pickPhoto(promise: Promise) {
        val act = ctx.currentActivity ?: return promise.reject("NO_ACTIVITY", "No foreground activity")
        pickPromise = promise
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        act.startActivityForResult(Intent.createChooser(i, "Choose mummy's photo"), PICK_PHOTO)
    }

    @ReactMethod
    fun removePhoto() {
        photoFile.delete()
    }

    @ReactMethod
    fun previewOverlay() {
        if (!Settings.canDrawOverlays(ctx)) return
        ctx.startForegroundService(Intent(ctx, MummyService::class.java).setAction("PREVIEW"))
    }

    @ReactMethod
    fun openUsageSettings() {
        launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    }

    @ReactMethod
    fun openOverlaySettings() {
        launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
    }

    private fun launch(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    private fun hasUsageAccess(): Boolean {
        val ops = ctx.getSystemService(android.content.Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private companion object {
        const val PICK_PHOTO = 4242
    }
}
