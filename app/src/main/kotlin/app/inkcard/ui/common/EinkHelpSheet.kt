package app.inkcard.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.inkcard.R
import app.inkcard.protocol.PaletteProfile

/** Topics shown in [EinkHelpSheet]. */
enum class EinkHelpTopic(val labelRes: Int) {
    DITHER(R.string.editor_dither),
    PALETTE(R.string.editor_palette),
    COLOR_MATCH(R.string.editor_color_match),
}

/** Compact help icon button placed next to e-ink specific settings in the Editor and Settings screens. */
@Composable
fun HelpIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = stringResource(R.string.help_open),
) {
    IconButton(onClick = onClick, modifier = modifier.size(32.dp)) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Bottom sheet explaining e-ink dithering algorithms, calibrated palettes and color matching metrics. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EinkHelpSheet(
    initialTopic: EinkHelpTopic,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var topic by rememberSaveable(initialTopic) { mutableStateOf(initialTopic) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        val scrollState = rememberScrollState()
        LaunchedEffect(topic) { scrollState.scrollTo(0) }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.eink_help_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_done))
                }
            }
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                EinkHelpTopic.entries.forEachIndexed { index, t ->
                    SegmentedButton(
                        selected = topic == t,
                        onClick = { topic = t },
                        shape = SegmentedButtonDefaults.itemShape(index, EinkHelpTopic.entries.size),
                        icon = {},
                        label = { Text(stringResource(t.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (topic) {
                    EinkHelpTopic.DITHER -> DitherHelpContent()
                    EinkHelpTopic.PALETTE -> PaletteHelpContent()
                    EinkHelpTopic.COLOR_MATCH -> ColorMatchHelpContent()
                }
            }
        }
    }
}

@Composable
private fun DitherHelpContent() {
    OverviewText(stringResource(R.string.help_dither_overview))
    HelpItemCard(stringResource(R.string.dither_none), stringResource(R.string.help_dither_none_desc))
    HelpItemCard(stringResource(R.string.dither_fs), stringResource(R.string.help_dither_fs_desc))
    HelpItemCard(stringResource(R.string.dither_atkinson), stringResource(R.string.help_dither_atkinson_desc))
    HelpItemCard(stringResource(R.string.dither_bayer), stringResource(R.string.help_dither_bayer_desc))
    HelpItemCard(stringResource(R.string.dither_blue_noise), stringResource(R.string.help_dither_blue_noise_desc))
    ExtraOptionsHeading()
    HelpItemCard(stringResource(R.string.editor_serpentine), stringResource(R.string.help_dither_serpentine_desc))
    HelpItemCard(stringResource(R.string.editor_protect_text), stringResource(R.string.help_dither_protect_text_desc))
}

@Composable
private fun PaletteHelpContent() {
    OverviewText(stringResource(R.string.help_palette_overview))
    HelpItemCard(
        title = stringResource(R.string.palette_pure),
        body = stringResource(R.string.help_palette_pure_desc),
        swatches = PaletteProfile.PURE.rgb,
    )
    HelpItemCard(
        title = stringResource(R.string.palette_spectra6_vivid),
        body = stringResource(R.string.help_palette_spectra6_vivid_desc),
        swatches = PaletteProfile.SPECTRA6_VIVID.rgb,
    )
    HelpItemCard(
        title = stringResource(R.string.palette_spectra6),
        body = stringResource(R.string.help_palette_spectra6_desc),
        swatches = PaletteProfile.SPECTRA6.rgb,
    )
    ExtraOptionsHeading()
    HelpItemCard(stringResource(R.string.editor_simulate_eink), stringResource(R.string.help_palette_simulate_desc))
}

@Composable
private fun ColorMatchHelpContent() {
    OverviewText(stringResource(R.string.help_match_overview))
    HelpItemCard(stringResource(R.string.match_rgb), stringResource(R.string.help_match_rgb_desc))
    HelpItemCard(stringResource(R.string.match_lab), stringResource(R.string.help_match_lab_desc))
    HelpItemCard(stringResource(R.string.match_chroma), stringResource(R.string.help_match_chroma_desc))
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(R.string.help_match_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun OverviewText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ExtraOptionsHeading() {
    Text(
        text = stringResource(R.string.help_extra_options),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun HelpItemCard(
    title: String,
    body: String,
    swatches: IntArray? = null,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (swatches != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        swatches.forEach { rgb ->
                            Box(
                                Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF000000.toInt() or rgb))
                                    .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                            )
                        }
                    }
                }
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
