package com.meteocompare.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.meteocompare.app.BuildConfig
import com.meteocompare.app.R
import com.meteocompare.app.core.network.NetworkDiagnostics
import com.meteocompare.app.core.network.NetworkService

internal const val TAG_COPY_NETWORK_DIAGNOSTICS = "copy_network_diagnostics"

/** Generate the report only on explicit user action; no clipboard reads. */
@Composable
internal fun NetworkDiagnosticsCopyButton(
    service: NetworkService? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val label = stringResource(R.string.network_diagnostics_copy)
    val copied = stringResource(R.string.network_diagnostics_copied)
    val copyFailed = stringResource(R.string.network_diagnostics_copy_failed)
    TextButton(
        modifier = modifier.testTag(TAG_COPY_NETWORK_DIAGNOSTICS),
        onClick = {
            val report = NetworkDiagnostics.store.report(
                appVersion = BuildConfig.VERSION_NAME,
                androidApi = Build.VERSION.SDK_INT,
                debug = BuildConfig.DEBUG,
                service = service
            )
            val success = try {
                context.getSystemService(ClipboardManager::class.java)?.let { clipboard ->
                    clipboard.setPrimaryClip(ClipData.newPlainText(label, report))
                    true
                } ?: false
            } catch (_: Exception) {
                false
            }
            // Android 13+ already shows native clipboard confirmation.
            if (!success || Build.VERSION.SDK_INT < 33) {
                Toast.makeText(context, if (success) copied else copyFailed, Toast.LENGTH_SHORT).show()
            }
        }
    ) {
        Text(label)
    }
}
