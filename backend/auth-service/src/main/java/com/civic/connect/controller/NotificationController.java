package com.civic.connect.controller;

import com.civic.connect.model.Notification;
import com.civic.connect.model.User;
import com.civic.connect.repository.NotificationRepository;
import com.civic.connect.repository.UserRepository;
import com.civic.connect.security.UserPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;

    public NotificationController(NotificationRepository notificationRepository, UserRepository userRepository) {
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> getNotifications(@AuthenticationPrincipal UserPrincipal user) {
        Long userId = user != null ? user.getId() : null;
        if (userId == null) {
            userId = userRepository.findAll().stream().findFirst().map(User::getId).orElse(null);
        }
        if (userId == null) {
            return ResponseEntity.ok(List.of());
        }

        List<Notification> list = notificationRepository.findByUserIdOrderByCreatedAtDesc(userId);
        if (list.isEmpty()) {
            list = seedDefaultNotificationsForUser(userId);
        }

        List<Map<String, Object>> response = list.stream().map(n -> {
            Map<String, Object> map = new HashMap<>();
            map.put("id", n.getId());
            map.put("title", n.getTitle());
            map.put("message", n.getMessage());
            map.put("type", n.getType());
            map.put("readStatus", n.getReadStatus() != null ? n.getReadStatus() : false);
            map.put("read", n.getReadStatus() != null ? n.getReadStatus() : false);
            map.put("createdAt", n.getCreatedAt());
            return map;
        }).collect(Collectors.toList());

        return ResponseEntity.ok(response);
    }

    private List<Notification> seedDefaultNotificationsForUser(Long userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) return List.of();

        String role = u.getRole() != null ? u.getRole().getName().toUpperCase() : "ROLE_CITIZEN";
        List<Notification> seeds = new ArrayList<>();

        if (role.contains("ADMIN")) {
            seeds.add(Notification.builder()
                    .user(u)
                    .title("New Civic Complaints Synced")
                    .message("Active civic complaints across districts have been routed to their respective department heads.")
                    .type("SYSTEM_ALERT")
                    .readStatus(false)
                    .build());
            seeds.add(Notification.builder()
                    .user(u)
                    .title("Department & Worker Directory Active")
                    .message("All 7 civic departments and district field teams are online and ready for complaint assignment.")
                    .type("ADMIN_UPDATE")
                    .readStatus(false)
                    .build());
        } else if (role.contains("DEPARTMENT_HEAD") || role.contains("DEPT_HEAD")) {
            String deptName = u.getDepartment() != null ? u.getDepartment().getName() : "your department";
            seeds.add(Notification.builder()
                    .user(u)
                    .title("Department Queue Ready")
                    .message("New citizen complaints for " + deptName + " are ready for worker assignment and deadline tracking.")
                    .type("COMPLAINT_ASSIGNED")
                    .readStatus(false)
                    .build());
            seeds.add(Notification.builder()
                    .user(u)
                    .title("Verification Reminders")
                    .message("Please review any work submitted for verification by your field workers.")
                    .type("VERIFICATION_PENDING")
                    .readStatus(false)
                    .build());
        } else if (role.contains("WORKER")) {
            seeds.add(Notification.builder()
                    .user(u)
                    .title("Field Task Portal Active")
                    .message("Check My Tasks for newly assigned complaints, work deadlines, and completion photo uploads.")
                    .type("TASK_ASSIGNED")
                    .readStatus(false)
                    .build());
            seeds.add(Notification.builder()
                    .user(u)
                    .title("Completion Evidence Reminder")
                    .message("Remember to upload an After Photo and remarks before submitting any task for verification.")
                    .type("WORK_REMINDER")
                    .readStatus(false)
                    .build());
        } else {
            seeds.add(Notification.builder()
                    .user(u)
                    .title("Welcome to CivicConnect")
                    .message("You can submit civic complaints with photo or voice evidence and track resolution in real time.")
                    .type("COMPLAINT_SUBMITTED")
                    .readStatus(false)
                    .build());
            seeds.add(Notification.builder()
                    .user(u)
                    .title("Real-Time Complaint Tracking")
                    .message("Use Track Complaint to view your 12-step progress timeline and before/after resolution photos.")
                    .type("SYSTEM_UPDATE")
                    .readStatus(false)
                    .build());
        }

        return notificationRepository.saveAll(seeds);
    }

    @PutMapping("/{id}/read")
    public ResponseEntity<Void> markAsRead(@PathVariable("id") Long id) {
        notificationRepository.findById(id).ifPresent(n -> {
            n.setReadStatus(true);
            notificationRepository.save(n);
        });
        return ResponseEntity.ok().build();
    }

    @PutMapping("/read-all")
    public ResponseEntity<Void> markAllAsRead(@AuthenticationPrincipal UserPrincipal user) {
        Long userId = user != null ? user.getId() : null;
        if (userId == null) return ResponseEntity.ok().build();
        List<Notification> list = notificationRepository.findByUserIdOrderByCreatedAtDesc(userId);
        list.forEach(n -> n.setReadStatus(true));
        notificationRepository.saveAll(list);
        return ResponseEntity.ok().build();
    }
}
