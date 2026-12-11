package com.company.gateway.filter;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/fallback")
public class FallbackController {

    public record FallbackBody(String error, String message, String timestamp) {}

    @RequestMapping("/liferay")
    public ResponseEntity<FallbackBody> liferayFallback() {
        FallbackBody body = new FallbackBody(
                "LIFERAY_UNAVAILABLE",
                "Liferay service is temporarily unreachable. Please retry shortly.",
                Instant.now().toString()
        );
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    @RequestMapping("/spring")
    public ResponseEntity<FallbackBody> springFallback() {
        FallbackBody body = new FallbackBody(
                "SPRING_SERVICE_UNAVAILABLE",
                "Spring Boot API is temporarily unreachable. Please retry shortly.",
                Instant.now().toString()
        );
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }
}
