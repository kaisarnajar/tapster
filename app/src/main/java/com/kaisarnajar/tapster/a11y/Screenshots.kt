package com.kaisarnajar.tapster.a11y

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.view.Display
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** Takes a screenshot through the accessibility service, shrunk to a small JPEG for the model. */
object Screenshots {

    /** Long side of the JPEG; enough to read the screen, small enough to keep prompts cheap. */
    private const val MAX_SIDE = 1024

    suspend fun take(service: AccessibilityService): ByteArray? = suspendCancellableCoroutine { cont ->
        service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val jpeg = runCatching {
                    val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                    result.hardwareBuffer.close()
                    val soft = hw?.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
                    val scale = MAX_SIDE.toFloat() / maxOf(soft.width, soft.height)
                    val small = if (scale < 1f) Bitmap.createScaledBitmap(soft, (soft.width * scale).toInt(), (soft.height * scale).toInt(), true) else soft
                    ByteArrayOutputStream().use { out ->
                        small.compress(Bitmap.CompressFormat.JPEG, 70, out)
                        out.toByteArray()
                    }
                }.getOrNull()
                if (cont.isActive) cont.resume(jpeg)
            }

            override fun onFailure(errorCode: Int) {
                if (cont.isActive) cont.resume(null)
            }
        })
    }
}
