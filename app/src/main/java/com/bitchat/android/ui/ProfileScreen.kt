package com.bitchat.android.ui

import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.platform.LocalContext
import com.bitchat.android.ui.placefeed.findActivity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.paper.PaperCard
import com.bitchat.android.core.ui.component.paper.PaperDivider
import com.bitchat.android.core.ui.component.paper.PaperIcons
import com.bitchat.android.core.ui.component.paper.PaperRow
import com.bitchat.android.core.ui.component.paper.PaperRowIcon
import com.bitchat.android.core.ui.component.paper.PaperRowIconInset
import com.bitchat.android.core.ui.component.paper.PaperShapes
import com.bitchat.android.core.ui.component.paper.PaperSpacing
import com.bitchat.android.core.ui.component.paper.paperTextFieldColors
import com.bitchat.android.core.ui.component.sheet.BitchatSheetTitle
import com.bitchat.android.core.ui.component.sheet.BitchatSheetTopBar
import com.bitchat.android.ui.theme.LocalPaperPalette

/** You: the name others see, the code that lets them verify you, and the way to the settings. */
@Composable
fun ProfileScreen(
    viewModel: ChatViewModel,
    onDismiss: () -> Unit,
    onScan: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalPaperPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val nickname by viewModel.nickname.collectAsStateWithLifecycle()
    val qrString = rememberMyQrString(viewModel, nickname)
    val myNpub by androidx.compose.runtime.produceState(initialValue = "") {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            viewModel.getCurrentNpub().orEmpty()
        }
    }
    var showAddFriendDialog by rememberSaveable { mutableStateOf(false) }
    var addFriendError by remember { mutableStateOf<String?>(null) }

    BitchatScreenContainer(modifier = modifier, extendsBehindNavigationBar = true) {
        val scrollState = rememberScrollState()
        Column(modifier = Modifier.fillMaxSize().imePadding()) {
            BitchatSheetTopBar(
                onClose = onDismiss,
                title = { BitchatSheetTitle(text = stringResource(R.string.profile_title)) },
                backgroundAlpha = if (scrollState.value > 0) 1f else 0f,
                modifier = Modifier.zIndex(1f)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = PaperSpacing.Screen)
                    .padding(
                        top = 12.dp,
                        bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    ),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                OwnAvatar(name = nickname, size = 72.dp)
                Spacer(Modifier.height(16.dp))
                NicknameField(nickname = nickname, onSave = viewModel::setNickname)

                if (qrString.isNotBlank()) {
                    Spacer(Modifier.height(PaperSpacing.Group))
                    QrCard(data = qrString, size = 190.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.verify_my_qr_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkMuted,
                        textAlign = TextAlign.Center
                    )
                }

                if (myNpub.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    val shortCode = if (myNpub.length > 22) {
                        "${myNpub.take(12)}…${myNpub.takeLast(8)}"
                    } else myNpub
                    PaperCard(modifier = Modifier.fillMaxWidth()) {
                        PaperRow(
                            title = "Твой код Nox (для других городов)",
                            subtitle = shortCode,
                            leading = { PaperRowIcon(icon = PaperIcons.Copy) },
                            onClick = {
                                runCatching {
                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                    val clip = android.content.ClipData.newPlainText("Nox ID", myNpub).apply {
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                            description.extras = android.os.PersistableBundle().apply {
                                                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                                            }
                                        }
                                    }
                                    cm?.setPrimaryClip(clip)
                                    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                                        android.widget.Toast.makeText(context, "Код Nox скопирован", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        )
                        PaperDivider(startInset = PaperRowIconInset)
                        PaperRow(
                            title = "Поделиться кодом Nox",
                            leading = { PaperRowIcon(icon = PaperIcons.Share) },
                            trailing = { RowChevron() },
                            onClick = {
                                val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(android.content.Intent.EXTRA_TEXT, myNpub)
                                }
                                runCatching {
                                    context.startActivity(android.content.Intent.createChooser(sendIntent, "Поделиться кодом Nox"))
                                }
                            }
                        )
                    }
                }

                Spacer(Modifier.height(PaperSpacing.Group))
                PaperCard(modifier = Modifier.fillMaxWidth()) {
                    PaperRow(
                        title = "Написать другу по коду (npub)",
                        subtitle = "Работает между разными городами",
                        leading = { PaperRowIcon(icon = PaperIcons.UserPlus) },
                        trailing = { RowChevron() },
                        onClick = {
                            addFriendError = null
                            showAddFriendDialog = true
                        }
                    )
                    PaperDivider(startInset = PaperRowIconInset)
                    PaperRow(
                        title = stringResource(R.string.verify_scan_someone),
                        leading = { PaperRowIcon(icon = PaperIcons.ScanQrCode) },
                        trailing = { RowChevron() },
                        onClick = onScan
                    )
                    PaperDivider(startInset = PaperRowIconInset)
                    PaperRow(
                        title = stringResource(R.string.about_tab_settings),
                        leading = { PaperRowIcon(icon = PaperIcons.Settings) },
                        trailing = { RowChevron() },
                        onClick = onOpenSettings
                    )
                }
            }
        }
    }

    if (showAddFriendDialog) {
        AddFriendByCodeDialog(
            errorMessage = addFriendError,
            onClearError = { addFriendError = null },
            onDismiss = { showAddFriendDialog = false },
            onSubmit = { rawCode ->
                scope.launch {
                    val res = viewModel.startAccountNostrChat(rawCode)
                    if (res.isSuccess) {
                        showAddFriendDialog = false
                    } else {
                        addFriendError = res.exceptionOrNull()?.message ?: "Неверный код"
                    }
                }
            }
        )
    }
}

@Composable
internal fun AddFriendByCodeDialog(
    errorMessage: String?,
    onClearError: () -> Unit = {},
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    val palette = LocalPaperPalette.current
    var code by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        titleContentColor = palette.ink,
        textContentColor = palette.inkMuted,
        title = { Text("Написать другу по коду") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Попроси друга открыть Профиль → «Твой код Nox» и прислать код (npub1…). Переписка, фото и голосовые шифруются сквозным шифрованием между любыми городами.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkMuted
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it
                        onClearError()
                    },
                    placeholder = { Text("npub1…") },
                    singleLine = true,
                    shape = PaperShapes.CardSmall,
                    colors = paperTextFieldColors(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (code.trim().isNotEmpty()) onSubmit(code) }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.accentRed
                    )
                }
            }
        },
        confirmButton = {
            val enabled = code.trim().isNotEmpty()
            TextButton(
                onClick = { onSubmit(code) },
                enabled = enabled
            ) {
                Text(
                    "Открыть чат",
                    color = if (enabled) palette.action else palette.inkFaint
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = palette.inkMuted)
            }
        }
    )
}

/**
 * Your name. It is announced to the mesh, so it is saved once, when you finish typing, and never
 * empty.
 */
@Composable
private fun NicknameField(nickname: String, onSave: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    var draft by rememberSaveable { mutableStateOf<String?>(null) }

    fun save() {
        val name = draft?.trim()
        draft = null
        if (!name.isNullOrEmpty() && name != nickname) onSave(name)
    }
    val currentSave by rememberUpdatedState(::save)
    val activity = LocalContext.current.findActivity()
    DisposableEffect(Unit) {
        onDispose {
            // A rotation or theme change is not the end of typing: the draft survives it.
            if (activity?.isChangingConfigurations != true) currentSave()
        }
    }

    val nameLabel = stringResource(R.string.nickname_hint)
    OutlinedTextField(
        value = draft ?: nickname,
        onValueChange = { draft = it },
        placeholder = { Text(nameLabel) },
        trailingIcon = {
            Icon(PaperIcons.Pencil, contentDescription = null, modifier = Modifier.size(18.dp))
        },
        singleLine = true,
        shape = PaperShapes.CardSmall,
        colors = paperTextFieldColors(),
        textStyle = MaterialTheme.typography.titleMedium,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { if (!it.isFocused) save() }
            .semantics { contentDescription = nameLabel }
    )
}
