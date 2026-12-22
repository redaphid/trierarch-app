package app.trierarch.input;

/** A display host that can hand real touch points to the guest. */
public interface TouchEventSink {
    int DOWN = 0;
    int MOTION = 1;
    int UP = 2;
    int FRAME = 3;
    int CANCEL = 4;

    /** Whether the guest compositor listens for touch. */
    boolean isAvailable();

    void send(int action, int id, float x, float y, long timeMillis);
}
