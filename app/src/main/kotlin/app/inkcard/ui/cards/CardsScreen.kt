package app.inkcard.ui.cards

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.inkcard.Permissions
import app.inkcard.R
import app.inkcard.ble.CompanionPairing
import app.inkcard.data.CardEntity
import app.inkcard.ui.LocalDockInset
import app.inkcard.ui.common.InkTopAppBar
import app.inkcard.ui.common.TaskBar
import app.inkcard.ui.common.rememberPermissionGate
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardsScreen(
    onOpenHistory: (Long) -> Unit,
    vm: CardsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val bluetooth = rememberPermissionGate(Permissions.BLUETOOTH)
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }

    val pairing = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            val a = CompanionPairing.fromResult(r.data)
            bluetooth { vm.onPaired(a) }
        }
    }
    val addCard: () -> Unit = {
        scope.launch { vm.beginPairing()?.let { pairing.launch(IntentSenderRequest.Builder(it).build()) } }
    }

    val dockInset = LocalDockInset.current
    var details by remember { mutableStateOf<CardEntity?>(null) }
    var switching by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<CardEntity?>(null) }
    var removing by remember { mutableStateOf<CardEntity?>(null) }

    Scaffold(
        topBar = {
            InkTopAppBar(title = { Text(stringResource(R.string.nav_cards)) })
        },
        snackbarHost = { SnackbarHost(snackbar, Modifier.navigationBarsPadding().padding(bottom = dockInset)) },
    ) { padding ->
        Column(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            TaskBar()
            val current = state.current
            if (current == null) {
                if (state.loaded) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(bottom = padding.calculateBottomPadding() + dockInset)
                            .padding(horizontal = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        EmptyCards(addCard)
                    }
                }
            } else {
                CardStatus(
                    card = current,
                    link = link,
                    lastShown = state.lastShown,
                    immediateThumbnail = vm::immediateThumbnail,
                    resolveThumbnail = vm::resolveThumbnail,
                    onRefresh = { bluetooth { vm.refresh(current) } },
                    onDisconnect = vm::disconnect,
                    onOpenHistory = onOpenHistory,
                    onShowDetails = { details = current },
                    onConnectOther = { if (state.cards.size > 1) switching = true else addCard() },
                    onRename = { renaming = current },
                    onRemove = { removing = current },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(
                            top = 4.dp,
                            bottom = padding.calculateBottomPadding() + dockInset + 8.dp,
                        ),
                )
            }
        }
    }

    details?.let { c ->
        val latest = state.cards.firstOrNull { it.id == c.id } ?: c
        CardDetailsDialog(
            card = latest,
            onRefresh = { bluetooth { vm.refresh(latest) } },
            onDismiss = { details = null },
        )
    }
    if (switching) {
        val currentId = state.current?.id
        CardSwitchDialog(
            cards = state.cards,
            currentId = currentId,
            onSelect = { c ->
                switching = false
                vm.select(c)
            },
            onPairNew = {
                switching = false
                addCard()
            },
            onDismiss = { switching = false },
        )
    }
    renaming?.let { c -> RenameDialog(c.name, { renaming = null }) { vm.rename(c, it); renaming = null } }
    removing?.let { c ->
        ConfirmDialog(
            stringResource(R.string.card_remove_confirm, c.name), stringResource(R.string.card_remove_body),
            stringResource(R.string.card_remove), { removing = null },
        ) { vm.remove(c); removing = null }
    }
}

@Composable
private fun CardSwitchDialog(
    cards: List<CardEntity>,
    currentId: Long?,
    onSelect: (CardEntity) -> Unit,
    onPairNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.card_connect_other)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                cards.forEach { c ->
                    ListItem(
                        headlineContent = { Text(c.name) },
                        supportingContent = { Text(c.address) },
                        leadingContent = {
                            Icon(
                                if (c.id == currentId) Icons.Outlined.RadioButtonChecked else Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = null,
                            )
                        },
                        modifier = Modifier.clickable { onSelect(c) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onPairNew) { Text(stringResource(R.string.cards_add)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun EmptyCards(onAdd: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.cards_empty_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.cards_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        ExtendedFloatingActionButton(
            onClick = onAdd,
            icon = { Icon(Icons.Outlined.Add, null) },
            text = { Text(stringResource(R.string.cards_add)) },
        )
    }
}
