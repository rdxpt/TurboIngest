package com.rdxpt.eventsystem.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@EqualsAndHashCode(exclude = {"receivedTime"})

public class Event {
    private String eventId;
    private String eventTime;
    private String receivedTime;
    private String machineId;
    private Long durationMs;
    private Integer defectCount;
}
