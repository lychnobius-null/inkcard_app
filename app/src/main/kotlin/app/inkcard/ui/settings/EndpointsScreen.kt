package app.inkcard.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.R
import app.inkcard.ui.EndpointKey
import app.inkcard.ui.EndpointsKey
import app.inkcard.ui.LocalExpansions
import app.inkcard.ui.cards.ConfirmDialog
import app.inkcard.ui.common.InkTopAppBar
import app.inkcard.ui.expandAnchor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EndpointsScreen(
    key: EndpointsKey,
    onBack: () -> Unit,
    onEdit: (profileId: String?, from: Rect?) -> Unit,
    vm: EndpointsViewModel = hiltViewModel<EndpointsViewModel, EndpointsViewModel.Factory>(
        key = "endpoints-${key.chat}", creationCallback = { it.create(key) },
    ),
) {
    val list by vm.items.collectAsStateWithLifecycle()
    val defaultName = stringResource(R.string.endpoint_default_name)
    val expansions = LocalExpansions.current
    var deleting by remember { mutableStateOf<EndpointListItem?>(null) }

    Scaffold(
        topBar = {
            InkTopAppBar(
                title = { Text(stringResource(if (key.chat) R.string.settings_chat_api else R.string.settings_image_api)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { onEdit(null, null) }) {
                Icon(Icons.Outlined.Add, stringResource(R.string.endpoint_new))
            }
        },
    ) { padding ->
        val items = list ?: return@Scaffold
        if (items.isEmpty()) {
            Column(
                modifier = Modifier
                    .padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding())
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = stringResource(R.string.endpoint_list_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize(),
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 96.dp),
            ) {
                items(items, key = { it.id }) { item ->
                    val displayName = item.name.ifBlank { defaultName }
                    val anchorKey = EndpointKey(key.chat, item.id)
                    var menuOpen by remember { mutableStateOf(false) }
                    ListItem(
                        leadingContent = {
                            RadioButton(selected = item.active, onClick = { vm.select(item.id) })
                        },
                        headlineContent = {
                            Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = {
                            val detail = listOfNotNull(
                                item.model.takeIf { it.isNotBlank() },
                                item.url.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            Text(
                                detail,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        trailingContent = {
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = null)
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.action_edit)) },
                                        onClick = {
                                            menuOpen = false
                                            onEdit(item.id, expansions?.boundsOf(anchorKey))
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.action_delete)) },
                                        onClick = { menuOpen = false; deleting = item },
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .expandAnchor(anchorKey)
                            .clickable { vm.select(item.id) },
                    )
                }
            }
        }
    }

    deleting?.let { item ->
        val displayName = item.name.ifBlank { defaultName }
        ConfirmDialog(
            title = stringResource(R.string.endpoint_delete_confirm, displayName),
            text = null,
            confirm = stringResource(R.string.action_delete),
            onDismiss = { deleting = null },
        ) {
            vm.delete(item.id)
            deleting = null
        }
    }
}
