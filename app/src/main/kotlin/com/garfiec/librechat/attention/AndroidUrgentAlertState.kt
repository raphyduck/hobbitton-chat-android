package com.garfiec.librechat.attention

import android.content.Context
import android.media.AudioManager
import com.garfiec.librechat.core.data.engine.PushKind
import com.garfiec.librechat.core.data.engine.PushMessage
import com.garfiec.librechat.shared.engine.UrgentAlertState
import kotlinx.coroutines.CoroutineScope

/**
 * Android's half of [UrgentAlertState]: reads the alarm volume, and posts a test alert through the
 * same channel and ring as a real one (01/01/2027).
 */
class AndroidUrgentAlertState(
    private val context: Context,
    private val notifier: AndroidAttentionNotifier,
    private val ringer: UrgentRinger,
) : UrgentAlertState {

    override fun alarmVolumeIsZero(): Boolean {
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        return audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0
    }

    override fun testRing(): Boolean {
        // A local id that no server message can take: the test is never mistaken for a replay.
        val message = PushMessage(
            id = "test-${System.currentTimeMillis()}",
            title = "",
            text = "",
            sessionId = null,
            kind = PushKind.QUESTION,
            urgent = true,
            time = System.currentTimeMillis() / 1000,
            expiresAtMs = System.currentTimeMillis() + URGENT_TEST_LIFETIME_MS,
        )
        return ringer.ring(message)
    }

    private companion object {
        /** A test rings as a real alert would: the same ring, then silent, and it expires on its own. */
        const val URGENT_TEST_LIFETIME_MS = 5 * 60_000L
    }
}
