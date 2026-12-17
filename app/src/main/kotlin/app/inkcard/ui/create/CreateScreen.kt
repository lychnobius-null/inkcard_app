package app.inkcard.ui.create

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.inkcard.R
import app.inkcard.ui.GenerateKey
import app.inkcard.ui.LocalExpansions
import app.inkcard.ui.common.InkTopAppBar
import app.inkcard.ui.expandAnchor

/** Anchor key for the "Pick image" card so [EditorKey] expands out of and collapses back into it. */
internal data object CreatePickAnchor

/** One way to get a picture for the card, with what it does and when to use it. */
private data class Source(
    val anchorKey: Any,
    val icon: ImageVector,
    val title: Int,
    val description: Int,
    val bestFor: Int,
    val needs: Int?,
    val onClick: (from: Rect) -> Unit,
)

/** Lists the three image sources (design §7.1) as a page of its own. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateScreen(
    onBack: () -> Unit,
    onPicked: (uri: Uri, from: Rect) -> Unit,
    onGenerate: (html: Boolean, from: Rect) -> Unit,
) {
    val expansions = LocalExpansions.current
    var pickBounds by remember { mutableStateOf(Rect.Zero) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { onPicked(it, expansions?.boundsOf(CreatePickAnchor) ?: pickBounds) }
    }
    val sources = listOf(
        Source(
            CreatePickAnchor, Icons.Outlined.Image, R.string.fab_pick, R.string.create_pick_desc,
            R.string.create_pick_best_for, null,
        ) { from ->
            pickBounds = from
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        Source(
            GenerateKey(html = true), Icons.Outlined.Dashboard, R.string.fab_ai_layout,
            R.string.create_ai_layout_desc, R.string.create_ai_layout_best_for, R.string.create_ai_layout_needs,
        ) { from -> onGenerate(true, from) },
        Source(
            GenerateKey(html = false), Icons.Outlined.AutoAwesome, R.string.fab_ai_image,
            R.string.create_ai_image_desc, R.string.create_ai_image_best_for, R.string.create_ai_image_needs,
        ) { from -> onGenerate(false, from) },
    )

    Scaffold(
        topBar = {
            InkTopAppBar(
                title = { Text(stringResource(R.string.create_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.create_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            sources.forEach { SourceCard(it) }
        }
    }
}

@Composable
private fun SourceCard(s: Source) {
    val expansions = LocalExpansions.current
    ElevatedCard(
        onClick = { s.onClick(expansions?.boundsOf(s.anchorKey) ?: Rect.Zero) },
        modifier = Modifier.fillMaxWidth().expandAnchor(s.anchorKey),
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(48.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(s.icon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(s.title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(s.description), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(s.bestFor),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                s.needs?.let {
                    Text(
                        stringResource(it),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight, null,
                modifier = Modifier.align(Alignment.CenterVertically),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
