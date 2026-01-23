package com.rdxpt.eventsystem.storage;

import com.rdxpt.eventsystem.model.Event;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple in-memory store used by the controller and tests.
 *
 * <p>This is not persistent; it's meant for local experimentation/benchmarking.</p>
 */
public class InMemoryStore {
    public static final Map<String, Event> DB = new ConcurrentHashMap<>();

    /**
     * Clears the in-memory store (mainly used by tests/benchmarks).
     */
    public static void clear(){
        DB.clear();
    }
}
