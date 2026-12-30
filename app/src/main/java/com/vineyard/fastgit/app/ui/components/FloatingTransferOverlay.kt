package com.vineyard.fastgit.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vineyard.fastgit.app.services.TransferForegroundService
import com.vineyard.fastgit.app.ui.theme.GhErrorRed
import com.vineyard.fastgit.app.ui.theme.GhSuccessGreen
import com.vineyard.fastgit.app.utils.TransferStateHolder
import com.vineyard.fastgit.app.utils.TransferType
import kotlin.math.roundToInt

@Composable
fun FloatingTransferOverlay() {
    val context = LocalContext.current
    val transferState by TransferStateHolder.state.collectAsState()

    var bubbleOffsetX by remember { mutableStateOf<Float?>(null) }
    var bubbleOffsetY by remember { mutableStateOf<Float?>(null) }

    // Auto-close automatically once transfer completes or is cancelled
    if (!transferState.isActive) return

    val accentColor = when (transferState.type) {
        TransferType.DOWNLOAD_ARTIFACT -> GhSuccessGreen
        TransferType.UPLOAD_ZIP -> MaterialTheme.colorScheme.primary
        TransferType.UPLOAD_FILE -> MaterialTheme.colorScheme.primary
        TransferType.IMPORT_REPO -> MaterialTheme.colorScheme.primary
    }

    val transferIcon = when (transferState.type) {
        TransferType.IMPORT_REPO -> Icons.Default.CloudDownload
        TransferType.UPLOAD_ZIP -> Icons.Default.FolderZip
        TransferType.UPLOAD_FILE -> Icons.Default.CloudUpload
        TransferType.DOWNLOAD_ARTIFACT -> Icons.Default.Download
    }

    if (!transferState.isMinimized) {
        Dialog(
            onDismissRequest = { TransferStateHolder.minimize() },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.90f)
                    .wrapContentHeight(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    // Minimize Icon Button at upper-right corner
                    IconButton(
                        onClick = { TransferStateHolder.minimize() },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = "Minimize to Floating Bubble",
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = transferIcon,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(34.dp)
                        )

                        Text(
                            text = transferState.title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Text(
                            text = transferState.subtitle,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                            lineHeight = 18.sp,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(2.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val labelText = if (transferState.total > 0) {
                                "Processing (${transferState.current}/${transferState.total}): ${transferState.step}"
                            } else {
                                transferState.step
                            }

                            Text(
                                text = labelText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )

                            if (!transferState.isIndeterminate) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${(transferState.progress * 100).toInt()}%",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor
                                )
                            }
                        }

                        if (transferState.isIndeterminate) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = accentColor,
                                trackColor = accentColor.copy(alpha = 0.2f)
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { transferState.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = accentColor,
                                trackColor = accentColor.copy(alpha = 0.2f)
                            )
                        }

                        if (transferState.canCancel) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = {
                                        TransferForegroundService.cancelActiveTransfer(context)
                                    }
                                ) {
                                    Text(
                                        text = "Cancel",
                                        fontWeight = FontWeight.SemiBold,
                                        color = GhErrorRed
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        // Minimized Draggable Floating Progress Bubble (matching LiveLogConsoleOverlay pattern)
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val bubbleSizeDp = 58.dp
            val bubbleSizePx = with(density) { bubbleSizeDp.toPx() }
            val edgeMarginPx = with(density) { 16.dp.toPx() }

            val topInsetPx = WindowInsets.systemBars.getTop(density).toFloat()
            val bottomInsetPx = WindowInsets.systemBars.getBottom(density).toFloat()

            val maxWidthPx = with(density) { maxWidth.toPx() }
            val maxHeightPx = with(density) { maxHeight.toPx() }

            val minX = edgeMarginPx
            val maxX = (maxWidthPx - bubbleSizePx - edgeMarginPx).coerceAtLeast(minX)
            val minY = topInsetPx + edgeMarginPx
            val maxY = (maxHeightPx - bubbleSizePx - bottomInsetPx - edgeMarginPx).coerceAtLeast(minY)

            // Default position sits cleanly above the bottom-right log button so the two circles don't overlap
            val defaultX = maxX
            val defaultY = (maxY - with(density) { 160.dp.toPx() }).coerceIn(minY, maxY)

            val currentX = (bubbleOffsetX ?: defaultX).coerceIn(minX, maxX)
            val currentY = (bubbleOffsetY ?: defaultY).coerceIn(minY, maxY)

            Surface(
                modifier = Modifier
                    .offset { IntOffset(currentX.roundToInt(), currentY.roundToInt()) }
                    .size(bubbleSizeDp)
                    .shadow(elevation = 8.dp, shape = CircleShape)
                    .clip(CircleShape)
                    .pointerInput(minX, maxX, minY, maxY) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            val nextX = ((bubbleOffsetX ?: defaultX) + dragAmount.x).coerceIn(minX, maxX)
                            val nextY = ((bubbleOffsetY ?: defaultY) + dragAmount.y).coerceIn(minY, maxY)
                            bubbleOffsetX = nextX
                            bubbleOffsetY = nextY
                        }
                    }
                    .clickable { TransferStateHolder.maximize() },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (transferState.isIndeterminate) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(bubbleSizeDp - 4.dp),
                            color = accentColor,
                            trackColor = accentColor.copy(alpha = 0.2f),
                            strokeWidth = 3.dp
                        )
                    } else {
                        CircularProgressIndicator(
                            progress = { transferState.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.size(bubbleSizeDp - 4.dp),
                            color = accentColor,
                            trackColor = accentColor.copy(alpha = 0.2f),
                            strokeWidth = 3.dp
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = transferIcon,
                            contentDescription = "Expand Transfer Progress",
                            tint = accentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        if (!transferState.isIndeterminate) {
                            Text(
                                text = "${(transferState.progress * 100).toInt()}%",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}