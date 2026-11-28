package com.cameraremote.camera

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.MediaStore

internal object SamsungCamera {
  const val PACKAGE_NAME = "com.sec.android.app.camera"

  fun open(activity: Activity): Boolean {
    val photoIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).setPackage(PACKAGE_NAME)
    if (launch(activity, photoIntent)) return true

    val launchIntent = activity.packageManager.getLaunchIntentForPackage(PACKAGE_NAME)
    return launchIntent != null && launch(activity, launchIntent)
  }

  private fun launch(activity: Activity, intent: Intent): Boolean =
    try {
      activity.startActivity(intent)
      true
    } catch (_: ActivityNotFoundException) {
      false
    } catch (_: SecurityException) {
      false
    }
}
