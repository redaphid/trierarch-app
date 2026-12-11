package app.trierarch.wayland

import app.trierarch.input.TouchEventSink

/** Forwards touch points to the Wayland compositor. */
internal object WaylandTouchEventSink : TouchEventSink {
    override fun isAvailable(): Boolean = WaylandBridge.hasTouchClient()

    override fun send(action: Int, id: Int, x: Float, y: Float, timeMillis: Long) {
        WaylandBridge.touch(action, id, x, y, (timeMillis and 0x7fff_ffffL).toInt())
    }
}
