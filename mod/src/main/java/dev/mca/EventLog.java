package dev.mca;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayDeque;
import java.util.Deque;

/** Ordered, bounded event queue that HTTP clients long-poll. Thread-safe. */
public final class EventLog {
    private final Deque<JsonObject> events = new ArrayDeque<>();
    private long seq = 0;

    public synchronized long emit(String type, JsonObject data) {
        JsonObject e = data == null ? new JsonObject() : data.deepCopy();
        e.addProperty("seq", ++seq);
        e.addProperty("type", type);
        e.addProperty("time", System.currentTimeMillis());
        events.addLast(e);
        while (events.size() > 2000) events.removeFirst();
        notifyAll();
        return seq;
    }

    public long emit(String type, String key, String value) {
        JsonObject o = new JsonObject();
        o.addProperty(key, value);
        return emit(type, o);
    }

    public synchronized long last() { return seq; }

    /** Events with seq > since; waits up to waitMs for at least one. */
    public synchronized JsonArray since(long since, long waitMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + waitMs;
        while (seq <= since) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) break;
            wait(left);
        }
        JsonArray out = new JsonArray();
        for (JsonObject e : events) if (e.get("seq").getAsLong() > since) out.add(e);
        return out;
    }
}
