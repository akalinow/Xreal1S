package com.virtualscreen.glasses

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService

data class Song(val title: String, val artist: String)

/** Android tells only apps with notification access what other apps play. This one does not look at notifications. */
class MusicAccess : NotificationListenerService()

object NowPlaying {
    fun component(context: Context) = ComponentName(context, MusicAccess::class.java)

    fun isAllowed(context: Context) =
        context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(context))

    /** The player to show and control: one that is playing, or else the last one used. Null if none, or not allowed. */
    fun find(context: Context): MediaController? {
        if (!isAllowed(context)) return null
        val sessions = try {
            context.getSystemService(MediaSessionManager::class.java).getActiveSessions(component(context))
        } catch (_: SecurityException) {
            return null // the user has just taken the access away
        }
        return sessions.filter { song(it) != null }.let { all -> all.firstOrNull(::isPlaying) ?: all.firstOrNull() }
    }

    fun isPlaying(player: MediaController) = player.playbackState?.state == PlaybackState.STATE_PLAYING

    fun song(player: MediaController): Song? {
        val about = player.metadata
        fun text(key: String) = about?.getText(key)?.toString().orEmpty()
        val title = text(MediaMetadata.METADATA_KEY_TITLE).ifBlank { text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) }
        if (title.isBlank()) return null
        return Song(title, text(MediaMetadata.METADATA_KEY_ARTIST).ifBlank { text(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) })
    }
}
