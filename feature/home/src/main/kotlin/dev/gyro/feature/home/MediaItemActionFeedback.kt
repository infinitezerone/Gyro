package dev.gyro.feature.home

import android.content.IntentSender
import android.content.res.Resources
import androidx.compose.material3.SnackbarHostState
import dev.gyro.core.designsystem.R
import dev.gyro.core.domain.usecase.MediaItemActionOutcome

internal suspend fun handleMediaItemActionOutcome(
    outcome: MediaItemActionOutcome,
    resources: Resources,
    snackbarHostState: SnackbarHostState,
    onRequestDeleteConsent: (IntentSender) -> Unit = {},
) {
    when (outcome) {
        is MediaItemActionOutcome.RequiresDeleteConsent -> {
            onRequestDeleteConsent(outcome.intentSender)
        }
        is MediaItemActionOutcome.Deleted -> {
            snackbarHostState.showSnackbar(
                resources.getString(R.string.media_deleted_fmt, outcome.displayName),
            )
        }
        is MediaItemActionOutcome.DeleteFailed -> {
            snackbarHostState.showSnackbar(
                outcome.reason?.takeIf { it.isNotBlank() }
                    ?: resources.getString(R.string.media_delete_failed),
            )
        }
        is MediaItemActionOutcome.AddedToFavorite -> {
            val msg = outcome.folderTitle?.let { title ->
                resources.getString(R.string.favorite_added_to_fmt, title)
            } ?: resources.getString(R.string.favorite_added_snackbar)
            snackbarHostState.showSnackbar(msg)
        }
    }
}
