package app.inkcard.ui.common

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.R
import app.inkcard.task.Notifier
import app.inkcard.task.TaskManager
import app.inkcard.task.TaskProgress
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject

@HiltViewModel
class TaskBarViewModel @Inject constructor(private val manager: TaskManager, private val notifier: Notifier) : ViewModel() {
    val active = manager.active
    val pending = manager.pending
    fun text(p: TaskProgress) = notifier.stepText(p)
    fun cancel(id: Long) = manager.cancel(id)
}

/** Progress of the running task, mirroring the notification (design §7.1). Hidden when idle. */
@Composable
fun TaskBar(modifier: Modifier = Modifier, vm: TaskBarViewModel = hiltViewModel()) {
    val active by vm.active.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val p = active ?: return
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val queued = if (pending > 0) " · " + pluralString(R.plurals.task_queued, pending) else ""
                Text(vm.text(p) + queued, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { vm.cancel(p.taskId) }) { Text(stringResource(R.string.action_cancel)) }
            }
            val percent = p.percent
            val barMod = Modifier.fillMaxWidth().padding(end = 12.dp)
            if (percent == null) LinearProgressIndicator(barMod)
            else LinearProgressIndicator(progress = { percent / 100f }, modifier = barMod)
        }
    }
}

@Composable
fun pluralString(id: Int, count: Int): String =
    pluralStringResource(id, count, count)

/** Subtle corner radius shared by Home and History card thumbnails. */
val ThumbnailShape = RoundedCornerShape(6.dp)

/**
 * A card-sized image. Processed six-color PNGs use [smooth] = false (`FilterQuality.None`) so discrete pixels
 * stay crisp; cropped-original thumbnails use [smooth] = true for clean downscaling.
 */
@Composable
fun CardImage(
    file: File?,
    width: Int,
    height: Int,
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape,
    smooth: Boolean = false,
) {
    val context = LocalContext.current
    val stamp = file?.lastModified() ?: 0L
    val request = remember(file, stamp) {
        file?.let {
            ImageRequest.Builder(context)
                .data(it)
                .memoryCacheKey("${it.absolutePath}:$stamp")
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
        }
    }
    Box(
        modifier
            .aspectRatio(width.toFloat() / height)
            .clip(shape)
            .background(Color.White, shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = if (smooth) ContentScale.Crop else ContentScale.Fit,
                filterQuality = if (smooth) FilterQuality.Low else FilterQuality.None,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

fun Context.hasPermission(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

/**
 * Returns a function that runs `block(granted)` after making sure [permission] was asked for. Already granted
 * permissions skip the dialog.
 */
@Composable
fun rememberPermissionGate(permission: String): ((Boolean) -> Unit) -> Unit {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<(Boolean) -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending[0]?.invoke(granted)
        pending[0] = null
    }
    val current by rememberUpdatedState(permission)
    return remember {
        { block ->
            if (context.hasPermission(current)) block(true)
            else {
                pending[0] = block
                launcher.launch(current)
            }
        }
    }
}

/**
 * TopAppBar whose background paints [MaterialTheme.colorScheme.surface] directly instead of
 * Material 3's internal `animateColorAsState(StiffnessMediumLow)` container animation, keeping
 * Light/Dark theme transitions in exact lockstep with the rest of the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InkTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = title,
        modifier = modifier.background(MaterialTheme.colorScheme.surface),
        navigationIcon = navigationIcon,
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
        ),
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

val ScreenPadding = Arrangement.spacedBy(12.dp)
