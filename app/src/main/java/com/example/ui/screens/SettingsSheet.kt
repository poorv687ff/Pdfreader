package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.RemoveRedEye
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.cloud.GoogleSignInButton
import com.example.data.model.AppSettings
import com.example.data.model.ReadingType
import com.example.data.model.ThemeMode
import com.example.ui.components.ReaderFilterOverlay
import com.example.ui.theme.LoraSerif
import com.example.ui.viewmodel.CloudSyncUiState
import kotlin.math.roundToInt

/**
 * Full-screen slide-up Settings screen matching every requested detail:
 * - Top-left `<` Back icon
 * - Dim Light slider (-5 .. Normal .. +5)
 * - Eye Care slider (0 .. 5; stop 4 matches phone eye-care warmth, stop 5 boosts further)
 * - Holding/dragging EITHER slider smoothly slides the lower controls down to reveal a white
 *   sample PDF page containing a poem in serif font showing live Dim Light + Eye Care effect!
 *   Releasing smoothly slides the controls back up.
 * - Reading Type: Vertical / Book (default Book)
 * - Colour Mode: Light / Dark
 */
@Composable
fun SettingsScreen(
    settings: AppSettings,
    cloudSyncState: CloudSyncUiState = CloudSyncUiState(),
    onDimLightChange: (Int) -> Unit,
    onEyeCareChange: (Int) -> Unit,
    onReadingTypeChange: (ReadingType) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onGoogleSignInClick: () -> Unit = {},
    onSyncNowClick: () -> Unit = {},
    onSignOutClick: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val dimInteraction = remember { MutableInteractionSource() }
    val dimPressed by dimInteraction.collectIsPressedAsState()
    val dimDragged by dimInteraction.collectIsDraggedAsState()

    val eyeInteraction = remember { MutableInteractionSource() }
    val eyePressed by eyeInteraction.collectIsPressedAsState()
    val eyeDragged by eyeInteraction.collectIsDraggedAsState()

    val isPreviewingFilter = dimPressed || dimDragged || eyePressed || eyeDragged

    // Controls smoothly drag down while holding Dim Light or Eye Care bar to reveal sample PDF poem page!
    val lowerSectionOffsetY by animateDpAsState(
        targetValue = if (isPreviewingFilter) 260.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 320f),
        label = "settings_controls_slide"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Sample white PDF poem page revealed underneath when holding Dim Light or Eye Care slider!
        AnimatedVisibility(
            visible = isPreviewingFilter,
            enter = fadeIn() + slideInVertically { -it / 4 },
            exit = fadeOut() + slideOutVertically { -it / 4 },
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(top = 64.dp, bottom = 12.dp)
        ) {
            SamplePoemPreviewPage(
                dimLightLevel = settings.dimLightLevel,
                eyeCareLevel = settings.eyeCareLevel
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState(), enabled = !isPreviewingFilter)
        ) {
            // Top bar with Back icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. DIM LIGHT (-5 .. Normal .. +5)
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (isPreviewingFilter) 0.96f else 1f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                ) {
                    Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BrightnessMedium,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Dim Light",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = when {
                                    settings.dimLightLevel == 0 -> "Normal"
                                    settings.dimLightLevel < 0 -> "${settings.dimLightLevel}"
                                    else -> "+${settings.dimLightLevel}"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Slider(
                            value = settings.dimLightLevel.toFloat(),
                            onValueChange = { onDimLightChange(it.roundToInt().coerceIn(-5, 5)) },
                            valueRange = -5f..5f,
                            steps = 9, // -5,-4,-3,-2,-1,0,+1,+2,+3,+4,+5 (11 points total)
                            interactionSource = dimInteraction,
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("dim_light_slider")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Dim (-5)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Normal", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurface)
                            Text("Bright (+5)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // 2. EYE CARE (0 .. 5, left = off, 4 = phone reading mode level, 5 = extra warm)
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (isPreviewingFilter) 0.96f else 1f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                ) {
                    Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RemoveRedEye,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Eye Care",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (settings.eyeCareLevel == 0) "Off" else "Level ${settings.eyeCareLevel}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Slider(
                            value = settings.eyeCareLevel.toFloat(),
                            onValueChange = { onEyeCareChange(it.roundToInt().coerceIn(0, 5)) },
                            valueRange = 0f..5f,
                            steps = 4, // 0, 1, 2, 3, 4, 5
                            interactionSource = eyeInteraction,
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.secondary,
                                activeTrackColor = MaterialTheme.colorScheme.secondary,
                                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("eye_care_slider")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Off", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Reading (4)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Max (5)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // Lower controls smoothly slide down while holding Dim Light / Eye Care bar!
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(y = lowerSectionOffsetY),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // 3. READING TYPE (Vertical / Book, default Book)
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                            Text(
                                text = "Reading Type",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                SelectableOptionBox(
                                    label = "Vertical",
                                    icon = Icons.Rounded.ViewAgenda,
                                    selected = settings.readingType == ReadingType.VERTICAL,
                                    testTag = "reading_type_vertical",
                                    modifier = Modifier.weight(1f),
                                    onClick = { onReadingTypeChange(ReadingType.VERTICAL) }
                                )
                                SelectableOptionBox(
                                    label = "Book",
                                    icon = Icons.AutoMirrored.Rounded.MenuBook,
                                    selected = settings.readingType == ReadingType.BOOK,
                                    testTag = "reading_type_book",
                                    modifier = Modifier.weight(1f),
                                    onClick = { onReadingTypeChange(ReadingType.BOOK) }
                                )
                            }
                        }
                    }

                    // 4. COLOUR MODE (Light / Dark)
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                            Text(
                                text = "Colour Mode",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                SelectableOptionBox(
                                    label = "Light",
                                    icon = Icons.Rounded.LightMode,
                                    selected = settings.themeMode == ThemeMode.LIGHT,
                                    testTag = "theme_light_button",
                                    modifier = Modifier.weight(1f),
                                    onClick = { onThemeModeChange(ThemeMode.LIGHT) }
                                )
                                SelectableOptionBox(
                                    label = "Dark",
                                    icon = Icons.Rounded.DarkMode,
                                    selected = settings.themeMode == ThemeMode.DARK,
                                    testTag = "theme_dark_button",
                                    modifier = Modifier.weight(1f),
                                    onClick = { onThemeModeChange(ThemeMode.DARK) }
                                )
                            }
                        }
                    }

                    // 5. CLOUD ACCOUNT & SYNC (Google Sign-In + Firestore)
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (cloudSyncState.isSignedIn) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                                    contentDescription = "Cloud sync status",
                                    tint = if (cloudSyncState.isSignedIn) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Cloud Sync",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                if (cloudSyncState.isSyncing) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                Text(
                                    text = cloudSyncState.statusText,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (cloudSyncState.isSignedIn) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            if (!cloudSyncState.isSignedIn) {
                                Text(
                                    text = "Sign in with Google to back up your reading progress, bookmarks, and reader preferences.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                GoogleSignInButton(
                                    isLoading = cloudSyncState.isSigningIn,
                                    onClick = onGoogleSignInClick
                                )
                            } else {
                                Text(
                                    text = cloudSyncState.displayName?.takeIf { it.isNotBlank() } ?: "Google Account",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                cloudSyncState.email?.takeIf { it.isNotBlank() }?.let { email ->
                                    Text(
                                        text = email,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = onSyncNowClick,
                                        enabled = !cloudSyncState.isSyncing,
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("cloud_sync_now_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Sync,
                                            contentDescription = "Sync now",
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Sync Now", style = MaterialTheme.typography.labelLarge)
                                    }
                                    OutlinedButton(
                                        onClick = onSignOutClick,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("google_sign_out_button")
                                    ) {
                                        Text("Sign out", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }

                            cloudSyncState.errorMessage?.takeIf { it.isNotBlank() }?.let { error ->
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }

                    // Helpful subtle hint so users immediately discover live hold-to-preview
                    Text(
                        text = "Tip: Hold and slide Dim Light or Eye Care to preview how PDF pages will look.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                }
            }
        }
    }
}

@Composable
private fun SelectableOptionBox(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
            .height(68.dp)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline,
                shape = RoundedCornerShape(16.dp)
            )
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * Crisp white sample PDF page showing a serene literary poem in Lora serif font,
 * overlaid with the live Dim Light + Eye Care filter while user drags sliders.
 */
@Composable
private fun SamplePoemPreviewPage(
    dimLightLevel: Int,
    eyeCareLevel: Int
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 10.dp,
        color = Color.White,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFFDCDFE5), RoundedCornerShape(16.dp))
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp, vertical = 30.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "PDF PAGE PREVIEW",
                    fontSize = 10.sp,
                    letterSpacing = 1.6.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF7D8594)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "The Turning Page",
                    fontFamily = LoraSerif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = Color(0xFF191C22)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Between the quiet margins bright,\n" +
                        "A lantern wakes in amber light.\n" +
                        "Each folded leaf begins to sway,\n" +
                        "And carries every thought away.\n\n" +
                        "No hurry shakes the steady line,\n" +
                        "Just paper soft and ink refined—\n" +
                        "Turn once again, and watch the night\n" +
                        "Rest gently in your reading light.",
                    fontFamily = LoraSerif,
                    fontStyle = FontStyle.Normal,
                    fontSize = 14.sp,
                    lineHeight = 23.sp,
                    textAlign = TextAlign.Center,
                    color = Color(0xFF282C35)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "— Page 14 —",
                    fontFamily = LoraSerif,
                    fontSize = 12.sp,
                    color = Color(0xFF6B7280)
                )
            }

            // Live Dim Light + Eye Care filter overlay!
            ReaderFilterOverlay(
                dimLightLevel = dimLightLevel,
                eyeCareLevel = eyeCareLevel,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}
