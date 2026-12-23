package com.tracemind.backend.workspace;

import java.security.Principal;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class WorkspaceNotificationController {

    private final WorkspaceNotificationService service;

    public WorkspaceNotificationController(
            WorkspaceNotificationService service) {
        this.service = service;
    }

    @GetMapping("/notifications")
    public ResponseEntity<Map<String, Object>> notifications(
            Principal principal,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        return response(service.notifications(
                actor(principal), page, size));
    }

    @GetMapping("/notifications/unread-count")
    public ResponseEntity<Map<String, Long>> unreadCount(
            Principal principal) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Map.of(
                        "unreadCount",
                        service.unreadCount(actor(principal))));
    }

    @PostMapping("/notifications/{notificationId}/read")
    public ResponseEntity<UserNotificationSummary> markRead(
            Principal principal,
            @PathVariable UUID notificationId) {

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.markRead(
                        actor(principal), notificationId));
    }

    @GetMapping("/workspaces/{workspaceId}/activity")
    public ResponseEntity<Map<String, Object>> activity(
            Principal principal,
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        return response(service.activity(
                actor(principal), workspaceId, page, size));
    }

    private static ResponseEntity<Map<String, Object>> response(
            Page<?> page) {

        Map<String, Object> result = Map.of(
                "content", page.getContent(),
                "page", page.getNumber(),
                "size", page.getSize(),
                "totalElements", page.getTotalElements(),
                "totalPages", page.getTotalPages());

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(result);
    }

    private static String actor(Principal principal) {

        if (principal == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required");
        }

        return principal.getName();
    }
}
