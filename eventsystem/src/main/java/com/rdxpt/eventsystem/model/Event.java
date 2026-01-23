package com.rdxpt.eventsystem.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@EqualsAndHashCode(exclude = {"receivedTime"})

/**
 * Event payload ingested by the API.
 *
 * <p>Note: {@code receivedTime} is server-assigned and intentionally excluded from
 * equality checks so that deduplication is based on the client payload, not arrival time.</p>
 */
public class Event {
    private String eventId;
    private String eventTime;
    private String receivedTime;
    private String machineId;
    private Long durationMs;
    private Integer defectCount;
}
