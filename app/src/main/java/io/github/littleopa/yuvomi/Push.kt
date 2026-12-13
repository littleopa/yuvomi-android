package io.github.littleopa.yuvomi

/** Hands UnifiedPush callbacks (service) over to a waiting page (activity). */
object Push {
    const val INSTANCE = "default"

    interface Listener {
        fun onEndpoint()
        fun onFailed(reason: String)
    }

    @Volatile
    var listener: Listener? = null
}
