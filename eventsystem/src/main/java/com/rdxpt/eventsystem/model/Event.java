package com.rdxpt.eventsystem.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@EqualsAndHashCode(exclude = {"recievedTime"})

public class Event {
    private String eventId;
    private String eventTime;
    private String recievedTime;
    private String machineId;
    private long durationMs;
    private Integer defectCount;
}
