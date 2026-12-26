package dev.circle.local

import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import java.lang.ref.WeakReference

import com.facebook.react.ReactActivity
import com.facebook.react.ReactActivityDelegate
import com.facebook.react.defaults.DefaultNewArchitectureEntryPoint.fabricEnabled
import com.facebook.react.defaults.DefaultReactActivityDelegate

import expo.modules.ReactActivityDelegateWrapper

class MainActivity : ReactActivity() {
  // The React Native WebView is created asynchronously and can be remounted.
  // Only configure the visible app WebView, never the background outbox.
  private var configured = WeakReference<WebView>(null)
  private fun findBrowser(view: View): WebView? {
    if (view is WebView) return view
    if (view is ViewGroup) {
      for (i in 0 until view.childCount) {
        findBrowser(view.getChildAt(i))?.let { return it }
      }
    }
    return null
  }
  private val onLayout = ViewTreeObserver.OnGlobalLayoutListener {
    if (configured.get()?.isAttachedToWindow == true) return@OnGlobalLayoutListener
    val web = findBrowser(window.decorView) ?: return@OnGlobalLayoutListener
    configured = WeakReference(web)
    val enabled = runCatching {
      if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) return@runCatching false
      WebSettingsCompat.setWebAuthenticationSupport(
        web.settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP
      )
      WebSettingsCompat.getWebAuthenticationSupport(web.settings) ==
        WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP
    }.getOrDefault(false)
    android.util.Log.i("CirclePasskeys", "WebView app authentication enabled=$enabled")
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    // Set the theme to AppTheme BEFORE onCreate to support
    // coloring the background, status bar, and navigation bar.
    // This is required for expo-splash-screen.
    setTheme(R.style.AppTheme);
    super.onCreate(null)
    window.decorView.viewTreeObserver.addOnGlobalLayoutListener(onLayout)
  }

  override fun onDestroy() {
    window.decorView.viewTreeObserver.removeOnGlobalLayoutListener(onLayout)
    super.onDestroy()
  }

  /**
   * Returns the name of the main component registered from JavaScript. This is used to schedule
   * rendering of the component.
   */
  override fun getMainComponentName(): String = "main"

  /**
   * Returns the instance of the [ReactActivityDelegate]. We use [DefaultReactActivityDelegate]
   * which allows you to enable New Architecture with a single boolean flags [fabricEnabled]
   */
  override fun createReactActivityDelegate(): ReactActivityDelegate {
    return ReactActivityDelegateWrapper(
          this,
          BuildConfig.IS_NEW_ARCHITECTURE_ENABLED,
          object : DefaultReactActivityDelegate(
              this,
              mainComponentName,
              fabricEnabled
          ){})
  }

  /**
    * Align the back button behavior with Android S
    * where moving root activities to background instead of finishing activities.
    * @see <a href="https://developer.android.com/reference/android/app/Activity#onBackPressed()">onBackPressed</a>
    */
  override fun invokeDefaultOnBackPressed() {
      if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R) {
          if (!moveTaskToBack(false)) {
              // For non-root activities, use the default implementation to finish them.
              super.invokeDefaultOnBackPressed()
          }
          return
      }

      // Use the default back button implementation on Android S
      // because it's doing more than [Activity.moveTaskToBack] in fact.
      super.invokeDefaultOnBackPressed()
  }
}
