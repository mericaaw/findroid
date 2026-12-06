package dev.jdtech.jellyfin.presentation.film

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.recalculateWindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewScreenSizes
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.core.presentation.dummy.dummyMovies
import dev.jdtech.jellyfin.film.presentation.collection.CollectionAction
import dev.jdtech.jellyfin.film.presentation.collection.CollectionState
import dev.jdtech.jellyfin.film.presentation.downloads.CleanupState
import dev.jdtech.jellyfin.film.presentation.downloads.DownloadsViewModel
import dev.jdtech.jellyfin.models.CollectionSection
import dev.jdtech.jellyfin.models.FindroidItem
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.presentation.film.components.CollectionGrid
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme

@Composable
fun DownloadsScreen(
    onItemClick: (item: FindroidItem) -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    val cleanupState by viewModel.cleanupState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(true) { viewModel.loadItems() }

    // Short confirmation after a batch delete finishes.
    LaunchedEffect(cleanupState.deletedCount) {
        val count = cleanupState.deletedCount ?: return@LaunchedEffect
        Toast.makeText(
                context,
                context.getString(
                    CoreR.string.watched_downloads_deleted,
                    count,
                    Formatter.formatShortFileSize(context, cleanupState.freedBytes),
                ),
                Toast.LENGTH_LONG,
            )
            .show()
        viewModel.clearCleanupMessage()
    }

    DownloadsScreenLayout(
        state = state,
        cleanupState = cleanupState,
        onDeleteWatchedClick = viewModel::scanWatchedDownloads,
        onConfirmCleanup = viewModel::confirmCleanup,
        onDismissCleanup = viewModel::dismissCleanup,
        onAction = { action ->
            when (action) {
                is CollectionAction.OnItemClick -> onItemClick(action.item)
                is CollectionAction.OnBackClick -> Unit
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadsScreenLayout(
    state: CollectionState,
    cleanupState: CleanupState = CleanupState(),
    onDeleteWatchedClick: () -> Unit = {},
    onConfirmCleanup: () -> Unit = {},
    onDismissCleanup: () -> Unit = {},
    onAction: (CollectionAction) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier =
            Modifier.fillMaxSize()
                .recalculateWindowInsets()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(CoreR.string.title_download)) },
                actions = {
                    if (cleanupState.isScanning || cleanupState.isDeleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        IconButton(
                            onClick = onDeleteWatchedClick,
                            enabled = state.sections.isNotEmpty(),
                        ) {
                            Icon(
                                painter = painterResource(CoreR.drawable.ic_trash),
                                contentDescription =
                                    stringResource(CoreR.string.delete_watched_downloads),
                            )
                        }
                    }
                },
                windowInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout),
                scrollBehavior = scrollBehavior,
            )
        },
        contentWindowInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout),
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            if (state.sections.isEmpty()) {
                Text(
                    text = stringResource(CoreR.string.no_downloads),
                    modifier = Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        CollectionGrid(sections = state.sections, innerPadding = innerPadding, onAction = onAction)
    }

    cleanupState.pending?.let { pending ->
        WatchedDownloadsDialog(
            count = pending.size,
            bytes = cleanupState.pendingBytes,
            isDeleting = cleanupState.isDeleting,
            onConfirm = onConfirmCleanup,
            onDismiss = onDismissCleanup,
        )
    }
}

@Composable
private fun WatchedDownloadsDialog(
    count: Int,
    bytes: Long,
    isDeleting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        title = { Text(text = stringResource(CoreR.string.delete_watched_downloads)) },
        text = {
            if (isDeleting) {
                CircularProgressIndicator()
            } else if (count == 0) {
                Text(text = stringResource(CoreR.string.no_watched_downloads))
            } else {
                Text(
                    text =
                        stringResource(
                            CoreR.string.delete_watched_downloads_message,
                            count,
                            Formatter.formatShortFileSize(context, bytes),
                        )
                )
            }
        },
        onDismissRequest = { if (!isDeleting) onDismiss() },
        confirmButton = {
            if (count > 0) {
                TextButton(onClick = onConfirm, enabled = !isDeleting) {
                    Text(text = stringResource(CoreR.string.delete_download))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isDeleting) {
                Text(text = stringResource(CoreR.string.cancel))
            }
        },
    )
}

@PreviewScreenSizes
@Composable
private fun DownloadsScreenLayoutPreview() {
    FindroidTheme {
        DownloadsScreenLayout(
            state =
                CollectionState(
                    sections =
                        listOf(
                            CollectionSection(
                                id = 0,
                                name = UiText.StringResource(CoreR.string.movies_label),
                                items = dummyMovies,
                            ),
                        ),
                ),
            onAction = {},
        )
    }
}
