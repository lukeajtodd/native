package dev.obiente.nextcloudnative.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.obiente.nextcloudnative.app.design.NextcloudFilterChip
import dev.obiente.nextcloudnative.app.design.NextcloudIcons
import dev.obiente.nextcloudnative.app.design.NextcloudRadii
import dev.obiente.nextcloudnative.app.design.NextcloudRefreshBar
import dev.obiente.nextcloudnative.app.design.NextcloudSpacing
import dev.obiente.nextcloudnative.app.design.NextcloudStatusState
import dev.obiente.nextcloudnative.app.design.NextcloudTheme
import dev.obiente.nextcloudnative.app.design.nextcloudItemMotion
import dev.obiente.nextcloudnative.nativeui.runtime.runCatchingUnlessCancelled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Talk: the conversation list and the open conversation.
 *
 * Wide windows keep the list beside the conversation. Up and Down move between conversations
 * in the list, and Alt+Up or Alt+Down switch conversations from anywhere in the workspace.
 * Compact windows show one pane and use back to return to the list.
 */
@Composable
internal fun TalkWorkspaceScreen(
    services: NextcloudPlatformServices,
    session: NextcloudSession,
    userId: String,
    selectedRoom: TalkRoom?,
    onSelectRoom: (TalkRoom) -> Unit,
    onCloseRoom: () -> Unit,
    onExit: () -> Unit,
    onOpenAttachment: (NextcloudFile) -> Unit,
    execute: suspend (TalkTransportRequest) -> TalkTransportResponse = { services.executeTalkRequest(session, it) },
) {
    // Owned above the pane switch, so resizing across the two-pane width keeps the list position.
    val listState = rememberLazyListState()
    val rooms = rememberTalkRooms(services, session)
    var newConversationOpen by rememberSaveable(session.accountId) { mutableStateOf(false) }
    val openCreatedRoom: (TalkRoom) -> Unit = { createdRoom ->
        newConversationOpen = false
        rooms.recordCreated(session, createdRoom)
        onSelectRoom(createdRoom)
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        val twoPane = maxWidth >= TALK_TWO_PANE_MIN_WIDTH
        when {
            twoPane -> Row(
                modifier = Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || !event.isAltPressed) return@onPreviewKeyEvent false
                    val target = talkRoomKeyboardTarget(rooms.rooms.orEmpty(), selectedRoom?.token, event.key)
                        ?: return@onPreviewKeyEvent false
                    onSelectRoom(target)
                    true
                },
            ) {
                Column(modifier = Modifier.width(TALK_ROOM_PANE_WIDTH).fillMaxHeight()) {
                    ScreenHeader("Talk", "Conversations", onExit) {
                        TalkNewConversationButton { newConversationOpen = true }
                    }
                    TalkRoomList(
                        state = rooms,
                        listState = listState,
                        selectedToken = selectedRoom?.token,
                        keyboardSelection = true,
                        onSelectRoom = onSelectRoom,
                        onNewConversation = { newConversationOpen = true },
                    )
                }
                VerticalDivider()
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    if (selectedRoom != null) {
                        ChatScreen(services, session, userId, selectedRoom, onBack = null, onOpenAttachment, execute)
                    } else {
                        EmptyMessage("Choose a conversation to read and reply.")
                    }
                }
            }
            selectedRoom != null ->
                ChatScreen(services, session, userId, selectedRoom, onBack = onCloseRoom, onOpenAttachment, execute)
            else -> Column(modifier = Modifier.fillMaxSize()) {
                ScreenHeader("Talk", "Conversations", onExit) {
                    TalkNewConversationButton { newConversationOpen = true }
                }
                TalkRoomList(
                    state = rooms,
                    listState = listState,
                    selectedToken = null,
                    keyboardSelection = false,
                    onSelectRoom = onSelectRoom,
                    onNewConversation = { newConversationOpen = true },
                )
            }
        }
    }
    if (newConversationOpen) {
        NewTalkConversationDialog(
            execute = execute,
            onDismiss = { newConversationOpen = false },
            onConversationCreated = openCreatedRoom,
        )
    }
}

/** The conversation list with its own header, for layouts that place the conversation elsewhere. */
@Composable
internal fun TalkScreen(
    services: NextcloudPlatformServices,
    session: NextcloudSession,
    onBack: () -> Unit,
    onOpenRoom: (TalkRoom) -> Unit,
    selectedToken: String? = null,
    execute: suspend (TalkTransportRequest) -> TalkTransportResponse = { services.executeTalkRequest(session, it) },
) {
    val rooms = rememberTalkRooms(services, session)
    var newConversationOpen by rememberSaveable(session.accountId) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        ScreenHeader("Talk", "Conversations", onBack) {
            TalkNewConversationButton { newConversationOpen = true }
        }
        TalkRoomList(
            state = rooms,
            listState = rememberLazyListState(),
            selectedToken = selectedToken,
            keyboardSelection = selectedToken != null,
            onSelectRoom = onOpenRoom,
            onNewConversation = { newConversationOpen = true },
        )
    }
    if (newConversationOpen) {
        NewTalkConversationDialog(
            execute = execute,
            onDismiss = { newConversationOpen = false },
            onConversationCreated = { createdRoom ->
                newConversationOpen = false
                rooms.recordCreated(session, createdRoom)
                onOpenRoom(createdRoom)
            },
        )
    }
}

internal class TalkRoomsState {
    var rooms by mutableStateOf<List<TalkRoom>?>(null)
    var error by mutableStateOf<String?>(null)
    var refreshing by mutableStateOf(false)
    var loadAttempt by mutableStateOf(0)

    fun recordCreated(session: NextcloudSession, createdRoom: TalkRoom) {
        val updated = listOf(createdRoom) + rooms.orEmpty().filterNot { it.token == createdRoom.token }
        rooms = updated
        TalkWorkspaceMemoryCache.storeRooms(session, updated, TalkWorkspaceMemoryCache.producer(session))
        loadAttempt += 1
    }
}

@Composable
private fun rememberTalkRooms(services: NextcloudPlatformServices, session: NextcloudSession): TalkRoomsState {
    val state = remember(session) { TalkRoomsState().apply { rooms = TalkWorkspaceMemoryCache.rooms(session) } }
    LaunchedEffect(state, state.loadAttempt) {
        val cacheProducer = TalkWorkspaceMemoryCache.producer(session)
        state.refreshing = state.rooms != null
        state.error = null
        runCatchingUnlessCancelled { services.listTalkRooms(session) }
            .onSuccess {
                state.rooms = it
                TalkWorkspaceMemoryCache.storeRooms(session, it, cacheProducer)
            }
            .onFailure { state.error = it.message ?: "Could not load Talk conversations." }
        state.refreshing = false
    }
    return state
}

@Composable
private fun TalkNewConversationButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.testTag("talk-new-conversation")) {
        Icon(NextcloudIcons.Add, contentDescription = "New conversation")
    }
}

@Composable
private fun TalkRoomList(
    state: TalkRoomsState,
    listState: LazyListState,
    selectedToken: String?,
    keyboardSelection: Boolean,
    onSelectRoom: (TalkRoom) -> Unit,
    onNewConversation: () -> Unit,
) {
    val rooms = state.rooms
    val scope = rememberCoroutineScope()
    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    Column(modifier = Modifier.fillMaxSize()) {
        NextcloudRefreshBar(state.refreshing)
        val error = state.error
        if (error != null && rooms != null) {
            RetainedContentNotice(
                message = error,
                onRetry = { state.loadAttempt += 1 },
                modifier = Modifier.padding(horizontal = NextcloudSpacing.Large, vertical = NextcloudSpacing.Small),
            )
        }
        when {
            error != null && rooms == null -> ErrorMessage(error) { state.loadAttempt += 1 }
            rooms == null -> LoadingMessage("Loading conversations...")
            rooms.isEmpty() -> NextcloudStatusState(
                icon = NextcloudIcons.Empty,
                title = "No Talk conversations yet.",
                actions = {
                    Button(onClick = onNewConversation) {
                        Text("New conversation")
                    }
                },
            )
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                    if (!keyboardSelection || event.type != KeyEventType.KeyDown || event.isAltPressed) {
                        return@onPreviewKeyEvent false
                    }
                    val target = talkRoomKeyboardTarget(rooms, selectedToken, event.key) ?: return@onPreviewKeyEvent false
                    onSelectRoom(target)
                    scope.launch {
                        listState.scrollToItem(rooms.indexOf(target))
                        withFrameNanos { }
                        focusRequesters[target.token]?.requestFocus()
                    }
                    true
                },
                contentPadding = PaddingValues(bottom = NextcloudSpacing.XXLarge),
            ) {
                items(rooms, key = TalkRoom::token) { room ->
                    val focusRequester = remember(room.token) { FocusRequester() }
                    DisposableEffect(room.token, focusRequester) {
                        focusRequesters[room.token] = focusRequester
                        onDispose { focusRequesters.remove(room.token) }
                    }
                    TalkRoomRow(
                        room = room,
                        selected = room.token == selectedToken,
                        onOpen = { onSelectRoom(room) },
                        modifier = nextcloudItemMotion().focusRequester(focusRequester),
                    )
                }
            }
        }
    }
}

@Composable
private fun TalkRoomRow(room: TalkRoom, selected: Boolean, onOpen: () -> Unit, modifier: Modifier) {
    Row(
        modifier = modifier.fillMaxWidth()
            .semantics { this.selected = selected }
            .then(if (selected) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) else Modifier)
            .clickable(onClickLabel = "Open ${room.displayName}", onClick = onOpen)
            .padding(horizontal = NextcloudSpacing.XLarge, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NextcloudSpacing.Large),
    ) {
        Surface(color = NextcloudTheme.colors.appIconContainer, shape = CircleShape) {
            Icon(
                NextcloudIcons.app("talk"),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(10.dp).size(24.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                room.displayName,
                Modifier.sharedElement(SharedElementKeys.talkRoomTitle(room.token)),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            room.lastMessage?.let {
                Text(
                    it,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (room.unreadMessages > 0) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = CircleShape) {
                Text(
                    room.unreadMessages.toString(),
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Icon(NextcloudIcons.ChevronRight, contentDescription = "Open ${room.displayName}")
    }
    HorizontalDivider(modifier = Modifier.padding(start = 84.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

/** The header of the conversation pane beside the list, which has no back action of its own. */
@Composable
internal fun TalkPaneHeader(title: String, subtitle: String?, trailingContent: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = NextcloudSpacing.Large),
        horizontalArrangement = Arrangement.spacedBy(NextcloudSpacing.Medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingContent()
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun NewTalkConversationDialog(
    execute: suspend (TalkTransportRequest) -> TalkTransportResponse,
    onDismiss: () -> Unit,
    onConversationCreated: (TalkRoom) -> Unit,
) {
    val currentExecute by rememberUpdatedState(execute)
    val currentOnCreated by rememberUpdatedState(onConversationCreated)
    val parentScope = rememberCoroutineScope()
    val scope = remember(parentScope) {
        CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    }
    DisposableEffect(scope) { onDispose { scope.cancel() } }
    val controller = remember(scope) {
        TalkNewConversationController(
            scope = scope,
            execute = { request -> currentExecute(request) },
            onCreated = { room -> currentOnCreated(room) },
        )
    }
    LaunchedEffect(controller) { controller.start() }

    val state = controller.state
    val trimmedQuery = state.userQuery.trim()
    val visibleCandidates = if (state.mode == TalkNewConversationMode.Group) {
        state.searchResults.filterNot { candidate -> state.selectedMembers.any { it.id == candidate.id } }
    } else {
        state.searchResults
    }
    val offerDirectEntry = trimmedQuery.isNotEmpty() &&
        visibleCandidates.none { it.id == trimmedQuery } &&
        (state.mode == TalkNewConversationMode.DirectMessage || state.selectedMembers.none { it.id == trimmedQuery })

    AlertDialog(
        onDismissRequest = { if (!state.creating) onDismiss() },
        title = { Text("New conversation") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(NextcloudSpacing.Medium),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(NextcloudSpacing.Small)) {
                    NextcloudFilterChip(
                        selected = state.mode == TalkNewConversationMode.DirectMessage,
                        onClick = { controller.setMode(TalkNewConversationMode.DirectMessage) },
                        enabled = !state.creating,
                        label = { Text("Direct message") },
                    )
                    NextcloudFilterChip(
                        selected = state.mode == TalkNewConversationMode.Group,
                        onClick = { controller.setMode(TalkNewConversationMode.Group) },
                        enabled = !state.creating,
                        label = { Text("Group") },
                    )
                }

                state.createError?.let { error ->
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }

                if (state.mode == TalkNewConversationMode.Group) {
                    OutlinedTextField(
                        value = state.roomName,
                        onValueChange = controller::setRoomName,
                        label = { Text("Group name") },
                        placeholder = { Text("e.g. Weekend plans") },
                        singleLine = true,
                        enabled = !state.creating,
                        modifier = Modifier.fillMaxWidth().testTag("talk-new-group-name"),
                    )
                    if (state.selectedMembers.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(NextcloudSpacing.Small),
                            verticalArrangement = Arrangement.spacedBy(NextcloudSpacing.Small),
                        ) {
                            state.selectedMembers.forEach { member ->
                                NextcloudFilterChip(
                                    selected = true,
                                    onClick = { controller.removeMember(member.id) },
                                    enabled = !state.creating,
                                    label = { Text(member.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    trailingIcon = {
                                        Icon(
                                            NextcloudIcons.Close,
                                            contentDescription = "Remove ${member.label}",
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = state.userQuery,
                    onValueChange = controller::setUserQuery,
                    label = {
                        Text(
                            if (state.mode == TalkNewConversationMode.DirectMessage) {
                                "User or username"
                            } else {
                                "Invite people (optional)"
                            },
                        )
                    },
                    placeholder = { Text("Search users or enter username") },
                    leadingIcon = { Icon(NextcloudIcons.Search, contentDescription = null) },
                    trailingIcon = {
                        when {
                            state.searching -> CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            state.userQuery.isNotEmpty() -> IconButton(
                                onClick = { controller.setUserQuery("") },
                                enabled = !state.creating,
                            ) {
                                Icon(NextcloudIcons.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    enabled = !state.creating,
                    modifier = Modifier.fillMaxWidth().testTag("talk-new-user-search"),
                )

                state.searchError?.let { error ->
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (offerDirectEntry || visibleCandidates.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (offerDirectEntry) {
                            item(key = "direct:$trimmedQuery") {
                                TalkUserCandidateRow(
                                    title = if (state.mode == TalkNewConversationMode.DirectMessage) {
                                        "Start chat with \"$trimmedQuery\""
                                    } else {
                                        "Add \"$trimmedQuery\""
                                    },
                                    subtitle = "Direct username",
                                    enabled = !state.creating,
                                    onClick = {
                                        if (state.mode == TalkNewConversationMode.DirectMessage) {
                                            controller.startDirectMessage(trimmedQuery)
                                        } else {
                                            controller.addMember(TalkAutocompleteUser(id = trimmedQuery, label = trimmedQuery))
                                        }
                                    },
                                )
                            }
                        }
                        items(visibleCandidates, key = TalkAutocompleteUser::id) { user ->
                            val subtitle = user.subline ?: user.id.takeIf { it != user.label }
                            TalkUserCandidateRow(
                                title = user.label,
                                subtitle = subtitle,
                                enabled = !state.creating,
                                onClick = {
                                    if (state.mode == TalkNewConversationMode.DirectMessage) {
                                        controller.startDirectMessage(user.id)
                                    } else {
                                        controller.addMember(user)
                                    }
                                },
                            )
                        }
                    }
                } else if (!state.searching && trimmedQuery.isNotEmpty() && state.searchError == null) {
                    Text(
                        text = "No matching users found.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            when (state.mode) {
                TalkNewConversationMode.Group -> Button(
                    onClick = controller::createGroup,
                    enabled = state.roomName.trim().isNotEmpty() && !state.creating,
                ) {
                    Text(if (state.creating) "Creating..." else "Create group")
                }
                TalkNewConversationMode.DirectMessage -> if (trimmedQuery.isNotEmpty()) {
                    Button(
                        onClick = { controller.startDirectMessage(trimmedQuery) },
                        enabled = !state.creating,
                    ) {
                        Text(if (state.creating) "Starting..." else "Start chat")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.creating) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun TalkUserCandidateRow(
    title: String,
    subtitle: String?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(NextcloudRadii.Small))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = NextcloudSpacing.Medium, vertical = NextcloudSpacing.Small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NextcloudSpacing.Medium),
    ) {
        Surface(color = NextcloudTheme.colors.appIconContainer, shape = CircleShape) {
            Icon(
                NextcloudIcons.Profile,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(6.dp).size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The conversation a list key moves to, or null when the key is not a list move. */
internal fun talkRoomKeyboardTarget(rooms: List<TalkRoom>, selectedToken: String?, key: Key): TalkRoom? {
    if (rooms.isEmpty()) return null
    val current = rooms.indexOfFirst { it.token == selectedToken }
    val index = when (key) {
        Key.DirectionUp -> if (current < 0) rooms.lastIndex else (current - 1).coerceAtLeast(0)
        Key.DirectionDown -> if (current < 0) 0 else (current + 1).coerceAtMost(rooms.lastIndex)
        Key.MoveHome -> 0
        Key.MoveEnd -> rooms.lastIndex
        else -> return null
    }
    return rooms[index].takeIf { index != current }
}

private val TALK_TWO_PANE_MIN_WIDTH = 840.dp
private val TALK_ROOM_PANE_WIDTH = 340.dp
