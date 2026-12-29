package com.smartfleet.smartfleetbackend.dto;

import java.time.LocalDateTime;

/** A truck that is currently held by a driver, with its unfinished trip if there is one. */
public record ActiveAssignmentResponse(
        Long assignmentId,
        Long vehicleId,
        String registrationNumber,
        Long driverId,
        String driverName,
        LocalDateTime assignedAt,
        Long tripId,
        String tripStatus) {
}
