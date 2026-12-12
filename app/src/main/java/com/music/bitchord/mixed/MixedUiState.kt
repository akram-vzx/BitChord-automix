package com.music.bitchord.mixed

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the rest of the app needs to know about the mixed playlist screen. */
object MixedUiState {
    private val _editorOpen = MutableStateFlow(false)

    /** True while a transition is being edited, so the page chrome behind it can step out of the way. */
    val editorOpen: StateFlow<Boolean> = _editorOpen

    internal fun setEditorOpen(open: Boolean) {
        _editorOpen.value = open
    }

    private val _pageActions = MutableStateFlow<MixedPageActions?>(null)

    /** What the host's three-dots menu offers while a mixed playlist's page is open. */
    val pageActions: StateFlow<MixedPageActions?> = _pageActions

    internal fun setPageActions(actions: MixedPageActions?) {
        _pageActions.value = actions
    }
}

/** The mixed playlist page's own actions, handed to the three-dots menu in the host's top bar. */
class MixedPageActions(
    val pending: Int,
    val onRename: () -> Unit,
    val onRetry: () -> Unit,
    val onDelete: () -> Unit,
)
