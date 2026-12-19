package com.mineserve.mobile.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityOptionsCompat
import com.mineserve.mobile.R

/**
 * [ActivityResultLauncher] 的安全包装：在 Android TV、裁剪 ROM 或受限系统环境中缺少
 * `DocumentsUI`（`OPEN_DOCUMENT` / `CREATE_DOCUMENT` / `OPEN_DOCUMENT_TREE`）或
 * `com.android.vpndialogs`（`VpnService.prepare`）时，捕获 [ActivityNotFoundException]
 * 与 [SecurityException]，避免主线程崩溃并给出友好提示。
 */
@Stable
class SafeActivityResultLauncher<I> internal constructor(
    private val delegate: ActivityResultLauncher<I>,
    private val context: Context,
    @StringRes private val unavailableMessageRes: Int,
    private val onUnavailableState: State<(() -> Unit)?>
) {
    fun launch(input: I, options: ActivityOptionsCompat? = null): Boolean {
        return try {
            delegate.launch(input, options)
            true
        } catch (_: ActivityNotFoundException) {
            notifyUnavailable()
            false
        } catch (_: SecurityException) {
            notifyUnavailable()
            false
        }
    }

    private fun notifyUnavailable() {
        val handler = onUnavailableState.value
        if (handler != null) {
            handler()
        } else {
            Toast.makeText(context.applicationContext ?: context, unavailableMessageRes, Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
fun <I, O> rememberSafeLauncherForActivityResult(
    contract: ActivityResultContract<I, O>,
    @StringRes unavailableMessageRes: Int = R.string.err_activity_not_found_file_picker,
    onUnavailable: (() -> Unit)? = null,
    onResult: (O) -> Unit
): SafeActivityResultLauncher<I> {
    val context = LocalContext.current
    val currentOnUnavailable = rememberUpdatedState(onUnavailable)
    val rawLauncher = rememberLauncherForActivityResult(contract, onResult)
    return remember(rawLauncher, context, unavailableMessageRes) {
        SafeActivityResultLauncher(
            delegate = rawLauncher,
            context = context,
            unavailableMessageRes = unavailableMessageRes,
            onUnavailableState = currentOnUnavailable
        )
    }
}

/**
 * 非 Compose 场景（如 Activity）安全调用 [ActivityResultLauncher.launch]。
 */
fun <I> ActivityResultLauncher<I>.launchSafely(
    context: Context,
    input: I,
    @StringRes unavailableMessageRes: Int? = null,
    onUnavailable: (() -> Unit)? = null
): Boolean {
    return try {
        launch(input)
        true
    } catch (_: ActivityNotFoundException) {
        if (onUnavailable != null) {
            onUnavailable()
        } else if (unavailableMessageRes != null) {
            Toast.makeText(context.applicationContext ?: context, unavailableMessageRes, Toast.LENGTH_LONG).show()
        }
        false
    } catch (_: SecurityException) {
        if (onUnavailable != null) {
            onUnavailable()
        } else if (unavailableMessageRes != null) {
            Toast.makeText(context.applicationContext ?: context, unavailableMessageRes, Toast.LENGTH_LONG).show()
        }
        false
    }
}

/**
 * 安全调用 [Context.startActivity]，在无可用目标应用（如 TV 无浏览器或组件被停用）时不崩溃。
 */
fun Context.startActivitySafely(
    intent: Intent,
    @StringRes unavailableMessageRes: Int? = null,
    onUnavailable: (() -> Unit)? = null
): Boolean {
    return try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        if (onUnavailable != null) {
            onUnavailable()
        } else if (unavailableMessageRes != null) {
            Toast.makeText(applicationContext ?: this, unavailableMessageRes, Toast.LENGTH_LONG).show()
        }
        false
    } catch (_: SecurityException) {
        if (onUnavailable != null) {
            onUnavailable()
        } else if (unavailableMessageRes != null) {
            Toast.makeText(applicationContext ?: this, unavailableMessageRes, Toast.LENGTH_LONG).show()
        }
        false
    }
}
