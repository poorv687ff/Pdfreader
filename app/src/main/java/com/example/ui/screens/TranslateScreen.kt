package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.pdf.TranslationJob
import com.example.data.pdf.TranslationJobStatus

/**
 * Monochrome Google Translate–style two-panel icon tinted seamlessly with MaterialTheme.
 */
val MonochromeTranslateIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonochromeTranslate",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12.87f, 15.07f)
            lineTo(10.33f, 12.56f)
            lineTo(10.36f, 12.53f)
            curveTo(12.1f, 10.59f, 13.34f, 8.36f, 14.07f, 6f)
            lineTo(17f, 6f)
            lineTo(17f, 4f)
            lineTo(10f, 4f)
            lineTo(10f, 2f)
            lineTo(8f, 2f)
            lineTo(8f, 4f)
            lineTo(1f, 4f)
            lineTo(1f, 5.99f)
            lineTo(12.17f, 5.99f)
            curveTo(11.5f, 7.92f, 10.44f, 9.75f, 9f, 11.35f)
            curveTo(8.07f, 10.32f, 7.3f, 9.19f, 6.69f, 8f)
            lineTo(4.69f, 8f)
            curveTo(5.42f, 9.63f, 6.42f, 11.17f, 7.67f, 12.56f)
            lineTo(2.58f, 17.58f)
            lineTo(4f, 19f)
            lineTo(9f, 14f)
            lineTo(12.11f, 17.11f)
            lineTo(12.87f, 15.07f)
            close()
            moveTo(18.5f, 10f)
            lineTo(16.5f, 10f)
            lineTo(12f, 22f)
            lineTo(14f, 22f)
            lineTo(15.12f, 19f)
            lineTo(19.87f, 19f)
            lineTo(21f, 22f)
            lineTo(23f, 22f)
            lineTo(18.5f, 10f)
            close()
            moveTo(15.88f, 17f)
            lineTo(17.5f, 12.67f)
            lineTo(19.12f, 17f)
            lineTo(15.88f, 17f)
            close()
        }
    }.build()
}

@Composable
fun TranslateScreen(
    jobs: List<TranslationJob>,
    onSelectPdfClick: () -> Unit,
    onPauseJob: (String) -> Unit,
    onResumeJob: (String) -> Unit,
    onCancelJob: (String) -> Unit,
    onDismissCompleted: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeOrPaused = jobs.filter {
        it.status == TranslationJobStatus.RUNNING ||
            it.status == TranslationJobStatus.PAUSED ||
            it.status == TranslationJobStatus.FAILED
    }
    val queued = jobs.filter { it.status == TranslationJobStatus.QUEUED }
    val completed = jobs.filter { it.status == TranslationJobStatus.COMPLETED }.reversed()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (jobs.isEmpty()) Arrangement.Center else Arrangement.spacedBy(12.dp)
    ) {
        item(key = "header") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(if (jobs.isEmpty()) 84.dp else 64.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = MonochromeTranslateIcon,
                            contentDescription = "Translate PDF to Hindi",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(if (jobs.isEmpty()) 42.dp else 32.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(if (jobs.isEmpty()) 18.dp else 12.dp))

                Text(
                    text = "Google Translate PDF",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Natural everyday Hindi keeping exact pages, images, colors, and paragraph gaps. Story names, ranks, and monsters stay in English.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "Runs in the background & auto-resumes from the exact saved page even after closing the app or restarting your phone.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center
                )

                if (jobs.isEmpty()) {
                    Spacer(modifier = Modifier.height(24.dp))
                } else {
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }

        // Running / Paused / Failed cards first
        items(items = activeOrPaused, key = { it.jobId }) { job ->
            TranslationJobCard(
                job = job,
                onPause = { onPauseJob(job.jobId) },
                onResume = { onResumeJob(job.jobId) },
                onCancel = { onCancelJob(job.jobId) },
                onDismiss = { onDismissCompleted(job.jobId) }
            )
        }

        // Always-visible "Add / Upload another PDF" button right below active translation!
        item(key = "add_pdf_button") {
            Button(
                onClick = onSelectPdfClick,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("select_pdf_translate_button")
            ) {
                Icon(
                    imageVector = if (jobs.isEmpty()) MonochromeTranslateIcon else Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = if (jobs.isEmpty()) {
                        "Select PDF to Translate (EN → HI)"
                    } else {
                        "Add Another PDF to Queue"
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }

        // Queued PDFs waiting in line
        if (queued.isNotEmpty()) {
            item(key = "queue_heading") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Queue (${queued.size})",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            items(items = queued, key = { it.jobId }) { job ->
                TranslationJobCard(
                    job = job,
                    onPause = { onPauseJob(job.jobId) },
                    onResume = { onResumeJob(job.jobId) },
                    onCancel = { onCancelJob(job.jobId) },
                    onDismiss = { onDismissCompleted(job.jobId) }
                )
            }
        }

        // Recently completed Hindi PDFs
        if (completed.isNotEmpty()) {
            item(key = "completed_heading") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Finished (${completed.size})",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            items(items = completed, key = { it.jobId }) { job ->
                TranslationJobCard(
                    job = job,
                    onPause = { onPauseJob(job.jobId) },
                    onResume = { onResumeJob(job.jobId) },
                    onCancel = { onCancelJob(job.jobId) },
                    onDismiss = { onDismissCompleted(job.jobId) }
                )
            }
        }
    }
}

@Composable
private fun TranslationJobCard(
    job: TranslationJob,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val borderColor = when (job.status) {
        TranslationJobStatus.RUNNING -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        TranslationJobStatus.FAILED -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
        TranslationJobStatus.COMPLETED -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    val containerColor = when (job.status) {
        TranslationJobStatus.COMPLETED -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        TranslationJobStatus.FAILED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.surfaceContainer
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
            .testTag("translation_job_card_${job.jobId}")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (job.status) {
                    TranslationJobStatus.COMPLETED -> Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Completed",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    TranslationJobStatus.FAILED -> Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = "Failed",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                    TranslationJobStatus.QUEUED -> Icon(
                        imageVector = Icons.Rounded.HourglassTop,
                        contentDescription = "Queued",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    else -> Icon(
                        imageVector = MonochromeTranslateIcon,
                        contentDescription = "Translating",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (job.status == TranslationJobStatus.COMPLETED) {
                            job.completedHindiTitle ?: job.sourceTitle
                        } else {
                            job.sourceTitle
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when (job.status) {
                            TranslationJobStatus.COMPLETED -> "Saved in My Books"
                            TranslationJobStatus.QUEUED -> "${job.totalPages} pages • Waiting in queue"
                            TranslationJobStatus.PAUSED -> "Paused at page ${job.completedPages} / ${job.totalPages}"
                            TranslationJobStatus.FAILED -> job.errorMessage ?: "Paused — tap Resume"
                            TranslationJobStatus.RUNNING -> job.detail
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (job.status == TranslationJobStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (job.status == TranslationJobStatus.RUNNING || job.status == TranslationJobStatus.PAUSED) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${job.progressPercent}%",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                } else if (job.status == TranslationJobStatus.COMPLETED) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("dismiss_job_${job.jobId}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss finished item",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (job.status == TranslationJobStatus.QUEUED) {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("cancel_job_${job.jobId}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Remove from queue",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (job.status == TranslationJobStatus.RUNNING || job.status == TranslationJobStatus.PAUSED) {
                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { (job.progressPercent / 100f).coerceIn(0f, 1f) },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val etaText = if (job.status == TranslationJobStatus.RUNNING && job.etaSeconds > 0) {
                        "~${formatEta(job.etaSeconds)} left"
                    } else {
                        "Saved: ${job.completedPages}/${job.totalPages} pages"
                    }
                    Text(
                        text = etaText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (job.status == TranslationJobStatus.RUNNING) {
                            OutlinedButton(
                                onClick = onPause,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("pause_job_${job.jobId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Pause,
                                    contentDescription = "Pause translation",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Pause")
                            }
                        } else {
                            Button(
                                onClick = onResume,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("resume_job_${job.jobId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Resume translation",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Resume")
                            }
                        }

                        OutlinedButton(
                            onClick = onCancel,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("cancel_job_${job.jobId}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cancel translation",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Cancel")
                        }
                    }
                }
            } else if (job.status == TranslationJobStatus.FAILED) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("cancel_job_${job.jobId}")
                    ) {
                        Text("Remove")
                    }
                    Button(
                        onClick = onResume,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("resume_job_${job.jobId}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Resume translation",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Resume")
                    }
                }
            }
        }
    }
}

private fun formatEta(seconds: Int): String {
    return if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"
}
