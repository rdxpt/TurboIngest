package com.rdxpt.eventsystem.benchmark;

import com.rdxpt.eventsystem.controller.EventController;
import com.rdxpt.eventsystem.model.Event;
import com.rdxpt.eventsystem.storage.InMemoryStore;


import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Scanner;

/**
 * Small, interactive benchmark that generates synthetic events and runs them through
 * {@link EventController#ingestBatch(List)}.
 */
public class PerformanceBenchmark {
    public static void main(String[] args) {
        System.out.println("=== Performance Benchmark ===\n");

        InMemoryStore.DB.clear();

        EventController controller = new EventController();
        Scanner scanner = new Scanner(System.in);
        System.out.print("Enter number of events to generate (e.g., 10000): ");
        int count = 1000; // Default fallback
        if (scanner.hasNextInt()) {
            count = scanner.nextInt();
        }
        List<Event> events = generateEvent(count);
        System.out.println("Generated " + events.size() + " test events");
        scanner.close();
        System.out.println("Starting Benchmark...\n");

        // Benchmark: measure ingestion wall-clock time (ms)

        long startTime = System.currentTimeMillis();
        Map<String, Object> response = controller.ingestBatch(events);
        long endTime = System.currentTimeMillis();
        long duration = endTime - startTime;

        // Print results summary

        System.out.println("=== Results ===");
        System.out.println("Time taken: " + duration);
        System.out.println("Accepted: " + response.get("accepted"));
        System.out.println("Deduped: " + response.get("deduped"));
        System.out.println("Updated: " + response.get("updated"));
        System.out.println("Rejected: " + response.get("rejected"));
        System.out.println("\nDB Size: " + InMemoryStore.DB.size());
        // Throughput is events/sec (integer math, good enough for a quick sanity check).
        System.out.println("Throughput: " + (count / duration * 1000));

        if (duration < 1000) {
            System.out.println("\n✅ PASS: Processed 1000 events in "+ duration/1000.0 +"s (under 1 second)!");
        } else {
            System.out.println("\n❌ FAIL: Processed 1000 events in " + duration/1000.0 +"s (longer than 1 second");
        }
    }

    /**
     * Generates a deterministic-ish batch of synthetic events.
     */
    private static List<Event> generateEvent(int count){
        List<Event> events = new ArrayList<>();
        Instant baseTime = Instant.now().minusSeconds(3600);

        for(int i = 0; i < count; i++){
            Event event = new Event();
            event.setEventId("E-" + i);
            event.setMachineId("M-" + (i % 10)); // 10 different machines
            event.setEventTime(baseTime.plusMillis(i).toString());
            event.setReceivedTime(baseTime.plusMillis(i).toString());
            event.setDurationMs((long) (Math.random() * 10000 + 100)); // 100-10100ms
            event.setDefectCount((int) (Math.random() * 5)); // 0-4 defects
            events.add(event);
        }

        return events;
    }
}
