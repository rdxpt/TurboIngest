package com.rdxpt.eventsystem.storage;

import com.rdxpt.eventsystem.model.Event;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryStore {
    public static final Map<String, Event> DB = new ConcurrentHashMap<>();

    public static void clear(){
        DB.clear();
    }
}
