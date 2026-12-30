package com.vineyard.fastgit.app.utils

import com.vineyard.fastgit.app.models.FileItem
import com.vineyard.fastgit.app.models.Repository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class TransferType {
    IMPORT_REPO,
    UPLOAD_ZIP,
    UPLOAD_FILE,
    DOWNLOAD_ARTIFACT
}

data class TransferState(
    val type: TransferType = TransferType.UPLOAD_FILE,
    val title: String = "",
    val subtitle: String = "",
    val step: String = "",
    val current: Int = 0,
    val total: Int = 0,
    val progress: Float = 0f,
    val isIndeterminate: Boolean = false,
    val isActive: Boolean = false,
    val isMinimized: Boolean = false,
    val canCancel: Boolean = true,
    val owner: String = "",
    val repoName: String = ""
)

data class TransferCompletionEvent(
    val type: TransferType,
    val owner: String,
    val repoName: String,
    val targetPath: String = "",
    val success: Boolean,
    val message: String,
    val newlyExtractedTree: List<FileItem>? = null,
    val addedFileItem: FileItem? = null,
    val addedRepository: Repository? = null
)

object TransferStateHolder {
    private val _state = MutableStateFlow(TransferState())
    val state: StateFlow<TransferState> = _state.asStateFlow()

    private val _completionEvents = MutableSharedFlow<TransferCompletionEvent>(
        extraBufferCapacity = 16
    )
    val completionEvents: SharedFlow<TransferCompletionEvent> = _completionEvents.asSharedFlow()

    fun startTransfer(
        type: TransferType,
        title: String,
        subtitle: String,
        step: String,
        owner: String = "",
        repoName: String = "",
        current: Int = 0,
        total: Int = 0,
        progress: Float = 0f,
        isIndeterminate: Boolean = true,
        canCancel: Boolean = true
    ) {
        _state.value = TransferState(
            type = type,
            title = title,
            subtitle = subtitle,
            step = step,
            current = current,
            total = total,
            progress = progress.coerceIn(0f, 1f),
            isIndeterminate = isIndeterminate,
            isActive = true,
            isMinimized = false,
            canCancel = canCancel,
            owner = owner,
            repoName = repoName
        )
    }

    fun updateProgress(
        step: String,
        progress: Float,
        current: Int = _state.value.current,
        total: Int = _state.value.total,
        isIndeterminate: Boolean = false
    ) {
        _state.update { currentState ->
            if (!currentState.isActive) return@update currentState
            currentState.copy(
                step = step,
                progress = progress.coerceIn(0f, 1f),
                current = current,
                total = total,
                isIndeterminate = isIndeterminate
            )
        }
    }

    fun minimize() {
        _state.update { currentState ->
            if (!currentState.isActive) currentState else currentState.copy(isMinimized = true)
        }
    }

    fun maximize() {
        _state.update { currentState ->
            if (!currentState.isActive) currentState else currentState.copy(isMinimized = false)
        }
    }

    fun finishAndEmit(event: TransferCompletionEvent) {
        _state.value = TransferState()
        _completionEvents.tryEmit(event)
    }

    fun clearState() {
        _state.value = TransferState()
    }
}