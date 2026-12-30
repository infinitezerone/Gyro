package dev.gyro.feature.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

@Composable
internal fun BrowserFullscreenVideoOverlay(
    customView: View,
    modifier: Modifier = Modifier,
) {
    val hostView = LocalView.current
    DisposableEffect(hostView) {
        val window = hostView.context.findHostActivity()?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, hostView) }
        val prevBehavior = controller?.systemBarsBehavior
        controller?.apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.apply {
                if (prevBehavior != null) {
                    systemBarsBehavior = prevBehavior
                }
                show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    AndroidView(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        factory = { context ->
            FrameLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
        },
        update = { container ->
            if (container.childCount == 1 && container.getChildAt(0) === customView) {
                return@AndroidView
            }
            container.removeAllViews()
            (customView.parent as? ViewGroup)?.removeView(customView)
            container.addView(
                customView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        },
    )
}

@Composable
internal fun BrowserWebViewContainer(
    activeWebView: WebView?,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            FrameLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
        },
        update = { container ->
            if (activeWebView == null) {
                container.removeAllViews()
                return@AndroidView
            }
            if (container.childCount == 1 && container.getChildAt(0) === activeWebView) {
                return@AndroidView
            }
            container.removeAllViews()
            (activeWebView.parent as? ViewGroup)?.removeView(activeWebView)
            container.addView(
                activeWebView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        },
    )
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
