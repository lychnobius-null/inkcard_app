package app.inkcard.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothConnected
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.inkcard.R
import app.inkcard.ble.LinkState
import app.inkcard.card.CardManager
import app.inkcard.data.CardEntity
import app.inkcard.data.HistoryEntity
import app.inkcard.describe
import app.inkcard.protocol.CardFormat
import app.inkcard.protocol.ColorType
import app.inkcard.ui.common.CardImage
import app.inkcard.ui.common.ThumbnailShape
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val LOW_BATTERY = 20

fun formatTime(millis: Long): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
    .format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

/**
 * Full-screen single-page showcase for the active card (non-scrollable):
 * maximizes the card preview image area and displays only status, battery, color type, updated time,
 * primary actions and a button to open full hardware details in [CardDetailsDialog].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardStatus(
    card: CardEntity,
    link: LinkState,
    lastShown: HistoryEntity?,
    immediateThumbnail: (Long) -> File?,
    resolveThumbnail: suspend (HistoryEntity) -> File,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenHistory: (Long) -> Unit,
    onShowDetails: () -> Unit,
    onConnectOther: () -> Unit,
    onRename: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mine = when (link) {
        is LinkState.Connecting -> link.address.equals(card.address, true)
        is LinkState.Connected -> link.address.equals(card.address, true)
        is LinkState.Failed -> link.address.equals(card.address, true)
        LinkState.Idle -> false
    }
    val state = if (mine) link else LinkState.Idle
    val colorType = card.colorTypeCode?.let(ColorType::fromCode)
    val unsupported = card.width != null && card.height != null &&
        colorType != null && !CardFormat(card.width!!, card.height!!, colorType).isSupported

    Column(
        modifier = modifier.padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Fill all remaining vertical space so the card preview dominates the single-screen layout.
        HeroCardPreview(
            card = card,
            lastShown = lastShown,
            immediateThumbnail = immediateThumbnail,
            resolveThumbnail = resolveThumbnail,
            onOpenHistory = onOpenHistory,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp),
        )

        Spacer(Modifier.height(10.dp))

        Text(
            text = card.name,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(8.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LinkStatusPill(state)
            card.battery?.let { BatteryPill(it) }
            colorType?.let { ColorTypePill(it.colorCount) }
        }

        val subtitle = when {
            state is LinkState.Failed -> LocalContext.current.describe(state.error) to true
            unsupported -> stringResource(R.string.card_unsupported) to true
            card.infoUpdatedAt != null -> stringResource(R.string.card_updated, formatTime(card.infoUpdatedAt!!)) to false
            card.width == null || card.height == null -> stringResource(R.string.card_never_updated) to false
            else -> null
        }
        if (subtitle != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle.first,
                style = MaterialTheme.typography.bodySmall,
                color = if (subtitle.second) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(Modifier.height(12.dp))

        val compactButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state is LinkState.Connected) {
                OutlinedButton(onClick = onDisconnect, contentPadding = compactButtonPadding) {
                    Text(stringResource(R.string.card_disconnect), maxLines = 1)
                }
            }
            Button(onClick = onRefresh, enabled = state !is LinkState.Connecting, contentPadding = compactButtonPadding) {
                Text(stringResource(if (state is LinkState.Connected) R.string.card_refresh else R.string.card_connect), maxLines = 1)
            }
            FilledTonalButton(onClick = onShowDetails, contentPadding = compactButtonPadding) {
                Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.card_details), maxLines = 1)
            }
        }

        Spacer(Modifier.height(2.dp))

        val compactTextPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextButton(onClick = onConnectOther, contentPadding = compactTextPadding) {
                Text(stringResource(R.string.card_connect_other), maxLines = 1)
            }
            TextButton(onClick = onRename, contentPadding = compactTextPadding) {
                Text(stringResource(R.string.card_rename), maxLines = 1)
            }
            TextButton(
                onClick = onRemove,
                contentPadding = compactTextPadding,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(R.string.card_remove), maxLines = 1)
            }
        }
    }
}

@Composable
private fun HeroCardPreview(
    card: CardEntity,
    lastShown: HistoryEntity?,
    immediateThumbnail: (Long) -> File?,
    resolveThumbnail: suspend (HistoryEntity) -> File,
    onOpenHistory: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardW = lastShown?.cardW ?: card.width ?: CardManager.DEFAULT_WIDTH
    val cardH = lastShown?.cardH ?: card.height ?: CardManager.DEFAULT_HEIGHT
    val ratio = cardW.toFloat() / cardH.coerceAtLeast(1)

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val widthFromHeight = maxHeight * ratio
        val fitWidth = if (widthFromHeight <= maxWidth) widthFromHeight else maxWidth
        val fitHeight = fitWidth / ratio

        if (lastShown != null) {
            val thumb by produceState(
                initialValue = immediateThumbnail(lastShown.id),
                key1 = lastShown.id,
                key2 = lastShown.editParams,
                key3 = lastShown.sizeBytes,
            ) {
                value = resolveThumbnail(lastShown)
            }
            CardImage(
                file = thumb,
                width = cardW,
                height = cardH,
                modifier = Modifier
                    .width(fitWidth)
                    .clip(ThumbnailShape)
                    .clickable { onOpenHistory(lastShown.id) },
                shape = ThumbnailShape,
                smooth = true,
            )
        } else {
            Box(
                modifier = Modifier
                    .width(fitWidth)
                    .height(fitHeight)
                    .clip(ThumbnailShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow, ThumbnailShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, ThumbnailShape)
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.card_nothing_shown),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun LinkStatusPill(state: LinkState) {
    val container = when (state) {
        is LinkState.Connected -> MaterialTheme.colorScheme.primaryContainer
        is LinkState.Failed -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = when (state) {
        is LinkState.Connected -> MaterialTheme.colorScheme.onPrimaryContainer
        is LinkState.Failed -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = CircleShape, color = container) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            when (state) {
                LinkState.Idle -> {
                    Icon(Icons.Outlined.Bluetooth, null, tint = content, modifier = Modifier.size(15.dp))
                    Text(stringResource(R.string.card_status_idle), style = MaterialTheme.typography.labelMedium, color = content)
                }
                is LinkState.Connecting -> {
                    CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp, color = content)
                    Text(stringResource(R.string.card_status_connecting), style = MaterialTheme.typography.labelMedium, color = content)
                }
                is LinkState.Connected -> {
                    Icon(Icons.Outlined.BluetoothConnected, null, tint = content, modifier = Modifier.size(15.dp))
                    Text(stringResource(R.string.card_status_connected), style = MaterialTheme.typography.labelMedium, color = content)
                }
                is LinkState.Failed -> {
                    Icon(Icons.Outlined.ErrorOutline, null, tint = content, modifier = Modifier.size(15.dp))
                    Text(stringResource(R.string.card_status_idle), style = MaterialTheme.typography.labelMedium, color = content)
                }
            }
        }
    }
}

@Composable
private fun BatteryPill(battery: Int) {
    val low = battery < LOW_BATTERY
    val container = if (low) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val content = if (low) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = CircleShape, color = container) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                if (low) Icons.Outlined.BatteryAlert else Icons.Outlined.BatteryStd,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(15.dp),
            )
            Text(stringResource(R.string.card_battery, battery), style = MaterialTheme.typography.labelMedium, color = content)
        }
    }
}

@Composable
private fun ColorTypePill(colorCount: Int) {
    val content = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(Icons.Outlined.Palette, contentDescription = null, tint = content, modifier = Modifier.size(15.dp))
            Text(stringResource(R.string.card_colors, colorCount), style = MaterialTheme.typography.labelMedium, color = content)
        }
    }
}

@Composable
fun CardDetailsDialog(
    card: CardEntity,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val unknown = stringResource(R.string.card_detail_unknown)
    val chipLabel = when (val code = card.chipType) {
        null -> unknown
        0xFF -> stringResource(R.string.card_detail_chip_telink, code)
        else -> stringResource(R.string.card_detail_chip_code, code, code)
    }
    val screenLabel = when (card.screenType) {
        1 -> stringResource(R.string.card_detail_screen_single)
        2 -> stringResource(R.string.card_detail_screen_dual)
        null -> unknown
        else -> card.screenType.toString()
    }
    val colorLabel = card.colorTypeCode?.let(ColorType::fromCode)
        ?.let { stringResource(R.string.card_colors, it.colorCount) } ?: unknown
    val resolutionLabel = if (card.width != null && card.height != null) {
        stringResource(R.string.card_resolution, card.width!!, card.height!!)
    } else unknown
    val packetLabel = card.packetContentBytes?.let { stringResource(R.string.card_detail_bytes, it) } ?: unknown
    val fastSendLabel = when (card.fastSendMode) {
        true -> stringResource(R.string.card_detail_supported)
        false -> stringResource(R.string.card_detail_unsupported)
        null -> unknown
    }
    val batteryLabel = card.battery?.let { "$it%" } ?: unknown

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.card_details)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DetailRow(stringResource(R.string.card_detail_name), card.name)
                DetailRow(stringResource(R.string.card_detail_mac), card.address)
                DetailRow(stringResource(R.string.card_detail_chip), chipLabel)
                DetailRow(stringResource(R.string.card_detail_sw_version), card.softwareVersion ?: unknown)
                card.hardwareVersion?.let { DetailRow(stringResource(R.string.card_detail_hw_version), it) }
                card.productModel?.let { DetailRow(stringResource(R.string.card_detail_model), it) }
                DetailRow(stringResource(R.string.card_detail_screen_type), screenLabel)
                DetailRow(stringResource(R.string.card_detail_resolution), resolutionLabel)
                DetailRow(stringResource(R.string.card_detail_colors), colorLabel)
                DetailRow(stringResource(R.string.card_detail_packet_bytes), packetLabel)
                DetailRow(stringResource(R.string.card_detail_fast_send), fastSendLabel)
                DetailRow(stringResource(R.string.card_detail_battery), batteryLabel)
                card.infoUpdatedAt?.let { DetailRow(stringResource(R.string.card_detail_updated), formatTime(it)) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) }
        },
        dismissButton = {
            TextButton(onClick = onRefresh) { Text(stringResource(R.string.card_refresh)) }
        },
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.card_rename)) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String?, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = text?.let { { Text(it) } },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
