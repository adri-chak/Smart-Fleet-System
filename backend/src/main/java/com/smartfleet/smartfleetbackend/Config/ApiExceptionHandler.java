package com.smartfleet.smartfleetbackend.Config;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Spring Boot leaves the reason out of its default error body, so the app could only
 * show "Conflict". This sends the reason we wrote ourselves to the app.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleStatus(ResponseStatusException exception) {
        String reason = exception.getReason();
        return ResponseEntity.status(exception.getStatusCode())
                .headers(exception.getHeaders())
                .body(Map.of(
                        "status", exception.getStatusCode().value(),
                        "message", reason == null ? "The request could not be completed." : reason));
    }
}
