package com.rdxpt.eventsystem.controller;

import com.rdxpt.eventsystem.model.Event;
import com.rdxpt.eventsystem.storage.InMemoryStore;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
@RequestMapping("/events")

/**
 * REST endpoints for ingesting events and computing simple stats.
 */
public class EventController {

    // Validation constants (keep server-side rules in one place)
    private static final long MAX_DURATION_MS = 6*60*60*1000;
    private static final long FUTURE_THRESHOLD_MINUTES = 15;

    /**
     * Ingests a batch of events.
     *
     * <p>For each event we set a server-side received time, validate it, then either:
     * accept (new), dedupe (exact same payload), or update (newer receivedTime wins).</p>
     */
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
        // Atomic upsert on the per-eventId key (thread-safe under concurrency).
        // We use a 1-element array because lambdas need effectively-final captures.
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
    
    /**
     * Returns basic stats for a machine in a time window.
     */
    @GetMapping("/stats")
    public Map<String, Object> getStats(
        @RequestParam String machineId,
        @RequestParam String start,
        @RequestParam String end
    ){
        System.out.println("Stats Request - Machine: " + machineId + ", Start: " + start + ", End: " + end);

        try{
            Instant startTime = Instant.parse(start);
            Instant endTime = Instant.parse(end);

            // Calculate Window Duration in hours
            double windowHours = (endTime.getEpochSecond() - startTime.getEpochSecond()) / 3600.0;

            int eventsCount = 0;
            int defectsCount = 0;

            for(Event event : InMemoryStore.DB.values()){
                if(!event.getMachineId().equals(machineId)) continue;
                Instant eventTime = Instant.parse(event.getEventTime());
                if(eventTime.isBefore(startTime) || !eventTime.isBefore(endTime)) continue;

                eventsCount++;

                Integer eventDefects = event.getDefectCount();
                if(eventDefects != null && eventDefects != -1){
                    defectsCount += eventDefects;
                }
            }

            double avgDefectRate = windowHours > 0 ? defectsCount / windowHours : 0.0;

            String status = avgDefectRate < 2.0 ? "Healthy" : "Warning";

            Map<String, Object> response = new HashMap<>();
            response.put("machineId", machineId);
            response.put("start", start);
            response.put("end", end);
            response.put("eventsCount", eventsCount);
            response.put("defectsCount", defectsCount);
            response.put("avgDefectRate", Math.round(avgDefectRate * 100.0) / 100.0);
            response.put("status", status);

            System.out.println("Results - Events: " + eventsCount + ", Defects: " + defectsCount + ", Rate: " + avgDefectRate);

            return response;
        }catch(Exception e){
            System.out.println("Error Processing stats: " + e.getMessage());
            Map<String, Object> errorResponse = new HashMap<>();
            errorResponse.put("error", "invalid paramters: "+e.getMessage());
            return errorResponse;
        }
    }

    // Helper functions to emulate factoryId & lineId mapping.
    // In a real system these would likely come from a config/database/service.

    private String getFactoryForMachine(String machineId){
        return "F01"; // Mocked a map
    }
    private String getLineForMachine(String machineId){
        if(machineId.hashCode() % 2 == 0) return "Line-1";
        else return "Line-2";
    }
    private static class LineStatsAccumulator {
        long totalDefects = 0;
        long eventCount = 0;
    }

    /**
     * Returns the top lines by total defects for a factory within a time window.
     */
    @GetMapping("/stats/top-defect-lines")
    public List<Map<String, Object>> topDefectLines(
        @RequestParam(defaultValue = "F01") String factoryId,
        @RequestParam String start,
        @RequestParam String end,
        @RequestParam(defaultValue = "10") int limit
    ){
        System.out.println("Stats top defect lines reques - factory: " + factoryId + ", start: " + start + ", end: " + end + ", limit: " + limit);
        
        try{
            Instant startTime = Instant.parse(start);
            Instant endTime = Instant.parse(end);

            Map<String, LineStatsAccumulator> tempStats = new HashMap<>();
            
            for(Event event : InMemoryStore.DB.values()){
                String currentFactory = getFactoryForMachine(event.getMachineId());
                if(!currentFactory.equals(factoryId)) continue;

                Instant eventTime = Instant.parse(event.getEventTime());
                if(eventTime.isBefore(startTime) || !eventTime.isBefore(endTime)) continue;

                String lineId = getLineForMachine(event.getMachineId());

                LineStatsAccumulator stats = tempStats.computeIfAbsent(lineId, k -> new LineStatsAccumulator());
                stats.eventCount++;
                if(event.getDefectCount()!=null && event.getDefectCount()!=-1){
                    stats.totalDefects += event.getDefectCount();
                }
            }

            List<Map<String, Object>> responseList = new ArrayList<>();

            for(Map.Entry<String, LineStatsAccumulator> entry : tempStats.entrySet()){
                String lineId = entry.getKey();
                LineStatsAccumulator stats = entry.getValue();

                double defectsPercent = 0.0;
                if(stats.eventCount>0){
                    defectsPercent = (stats.totalDefects * 100.0) / stats.eventCount;
                    defectsPercent = Math.round(defectsPercent*100.0)/100.0;
                }

                Map<String, Object> lineData = new HashMap<>();
                lineData.put("lineId", lineId);
                lineData.put("totalDefects", stats.totalDefects);
                lineData.put("eventCount", stats.eventCount);
                lineData.put("defectsPercent", defectsPercent);

                responseList.add(lineData);
            }

            responseList.sort((a, b) -> {
                Long defectsA = (Long) a.get("totalDefects");
                Long defectsB = (Long) b.get("totalDefects");
                return defectsB.compareTo(defectsA);
            });

            if(responseList.size() > limit){
                responseList = responseList.subList(0, limit);
            }

            System.out.println("Returning top " + responseList.size() + " defect lines");
            return responseList;

        } catch (Exception e){
            System.out.println("Error processing stats (Top Defect Lines): " + e.getMessage());
            e.printStackTrace();

            List<Map<String, Object>> errorResponse = new ArrayList<>();
            Map<String, Object> error = new HashMap<>();
            error.put("error","Error processing stats (Top Defect Lines): " + e.getMessage());
            errorResponse.add(error);
            return errorResponse;
        }
    }
}