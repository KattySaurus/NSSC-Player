package com.ssc.transmitter

import android.os.Handler
import android.os.Looper
import java.util.ArrayDeque

/**
 * Process-scoped bridge between MediaSession/AVRCP and the player UI.
 *
 * MediaSession callbacks must not depend on an Activity BroadcastReceiver:
 * an Activity can be recreated while the foreground playback service remains
 * alive. Commands are delivered on the main thread and briefly buffered during
 * that recreation window instead of being silently lost.
 *
 * The playback engine/queue remain application-scoped; this bridge deliberately
 * does not create a second audio path or alter the USB-HCI/SSC transport.
 */
class MediaCommandRouter(private val log: (String) -> Unit) {
    data class Command(
        val name: String,
        val positionMs: Long = 0L,
        val volumePercent: Int = 30
    )

    private val main = Handler(Looper.getMainLooper())
    private val pending = ArrayDeque<Command>()
    private var owner: Any? = null
    private var sink: ((Command) -> Unit)? = null
    private val maxPending = 32

    @Synchronized
    fun attach(activity: Any, commandSink: (Command) -> Unit) {
        owner = activity
        sink = commandSink
        val waiting = pending.toList()
        pending.clear()
        if (waiting.isNotEmpty()) log("Media command router attached; replaying ${waiting.size} buffered command(s)")
        waiting.forEach { deliver(commandSink, it) }
    }

    @Synchronized
    fun detach(activity: Any) {
        if (owner === activity) {
            owner = null
            sink = null
            log("Media command router detached; service remains available")
        }
    }

    fun dispatch(command: Command) {
        val target: ((Command) -> Unit)?
        synchronized(this) {
            target = sink
            if (target == null) {
                if (pending.size == maxPending) pending.removeFirst()
                pending.addLast(command)
                log("Media command buffered pending Activity recreation: ${command.name}")
                return
            }
        }
        deliver(target, command)
    }

    private fun deliver(target: (Command) -> Unit, command: Command) {
        main.post {
            val stillCurrent = synchronized(this) { sink === target }
            if (stillCurrent) {
                log("Media command delivered to player: ${command.name}")
                try {
                    target(command)
                } catch (t: Throwable) {
                    log("Media command handler failed for ${command.name}: ${t.javaClass.simpleName}: ${t.message}")
                }
            } else {
                synchronized(this) {
                    if (pending.size == maxPending) pending.removeFirst()
                    pending.addLast(command)
                }
                log("Media command re-buffered during Activity transition: ${command.name}")
            }
        }
    }
}
