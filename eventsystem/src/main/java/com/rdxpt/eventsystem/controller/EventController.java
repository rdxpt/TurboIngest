package com.rdxpt.eventsystem.controller;

import com.rdxpt.eventsystem.model.Event;
import com.rdxpt.eventsystem.storage.InMemoryStore;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
@RequestMapping("/events")

public class EventController {

    //validation constants
    private static final long MAX_DURATION_MS = 6*60*60*1000;
    private static final long FUTURE_THRESHOLD_MINUTES = 15;

    @PostMapping("/batch")
    public Map<String, Object> ingestBatch(@RequestBody List<Event> events){
        int accepted = 0;
        int deduped = 0;
        int updated = 0;
        int rejected = 0;
        List<Map<String,String>> rejections = new ArrayList<>();

        for(Event event : events){
            // Set receivedTime on server
            event.setReceivedTime(Instant.now().toString());

            // validate event

            String validationError = validateEvent(event);

            if(validationError != null){
                rejected++;
                Map<String, String> rejection = new HashMap<>();
                rejection.put("eventId", event.getEventId());
                rejection.put("reason", validationError);
                rejections.add(rejection);
                continue;
            }

            String result = processEvent(event);
            switch (result) {
                case "ACCEPTED":
                    accepted++;
                    break;
                case "DEDUPED":
                    deduped++;
                    break;
                case "UPDATED":
                    updated++;
                    accepted++;
                    break;
            
                default:
                    break;
            }
            
        }

        Map<String, Object> respone = new HashMap<>();
        respone.put("accepted", accepted);
        respone.put("deduped", deduped);
        respone.put("updated", updated);
        respone.put("rejected", rejected);
        respone.put("rejections", rejections);

        return respone;
    }

    // Validates the event on basis of the rules
    private String validateEvent(Event event){

        // Rule 1 : Check durationMs
        if(event.getDurationMs() == null) return "MISSING_DURATION";
        if(event.getDurationMs() < 0) return "INVALID_DURATION_NEGATIVE";
        if(event.getDurationMs() > MAX_DURATION_MS) return "INVALID_DURATION_TOO_LONG";

        // Rule 2 : Check eventTime
        try{
            Instant eventTime = Instant.parse(event.getEventTime());
            Instant now = Instant.now();
            Instant maxAllowedTime = now.plus(FUTURE_THRESHOLD_MINUTES, ChronoUnit.MINUTES);
            if(eventTime.isAfter(maxAllowedTime)) return "INVALID_TIME_TOO_FAR_IN_FUTURE";
        } catch(Exception e){
            return "INVALID_TIME_FORMAT";
        }
        return null;
    }

    private String processEvent(Event event){
        final String[] result = new String[1];
        InMemoryStore.DB.compute(event.getEventId(), (id, existingEvent) -> {
            // Case 1 : New Event
            if(existingEvent == null){
                result[0] = "ACCEPTED";
                return event;
            }

            // Case 2 : Exact Duplicate (same payload)
            if(existingEvent.equals(event)){
                result[0] = "DEDUPED";
                return existingEvent;
            }

            // Case 3 : Different payload - considering newer
            try{
                Instant existingTime = Instant.parse(existingEvent.getReceivedTime());
                Instant newTime = Instant.parse(event.getReceivedTime());

                if(newTime.isAfter(existingTime)){
                    result[0] = "UPDATED";
                    return event;
                } else{
                    result[0] = "DEDUPED";
                    return existingEvent;
                }
            }catch(Exception e){
                result[0] = "UPDATED";
                return event;
            }
        });
        return result[0];
    }
}
