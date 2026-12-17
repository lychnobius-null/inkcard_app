package app.inkcard.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.BrightnessLow
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Deblur
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.Grain
import androidx.compose.material.icons.outlined.InvertColors
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Tonality
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.inkcard.R
import app.inkcard.data.EditParams
import app.inkcard.protocol.ColorMatch
import app.inkcard.protocol.DitherMode
import app.inkcard.protocol.ImageFilter
import app.inkcard.protocol.ImageKind
import app.inkcard.protocol.PaletteProfile
import app.inkcard.protocol.ProcessingPreset
import app.inkcard.ui.common.EinkHelpTopic
import app.inkcard.ui.common.HelpIconButton
import kotlin.math.abs
import kotlin.math.roundToInt

/** Bottom tabs in the image editor; tapping a tab pops up its compact tool panel over the bottom edge. */
internal enum class EditorTab(val labelRes: Int, val icon: ImageVector) {
    CROP(R.string.editor_mode_crop, Icons.Outlined.Crop),
    PRESETS(R.string.editor_presets, Icons.Outlined.AutoAwesome),
    ADJUST(R.string.editor_adjust, Icons.Outlined.Tune),
    DITHER(R.string.editor_dither, Icons.Outlined.Grain),
    COLOR(R.string.editor_tab_color, Icons.Outlined.Palette),
}

private enum class AdjustParam(
    val labelRes: Int,
    val icon: ImageVector,
    val range: ClosedFloatingPointRange<Float>,
    val center: Float = 0f,
) {
    BRIGHTNESS(R.string.editor_brightness, Icons.Outlined.WbSunny, -1f..1f),
    CONTRAST(R.string.editor_contrast, Icons.Outlined.Contrast, -1f..1f),
    SATURATION(R.string.editor_saturation, Icons.Outlined.InvertColors, 0f..2f, center = 1f),
    SHADOWS(R.string.editor_shadows, Icons.Outlined.BrightnessLow, -1f..1f),
    HIGHLIGHTS(R.string.editor_highlights, Icons.Outlined.BrightnessHigh, -1f..1f),
    DRC(R.string.editor_drc, Icons.Outlined.Tonality, 0f..1f),
    SHARPEN(R.string.editor_sharpen, Icons.Outlined.Deblur, 0f..1f);

    fun valueOf(p: EditParams): Float = when (this) {
        BRIGHTNESS -> p.brightness
        CONTRAST -> p.contrast
        SATURATION -> p.saturation
        SHADOWS -> p.shadows
        HIGHLIGHTS -> p.highlights
        DRC -> p.drc
        SHARPEN -> p.sharpen
    }

    fun apply(p: EditParams, v: Float): EditParams = when (this) {
        BRIGHTNESS -> p.copy(brightness = v)
        CONTRAST -> p.copy(contrast = v)
        SATURATION -> p.copy(saturation = v)
        SHADOWS -> p.copy(shadows = v)
        HIGHLIGHTS -> p.copy(highlights = v)
        DRC -> p.copy(drc = v)
        SHARPEN -> p.copy(sharpen = v)
    }

    fun isModified(p: EditParams): Boolean = abs(valueOf(p) - center) >= 0.005f
}

@Composable
fun ditherLabel(mode: DitherMode): String = stringResource(
    when (mode) {
        DitherMode.NONE -> R.string.dither_none
        DitherMode.FLOYD_STEINBERG -> R.string.dither_fs
        DitherMode.ATKINSON -> R.string.dither_atkinson
        DitherMode.BAYER -> R.string.dither_bayer
        DitherMode.BLUE_NOISE -> R.string.dither_blue_noise
    },
)

@Composable
fun paletteLabel(profile: PaletteProfile): String = stringResource(
    when (profile) {
        PaletteProfile.PURE -> R.string.palette_pure
        PaletteProfile.SPECTRA6_VIVID -> R.string.palette_spectra6_vivid
        PaletteProfile.SPECTRA6 -> R.string.palette_spectra6
    },
)

@Composable
fun colorMatchLabel(match: ColorMatch): String = stringResource(
    when (match) {
        ColorMatch.RGB -> R.string.match_rgb
        ColorMatch.LAB -> R.string.match_lab
        ColorMatch.CHROMA -> R.string.match_chroma
    },
)

@Composable
fun presetLabel(preset: ProcessingPreset): String = stringResource(
    when (preset) {
        ProcessingPreset.BALANCED -> R.string.preset_balanced
        ProcessingPreset.VIVID -> R.string.preset_vivid
        ProcessingPreset.SOFT -> R.string.preset_soft
        ProcessingPreset.CRISP -> R.string.preset_crisp
        ProcessingPreset.RETRO -> R.string.preset_retro
        ProcessingPreset.MONO -> R.string.preset_mono
    },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DitherPicker(selected: DitherMode, onSelect: (DitherMode) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DitherMode.entries.forEach { m ->
            FilterChip(
                selected = m == selected,
                onClick = { onSelect(m) },
                label = { Text(ditherLabel(m), maxLines = 1) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PalettePicker(selected: PaletteProfile, onSelect: (PaletteProfile) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PaletteProfile.entries.forEach { p ->
            FilterChip(
                selected = p == selected,
                onClick = { onSelect(p) },
                label = { Text(paletteLabel(p), maxLines = 1) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorMatchPicker(selected: ColorMatch, onSelect: (ColorMatch) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ColorMatch.entries.forEach { m ->
            FilterChip(
                selected = m == selected,
                onClick = { onSelect(m) },
                label = { Text(colorMatchLabel(m), maxLines = 1) },
            )
        }
    }
}

/** Persistent bottom navigation bar for the editor (when no tool panel is popped up). */
@Composable
internal fun EditorTabBar(
    selected: EditorTab?,
    onSelect: (EditorTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EditorTab.entries.forEach { tab ->
            val active = tab == selected
            val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(tab) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(tab.icon, contentDescription = stringResource(tab.labelRes), tint = tint, modifier = Modifier.size(22.dp))
                Text(
                    text = stringResource(tab.labelRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun imageKindLabel(kind: ImageKind): String = stringResource(
    when (kind) {
        ImageKind.PHOTO -> R.string.kind_photo
        ImageKind.LOW_CONTRAST_PHOTO -> R.string.kind_low_contrast
        ImageKind.HIGH_CONTRAST_PHOTO -> R.string.kind_high_contrast
        ImageKind.FLAT_ILLUSTRATION -> R.string.kind_illustration
        ImageKind.TEXT_OR_UI -> R.string.kind_text_ui
        ImageKind.MONOCHROME -> R.string.kind_monochrome
    },
)

/** Pop-up tool sheet shown at the bottom while keeping the preview image visible above. */
@Composable
internal fun EditorToolPanel(
    tab: EditorTab,
    params: EditParams,
    autoKind: ImageKind?,
    autoApplied: Boolean,
    vm: EditorViewModel,
    simulateEink: Boolean,
    onSimulateEink: (Boolean) -> Unit,
    onShowHelp: (EinkHelpTopic) -> Unit,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp)) {
        PanelHeader(
            title = stringResource(tab.labelRes),
            onReset = when (tab) {
                EditorTab.CROP -> vm::resetCrop
                EditorTab.ADJUST -> vm::resetAdjustments
                else -> null
            },
            onHelp = if (tab == EditorTab.DITHER) ({ onShowHelp(EinkHelpTopic.DITHER) }) else null,
            onClose = onClose,
        )
        Spacer(Modifier.height(6.dp))
        when (tab) {
            EditorTab.CROP -> CropPanel(vm)
            EditorTab.PRESETS -> PresetsPanel(params, autoKind, autoApplied, vm)
            EditorTab.ADJUST -> AdjustPanel(params, vm)
            EditorTab.DITHER -> DitherPanel(params, vm)
            EditorTab.COLOR -> ColorPanel(params, vm, simulateEink, onSimulateEink, onShowHelp)
        }
    }
}

@Composable
private fun PanelHeader(title: String, onReset: (() -> Unit)?, onHelp: (() -> Unit)?, onClose: (() -> Unit)?) {
    Box(Modifier.fillMaxWidth().height(40.dp)) {
        if (onReset != null) {
            TextButton(onClick = onReset, modifier = Modifier.align(Alignment.CenterStart)) {
                Text(stringResource(R.string.editor_reset_adjust))
            }
        } else if (onHelp != null) {
            HelpIconButton(onClick = onHelp, modifier = Modifier.align(Alignment.CenterStart))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(Alignment.Center),
        )
        if (onClose != null) {
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterEnd)) {
                Icon(Icons.Outlined.Check, contentDescription = stringResource(R.string.action_done))
            }
        }
    }
}

@Composable
private fun CropPanel(vm: EditorViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            IconTile(Icons.AutoMirrored.Outlined.RotateLeft, stringResource(R.string.editor_rotate_left)) {
                vm.rotate(clockwise = false)
            }
            IconTile(Icons.AutoMirrored.Outlined.RotateRight, stringResource(R.string.editor_rotate_right)) {
                vm.rotate(clockwise = true)
            }
            IconTile(Icons.Outlined.Flip, stringResource(R.string.editor_flip_h)) {
                vm.flip(horizontal = true)
            }
            IconTile(Icons.Outlined.Flip, stringResource(R.string.editor_flip_v), iconRotation = 90f) {
                vm.flip(horizontal = false)
            }
            IconTile(Icons.Outlined.CropFree, stringResource(R.string.editor_reset_crop), onClick = vm::resetCrop)
        }
        Text(
            text = stringResource(R.string.editor_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PresetsPanel(params: EditParams, autoKind: ImageKind?, autoApplied: Boolean, vm: EditorViewModel) {
    val activePreset = if (autoApplied) null else params.matchingPreset()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = autoApplied,
                onClick = vm::autoOptimize,
                leadingIcon = { Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Text(stringResource(R.string.editor_auto), maxLines = 1) },
            )
            ProcessingPreset.entries.forEach { p ->
                FilterChip(
                    selected = p == activePreset,
                    onClick = { vm.applyPreset(p) },
                    label = { Text(presetLabel(p), maxLines = 1) },
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.editor_filter),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ImageFilter.entries.forEach { f ->
                FilterChip(
                    selected = f == params.filter,
                    onClick = { vm.setFilter(f) },
                    label = {
                        Text(
                            stringResource(
                                when (f) {
                                    ImageFilter.NONE -> R.string.filter_none
                                    ImageFilter.MONO -> R.string.filter_mono
                                },
                            ),
                        )
                    },
                )
            }
        }
        if (autoKind != null) {
            Text(
                text = stringResource(R.string.editor_auto_detected, imageKindLabel(autoKind)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Icon-tile + single shared slider panel (compact so the preview stays fully visible above). */
@Composable
private fun AdjustPanel(params: EditParams, vm: EditorViewModel) {
    var selected by rememberSaveable { mutableStateOf(AdjustParam.BRIGHTNESS) }
    val currentValue = selected.valueOf(params)
    val pct = ((currentValue - selected.center) * 100).roundToInt()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AdjustParam.entries.forEach { p ->
                IconTile(
                    icon = p.icon,
                    label = stringResource(p.labelRes),
                    selected = p == selected,
                    modified = p.isModified(params),
                    onClick = { selected = p },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (pct > 0) "+$pct" else "$pct",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(40.dp),
            )
            Slider(
                value = currentValue,
                onValueChange = { v -> vm.setParams { selected.apply(it, snap(v, selected.center)) } },
                valueRange = selected.range,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DitherPanel(params: EditParams, vm: EditorViewModel) {
    val isErrorDiffusion = params.dither == DitherMode.FLOYD_STEINBERG || params.dither == DitherMode.ATKINSON
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DitherPicker(params.dither, vm::setDither)
        if (params.dither != DitherMode.NONE) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isErrorDiffusion) {
                    FilterChip(
                        selected = params.serpentine,
                        onClick = { vm.setSerpentine(!params.serpentine) },
                        label = { Text(stringResource(R.string.editor_serpentine)) },
                    )
                }
                FilterChip(
                    selected = params.protectTextAndGraphics,
                    onClick = { vm.setProtectTextAndGraphics(!params.protectTextAndGraphics) },
                    label = { Text(stringResource(R.string.editor_protect_text)) },
                )
            }
        }
    }
}

@Composable
private fun ColorPanel(
    params: EditParams,
    vm: EditorViewModel,
    simulateEink: Boolean,
    onSimulateEink: (Boolean) -> Unit,
    onShowHelp: (EinkHelpTopic) -> Unit,
) {
    val usesColorMatch = params.dither != DitherMode.BAYER && params.dither != DitherMode.BLUE_NOISE
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(R.string.editor_palette),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HelpIconButton(onClick = { onShowHelp(EinkHelpTopic.PALETTE) })
        }
        PalettePicker(params.palette, vm::setPalette)
        if (params.palette.isCalibrated) {
            FilterChip(
                selected = simulateEink,
                onClick = { onSimulateEink(!simulateEink) },
                label = { Text(stringResource(R.string.editor_simulate_eink)) },
            )
        }
        if (usesColorMatch) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.editor_color_match),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HelpIconButton(onClick = { onShowHelp(EinkHelpTopic.COLOR_MATCH) })
            }
            ColorMatchPicker(params.colorMatch, vm::setColorMatch)
        }
    }
}

/** Rounded-square icon tile used in the Adjust and Crop pop-up panels. */
@Composable
private fun IconTile(
    icon: ImageVector,
    label: String,
    selected: Boolean = false,
    modified: Boolean = false,
    iconRotation: Float = 0f,
    onClick: () -> Unit,
) {
    val container = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val content = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.width(64.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 2.dp),
    ) {
        Box {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = container,
                border = border,
                modifier = Modifier.size(50.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = label, tint = content, modifier = Modifier.size(22.dp).rotate(iconRotation))
                }
            }
            if (modified) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Snaps to the neutral value when close, so the user can return to "unchanged" by dragging. */
private fun snap(v: Float, center: Float) = if (abs(v - center) < 0.03f) center else (v * 100).roundToInt() / 100f
