package dev.gyro.core.ui

import android.content.res.Resources
import androidx.compose.material3.SnackbarHostState
import dev.gyro.core.designsystem.R

suspend fun showMediaDeletedFeedback(
    displayName: String,
    resources: Resources,
    snackbarHostState: SnackbarHostState,
) {
    snackbarHostState.showSnackbar(
        resources.getString(R.string.media_deleted_fmt, displayName),
    )
}

suspend fun showMediaDeleteFailedFeedback(
    reason: String?,
    resources: Resources,
    snackbarHostState: SnackbarHostState,
) {
    snackbarHostState.showSnackbar(
        reason?.takeIf { it.isNotBlank() }
            ?: resources.getString(R.string.media_delete_failed),
    )
}

suspend fun showFavoriteAddedFeedback(
    folderTitle: String?,
    resources: Resources,
    snackbarHostState: SnackbarHostState,
) {
    val msg = folderTitle?.let { title ->
        resources.getString(R.string.favorite_added_to_fmt, title)
    } ?: resources.getString(R.string.favorite_added_snackbar)
    snackbarHostState.showSnackbar(msg)
}
