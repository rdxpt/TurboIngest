package com.rdxpt.eventsystem.controller;

import com.rdxpt.eventsystem.model.Event;
import com.rdxpt.eventsystem.storage.InMemoryStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;


public class EventControllerTest {
    private EventController controller;

    @BeforeEach
    void setUp(){
        // RESET the db before every single test
        InMemoryStore.DB.clear();
        controller = new EventController();
    }

    // Helper to create a valid event for tests
    private Event createEvent(String id, String eventTime, String receivedTime, long duration, int defects){
        Event e = new Event();
        e.setEventId(id);
        e.setMachineId("M-TEST");
        e.setEventTime(eventTime);
        e.setReceivedTime(receivedTime);
        e.setDurationMs(duration);
        e.setDefectCount(defects);
        return e;
    }

    // Test 1: Identical Duplicates -> Dedupe
    @Test
    void TestDeduplication_IdenticalPayload(){
        String now = Instant.now().toString();
        List<Event> batch = new ArrayList<>();

        // Adding same event twice
        batch.add(createEvent("E1", now, now, 1000, 0));
        batch.add(createEvent("E1", now, now, 1000, 0));

        Map<String, Object> response = controller.ingestBatch(batch);

        assertEquals(1, response.get("accepted"));
        assertEquals(1, response.get("deduped"));
        assertEquals(1, InMemoryStore.DB.size());
    }

    // Test 2: Newer payload wins -> Update
    @Test
    void testUpdate_NewerPayloadWins() throws InterruptedException{
        String eventTime = Instant.now().toString();
        
        String recv1 = Instant.now().toString();
        List<Event> batch1 = List.of(createEvent("E1", eventTime, recv1, 1000, 0));
        controller.ingestBatch(batch1);
        
        Thread.sleep(100);

        String recv2 = Instant.now().toString();
        List<Event> batch2 = List.of(createEvent("E1", eventTime, recv2, 9999, 5));
        Map<String, Object> response = controller.ingestBatch(batch2);

        assertEquals(1, response.get("updated"));
        assertEquals(9999, InMemoryStore.DB.get("E1").getDurationMs());
    }

    // Test 3: Older Payload Ignore
    @Test
    void testUpdate_OlderPayloadIgnored(){
        String eventTime = Instant.now().toString();
        String recvNew = Instant.now().toString();
        String recvOld = Instant.now().minusSeconds(100).toString();

        List<Event> batchNew = List.of(createEvent("E1", eventTime, recvNew, 5000, 0));
        controller.ingestBatch(batchNew);
        List<Event> batchOld = List.of(createEvent("E1", eventTime, recvOld, 5000, 0));
        controller.ingestBatch(batchOld);

        assertEquals(5000, InMemoryStore.DB.get("E1").getDurationMs());
    }

    // Test 4: Invalid Duration -> Reject
    @Test
    void testValidation_InvalidDuration(){
        String now = Instant.now().toString();
        // Duration -1
        List<Event> batch = List.of(createEvent("E1", now, now, -1, 0), createEvent("E2", now, now, 6*60*60*1000 + 1, 0));
        Map<String, Object> response = controller.ingestBatch(batch);

        assertEquals(2, response.get("rejected"));
        assertEquals(0, InMemoryStore.DB.size());
    }

    // Test 5: Future Event -> Reject
    @Test
    void testValidation_FutureEvent(){
        String future = Instant.now().plus(1, ChronoUnit.HOURS).toString();
        String now = Instant.now().toString();

        List<Event> batch = List.of(createEvent("E1", future, now, 1000, 0));
        Map<String, Object> response = controller.ingestBatch(batch);

        assertEquals(1, response.get("rejected"));
    }

    // Test 6: Defect Counts -1 -> Ignore in Totals
    @Test
    void testStats_IgnoreUnknownDefects(){
        String now = Instant.now().toString();
        List<Event> batch = new ArrayList<>();
        batch.add(createEvent("E1", now, now, 1000, 5));  // 5 defects
        batch.add(createEvent("E2", now, now, 1000, -1)); // Unknown (-1)

        controller.ingestBatch(batch);

        // Query
        String start = Instant.now().minusSeconds(60).toString();
        String end = Instant.now().plusSeconds(60).toString();

        Map<String, Object> response = controller.getStats("M-TEST", start, end);

        assertEquals(5, response.get("defectsCount")); // 5 proves -1 isnt added in the logic
    }

    // Test 7: Thread Safety (Concurrency)
    @Test
    void testThreadSafety() throws InterruptedException{
        int threadCount = 20;
        ExecutorService service = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);
        String id = "CONCURRENT_ID";
        
        for(int i=0; i<threadCount; i++){
            final int index = 1;
            service.submit(()-> {
                try{
                    String time = Instant.now().plusMillis(index).toString();
                    controller.ingestBatch(List.of(createEvent(id, time, time, 100 + index, 0)));
                } finally {
                    latch.countDown();
                }
            });
        }
        latch.await();
        assertEquals(1, InMemoryStore.DB.size());
    }
}
