package io.github.ebookautoreader.lite

internal enum class Due { NONE, READ_END, NO_SPEECH }

/** One page, first observed speech only. Unknown is never silence. */
internal class Timing(private val noSpeechMs: Long) {
    private var idleSince: Long? = null
    private var heard = false
    fun reset() { idleSince = null; heard = false }
    fun sample(now: Long, busy: Boolean?, playing: Boolean?): Due {
        if (busy == null || playing == null) {
            reset()
            return Due.NONE
        }
        // Audio-only accessibility sounds (earcons) are not evidence of a TTS utterance.
        if (busy && playing) heard = true
        if (busy || playing) {
            idleSince = null
            return Due.NONE
        }
        // Short silent/failed synthesis requests must not be mistaken for a read page.
        // Only an observed playback followed by both states idle gets the fast path.
        if (heard) return Due.READ_END
        val since = idleSince ?: now.also { idleSince = it }
        return if (now - since >= noSpeechMs) Due.NO_SPEECH else Due.NONE
    }
}
