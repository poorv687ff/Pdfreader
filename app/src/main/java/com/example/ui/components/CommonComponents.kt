package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.EyeCareDeepTint
import com.example.ui.theme.EyeCareWarmBase

/**
 * Applies Dim Light (-5..+5) and Eye Care (0..5) visual overlay directly over PDF page content.
 * Eye Care level 4 matches standard mobile reading-mode warmth; level 5 deepens warmth further.
 */
@Composable
fun ReaderFilterOverlay(
    dimLightLevel: Int,
    eyeCareLevel: Int,
    modifier: Modifier = Modifier
) {
    val dimLevel = dimLightLevel.coerceIn(-5, 5)
    val eyeLevel = eyeCareLevel.coerceIn(0, 5)

    // Left (-5..-1) smoothly dims the page; Right (+1..+5) subtly lifts brightness cleanly
    val dimAlpha = if (dimLevel < 0) (-dimLevel / 5f) * 0.62f else 0f
    val brightAlpha = if (dimLevel > 0) (dimLevel / 5f) * 0.22f else 0f

    // Warm yellow/amber reading mode overlay; level 4 ~= natural phone Eye Care, 5 = extra strong
    val eyeCareColor = when (eyeLevel) {
        0 -> Color.Transparent
        1 -> EyeCareWarmBase.copy(alpha = 0.08f)
        2 -> EyeCareWarmBase.copy(alpha = 0.16f)
        3 -> EyeCareWarmBase.copy(alpha = 0.24f)
        4 -> EyeCareWarmBase.copy(alpha = 0.34f)
        else -> EyeCareDeepTint.copy(alpha = 0.45f)
    }

    Box(modifier = modifier) {
        if (eyeLevel > 0) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(eyeCareColor)
            )
        }
        if (dimAlpha > 0f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = dimAlpha))
            )
        }
        if (brightAlpha > 0f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.White.copy(alpha = brightAlpha))
            )
        }
    }
}

/**
 * Draws a sleek vertical scrollbar indicator on the right edge of a scrollable grid
 * whenever content exceeds the viewport (especially helpful when there are 4–5+ rows).
 */
@Composable
fun Modifier.verticalGridScrollbar(
    gridState: LazyGridState,
    thumbColor: Color,
    trackColor: Color
): Modifier {
    val showScrollbar by remember {
        derivedStateOf {
            val info = gridState.layoutInfo
            info.totalItemsCount > info.visibleItemsInfo.size
        }
    }
    return this.drawWithContent {
        drawContent()
        if (showScrollbar) {
            val info = gridState.layoutInfo
            val total = info.totalItemsCount.coerceAtLeast(1)
            val visible = info.visibleItemsInfo.size.coerceAtLeast(1)
            val firstIdx = gridState.firstVisibleItemIndex

            val padV = 12.dp.toPx()
            val trackHeight = (size.height - padV * 2).coerceAtLeast(40f)
            val barWidth = 5.dp.toPx()
            val barX = size.width - barWidth - 3.dp.toPx()

            drawRoundRect(
                color = trackColor.copy(alpha = 0.35f),
                topLeft = Offset(barX, padV),
                size = Size(barWidth, trackHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )

            val thumbFraction = (visible.toFloat() / total.toFloat()).coerceIn(0.14f, 0.85f)
            val thumbHeight = trackHeight * thumbFraction
            val maxScrollItems = (total - visible).coerceAtLeast(1)
            val scrollFraction = (firstIdx.toFloat() / maxScrollItems.toFloat()).coerceIn(0f, 1f)
            val thumbTop = padV + (trackHeight - thumbHeight) * scrollFraction

            drawRoundRect(
                color = thumbColor.copy(alpha = 0.78f),
                topLeft = Offset(barX, thumbTop),
                size = Size(barWidth, thumbHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

/**
 * Centered slide-up action sheet used for Rename / Delete on both PDFs and Folders,
 * matching the user's request ("bich me slide up hoke aane chaiye, 3 dot ke side box me nhi").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemActionSheet(
    title: String,
    subtitle: String? = null,
    canMoveOutToLibrary: Boolean = false,
    blockedDeleteMessage: String? = null,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onMoveToLibrary: (() -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var step by remember { mutableStateOf(ActionSheetStep.MENU) }
    var renameText by remember(title) { mutableStateOf(title) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outline)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (step) {
                ActionSheetStep.MENU -> {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(8.dp))

                    ActionSheetRow(
                        icon = Icons.Rounded.DriveFileRenameOutline,
                        label = "Rename",
                        tint = MaterialTheme.colorScheme.onSurface,
                        testTag = "sheet_rename_button",
                        onClick = { step = ActionSheetStep.RENAME }
                    )

                    if (canMoveOutToLibrary && onMoveToLibrary != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        ActionSheetRow(
                            icon = Icons.Rounded.DriveFileMove,
                            label = "Move to My Books",
                            tint = MaterialTheme.colorScheme.primary,
                            testTag = "sheet_move_out_button",
                            onClick = {
                                onMoveToLibrary()
                                onDismiss()
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    ActionSheetRow(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "Delete",
                        tint = MaterialTheme.colorScheme.error,
                        testTag = "sheet_delete_button",
                        onClick = {
                            if (blockedDeleteMessage != null) {
                                step = ActionSheetStep.BLOCKED_DELETE
                            } else {
                                step = ActionSheetStep.CONFIRM_DELETE
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                ActionSheetStep.RENAME -> {
                    Text(
                        text = "Rename",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        singleLine = true,
                        label = { Text("New name") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rename_input")
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = { step = ActionSheetStep.MENU },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = {
                                val cleaned = renameText.trim()
                                if (cleaned.isNotEmpty()) {
                                    onRename(cleaned)
                                    onDismiss()
                                }
                            },
                            enabled = renameText.trim().isNotEmpty(),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("rename_save_button")
                        ) {
                            Text("Save")
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                ActionSheetStep.CONFIRM_DELETE -> {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Delete \"$title\"?",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "This action cannot be undone.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = {
                                onDelete()
                                onDismiss()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("confirm_delete_button")
                        ) {
                            Text("Confirm Delete")
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                ActionSheetStep.BLOCKED_DELETE -> {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Cannot Delete Folder",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = blockedDeleteMessage ?: "Remove all PDFs from this folder first.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Got it")
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

private enum class ActionSheetStep {
    MENU,
    RENAME,
    CONFIRM_DELETE,
    BLOCKED_DELETE
}

@Composable
private fun ActionSheetRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = tint
        )
    }
}

/** Slide-up modal for creating a new folder. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddFolderSheet(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "New Folder",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Folder name") },
                placeholder = { Text("e.g. Novels, Study Notes") },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("folder_name_input")
            )
            Spacer(modifier = Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        val cleaned = name.trim()
                        if (cleaned.isNotEmpty()) {
                            onCreate(cleaned)
                            onDismiss()
                        }
                    },
                    enabled = name.trim().isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("create_folder_confirm_button")
                ) {
                    Text("Create")
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
