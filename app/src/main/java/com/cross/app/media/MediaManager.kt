package com.cross.app.media

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.util.Log
import android.view.KeyEvent
import com.cross.app.ble.MessageType
import com.cross.app.ble.ProtocolMessage
import com.cross.app.notifications.CrossNotificationListenerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Read-only phone playback state exposed to the watch; commands arrive from the watch over BLE. */
data class MediaState(
    val title: String = "Nothing playing",
    val artist: String = "",
    val album: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val packageName: String? = null,
)

class MediaManager(private val context: Context) {
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val _state = MutableStateFlow(MediaState())
    val state: StateFlow<MediaState> = _state.asStateFlow()
    var onStateChanged: ((MediaState) -> Unit)? = null
    private var controller: MediaController? = null

    init {
        runCatching {
            manager?.addOnActiveSessionsChangedListener(activeSessionsListener, ComponentName(context, CrossNotificationListenerService::class.java))
        }.onFailure { Log.w("MediaManager", "Could not observe active media sessions", it) }
    }

    fun refresh() {
        val sessions = runCatching { manager?.getActiveSessions(ComponentName(context, CrossNotificationListenerService::class.java)) }.getOrNull().orEmpty()
        updateController(sessions)
    }

    /** Refreshes and clears a paused media session when its phone notification disappears. */
    fun onNotificationRemoved(packageName: String) {
        if (controller?.packageName != packageName) return
        refresh()
        if (controller?.packageName == packageName && !_state.value.isPlaying) {
            clearController()
        }
    }

    fun handle(message: ProtocolMessage) {
        if (message.type != MessageType.MEDIA_COMMAND) return
        when (JSONObject(message.payloadJson).optString("command")) {
            "play" -> controller?.transportControls?.play()
            "pause" -> controller?.transportControls?.pause()
            "toggle", "play_pause" -> controller?.transportControls?.let { if (_state.value.isPlaying) it.pause() else it.play() }
            "next" -> skipToNext()
            "previous" -> skipToPrevious()
            "volume_up" -> adjustVolume(AudioManager.ADJUST_RAISE)
            "volume_down" -> adjustVolume(AudioManager.ADJUST_LOWER)
        }
        refresh()
        Log.d("MediaManager", "Handled media command ${message.payloadJson}")
    }

    /** Adjusts the active media session volume, falling back to the phone music stream. */
    fun adjustVolume(direction: Int) {
        if (controller != null) {
            controller?.adjustVolume(direction, AudioManager.FLAG_SHOW_UI)
        } else {
            audioManager?.adjustSuggestedStreamVolume(direction, AudioManager.STREAM_MUSIC, AudioManager.FLAG_SHOW_UI)
        }
    }

    /** Uses the active session action when advertised, then falls back to Android's global media key path. */
    private fun skipToNext() {
        val activeController = controller
        val supportsSkip = activeController?.playbackState?.actions?.let { actions ->
            actions.and(android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT) != 0L
        } == true
        if (supportsSkip) {
            activeController?.transportControls?.skipToNext()
        } else {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
        }
    }

    private fun skipToPrevious() {
        val activeController = controller
        val supportsSkip = activeController?.playbackState?.actions?.let { actions ->
            actions.and(android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L
        } == true
        if (supportsSkip) {
            activeController?.transportControls?.skipToPrevious()
        } else {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
    }

    private fun dispatchMediaKey(keyCode: Int) {
        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private val activeSessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { sessions ->
        updateController(sessions.orEmpty())
    }

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: android.media.session.PlaybackState?) { publish(controller) }
        override fun onMetadataChanged(metadata: android.media.MediaMetadata?) { publish(controller) }
        override fun onSessionDestroyed() { refresh() }
    }

    private fun publish(value: MediaController?) {
        val metadata = value?.metadata
        val playback = value?.playbackState
        _state.value = MediaState(
            title = metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: "Nothing playing",
            artist = metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            album = metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM),
            isPlaying = playback?.state == android.media.session.PlaybackState.STATE_PLAYING,
            positionMs = playback?.position ?: 0L,
            durationMs = metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            packageName = value?.packageName,
        )
        onStateChanged?.invoke(_state.value)
    }

    private fun updateController(sessions: List<MediaController>) {
        val next = sessions.firstOrNull { session ->
            val state = session.playbackState?.state
            state == null || state !in setOf(
                android.media.session.PlaybackState.STATE_NONE,
                android.media.session.PlaybackState.STATE_STOPPED,
                android.media.session.PlaybackState.STATE_ERROR,
            )
        }
        if (controller?.sessionToken != next?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = next?.also { it.registerCallback(callback) }
        }
        publish(controller)
    }

    private fun clearController() {
        controller?.unregisterCallback(callback)
        controller = null
        publish(null)
    }
}
