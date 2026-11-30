package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.components.EmptyStateView
import com.example.ui.theme.DesignTokens
import com.example.ui.viewmodel.VolumeDiagnosticsEvent
import com.example.ui.viewmodel.VolumeDiagnosticsViewModel
import com.example.ui.viewmodel.ZipSlideViewModelFactory

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VolumeDiagnosticsScreen(
    onBack: () -> Unit,
    viewModel: VolumeDiagnosticsViewModel = viewModel(factory = ZipSlideViewModelFactory)
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("Volume Diagnostics") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("diagnostics_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.onEvent(VolumeDiagnosticsEvent.Refresh) },
                        modifier = Modifier.testTag("diagnostics_refresh_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh volumes")
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when {
                state.loading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }

                state.rows.isEmpty() -> {
                    EmptyStateView(
                        icon = Icons.Filled.SdStorage,
                        title = "No Storage Volumes Detected",
                        body = "Grant storage access or attach a drive to inspect volumes."
                    )
                }

                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(DesignTokens.Spacing.md),
                        verticalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.sm),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.rows, key = { it.volume.id }) { row ->
                            val vol = row.volume
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(DesignTokens.Radii.lg),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(DesignTokens.Spacing.md),
                                    verticalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${vol.label} (${vol.id})",
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Text(
                                            text = "${row.zipCount} zips",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }

                                    Text(
                                        text = row.mountPoint,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(DesignTokens.Spacing.xs),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        DiagBadge(
                                            text = if (vol.isMounted) "Mounted" else "Unmounted",
                                            positive = vol.isMounted
                                        )
                                        DiagBadge(
                                            text = if (vol.isReadable) "Readable" else "Unreadable",
                                            positive = vol.isReadable
                                        )
                                        DiagBadge(
                                            text = "Access: ${vol.permissionPath}",
                                            positive = vol.permissionPath != "None"
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { viewModel.onEvent(VolumeDiagnosticsEvent.RescanVolume(vol.id)) },
                                        enabled = !row.rescanning && vol.isMounted && vol.isReadable,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("rescan_volume_${vol.id}")
                                    ) {
                                        if (row.rescanning) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("Rescanning…")
                                        } else {
                                            Icon(Icons.Filled.Refresh, contentDescription = null)
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("Rescan this volume")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagBadge(text: String, positive: Boolean) {
    Surface(
        color = if (positive) {
            DesignTokens.Colors.EmeraldMounted.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
        },
        shape = RoundedCornerShape(DesignTokens.Radii.sm)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (positive) DesignTokens.Colors.EmeraldMounted else MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
