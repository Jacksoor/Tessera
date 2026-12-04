package app.tessera.launcher.features.tabs

import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import android.app.Application
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.DrawerTabMenuParams
import app.tessera.launcher.ui.menu.ItemMenuPopup
import app.tessera.launcher.ui.menu.MenuEntry
import kotlinx.coroutines.launch

/**
 * Installed as LauncherHooks.drawerTabMenu: long-press a tab label in the drawer for
 * Rename, Move left/right (within visible or hidden tabs), Sensitive on/off and Delete.
 */
@Composable
fun DrawerTabMenu(p: DrawerTabMenuParams) {
    val app = LocalContext.current.applicationContext as Application
    val scope = app.graph.appScope
    val tab = p.tab
    val side = app.graph.settings.settings.collectAsState(null).value?.sensitiveRevealSide ?: return
    val entries = buildList {
        add(MenuEntry(stringResource(R.string.action_rename), Icons.Rounded.Edit) {
            p.host.showDialog { close -> RenameDialog(tab.name, close) { name -> scope.launch { TabActions.rename(app, tab.id, name) } } }
        })
        if (TabActions.canStep(p.allTabs, tab.id, -1, side)) add(MenuEntry(stringResource(R.string.tab_menu_move_left), Icons.AutoMirrored.Rounded.ArrowBack) {
            scope.launch { TabActions.step(app, tab.id, -1) }; p.follow(tab.id)
        })
        if (TabActions.canStep(p.allTabs, tab.id, +1, side)) add(MenuEntry(stringResource(R.string.tab_menu_move_right), Icons.AutoMirrored.Rounded.ArrowForward) {
            scope.launch { TabActions.step(app, tab.id, +1) }; p.follow(tab.id)
        })
        if (tab.sensitive) add(MenuEntry(stringResource(R.string.tab_menu_make_visible), Icons.Rounded.LockOpen) {
            scope.launch { TabActions.setSensitive(app, tab.id, false) }; p.follow(tab.id)
        }) else add(MenuEntry(stringResource(R.string.tab_menu_make_sensitive), Icons.Rounded.Lock) {
            scope.launch { TabActions.setSensitive(app, tab.id, true) }; p.follow(tab.id)
        })
        add(MenuEntry(stringResource(R.string.action_delete), Icons.Rounded.Delete) {
            p.host.showDialog { close -> DeleteDialog(tab.name, close) { scope.launch { TabActions.delete(app, tab.id) } } }
        })
    }
    ItemMenuPopup(p.anchor, tab.name, emptyList(), entries, onShortcut = {}, onDismiss = p.dismiss)
}

@Composable
private fun RenameDialog(current: String, close: () -> Unit, onRename: (String) -> Unit) {
    var value by remember { mutableStateOf(TextFieldValue(current, TextRange(0, current.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val ok = value.text.isNotBlank()
    val submit = { if (ok) { onRename(value.text); close() } }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.tab_rename_title)) },
        text = {
            OutlinedTextField(
                value, { value = it }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = submit, enabled = ok) { Text(stringResource(R.string.action_rename)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun DeleteDialog(name: String, close: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.tab_delete_title, name)) },
        text = { Text(stringResource(R.string.tab_delete_text)) },
        confirmButton = { TextButton(onClick = { onDelete(); close() }) { Text(stringResource(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } },
    )
}
