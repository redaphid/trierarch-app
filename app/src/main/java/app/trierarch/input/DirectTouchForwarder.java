package app.trierarch.input;

import android.view.MotionEvent;

/** Passes every finger to the guest as a touch point, without pointer emulation. */
public final class DirectTouchForwarder {
    private final TouchEventSink sink;
    private boolean active;

    public DirectTouchForwarder(TouchEventSink sink) {
        this.sink = sink;
    }

    /**
     * Returns false when the guest has no touch support, so the caller emulates
     * a pointer instead. The choice is made at the first finger and holds until
     * the last one lifts.
     */
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            cancel();
            active = sink.isAvailable();
        }
        if (!active) return false;
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                send(TouchEventSink.DOWN, event, event.getActionIndex());
                break;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < event.getPointerCount(); i++) {
                    send(TouchEventSink.MOTION, event, i);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                send(TouchEventSink.UP, event, event.getActionIndex());
                break;
            case MotionEvent.ACTION_CANCEL:
                cancel();
                return true;
            default:
                return true;
        }
        sink.send(TouchEventSink.FRAME, 0, 0f, 0f, event.getEventTime());
        if (action == MotionEvent.ACTION_UP) active = false;
        return true;
    }

    public void cancel() {
        if (!active) return;
        active = false;
        sink.send(TouchEventSink.CANCEL, 0, 0f, 0f, 0L);
    }

    private void send(int action, MotionEvent event, int index) {
        sink.send(action, event.getPointerId(index), event.getX(index), event.getY(index),
                event.getEventTime());
    }
}
