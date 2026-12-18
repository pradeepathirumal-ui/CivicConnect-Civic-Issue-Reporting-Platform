package com.civic.connect.controller;

import com.civic.connect.dto.AuthRequest;
import com.civic.connect.dto.AuthResponse;
import com.civic.connect.dto.RegisterRequest;
import com.civic.connect.dto.UserResponse;
import com.civic.connect.security.UserPrincipal;
import com.civic.connect.service.AuthService;
import com.civic.connect.service.OtpService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final OtpService otpService;

    public AuthController(AuthService authService, OtpService otpService) {
        this.authService = authService;
        this.otpService = otpService;
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@RequestBody AuthRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }

    @PostMapping("/register")
    public ResponseEntity<UserResponse> register(@RequestBody RegisterRequest request) {
        return ResponseEntity.ok(authService.register(request));
    }

    @PostMapping("/logout")
    public ResponseEntity<java.util.Map<String, Object>> logout(@RequestHeader(value = "Authorization", required = false) String authHeader) {
        return ResponseEntity.ok(authService.logout(authHeader));
    }

    @PostMapping("/send-email-otp")
    public ResponseEntity<Map<String, Object>> sendEmailOtp(@RequestBody Map<String, String> payload) {
        return ResponseEntity.ok(otpService.sendEmailOtp(payload.get("email")));
    }

    @PostMapping("/verify-email-otp")
    public ResponseEntity<Map<String, Object>> verifyEmailOtp(@RequestBody Map<String, String> payload) {
        return ResponseEntity.ok(otpService.verifyEmailOtp(payload.get("email"), payload.get("otp")));
    }

    @PostMapping("/send-mobile-otp")
    public ResponseEntity<Map<String, Object>> sendMobileOtp(@RequestBody Map<String, String> payload) {
        return ResponseEntity.ok(otpService.sendMobileOtp(payload.get("mobile")));
    }

    @PostMapping("/verify-mobile-otp")
    public ResponseEntity<Map<String, Object>> verifyMobileOtp(@RequestBody Map<String, String> payload) {
        return ResponseEntity.ok(otpService.verifyMobileOtp(payload.get("mobile"), payload.get("otp")));
    }

    @PostMapping("/send-reset-otp")
    public ResponseEntity<Map<String, Object>> sendResetOtp(@RequestBody Map<String, String> payload) {
        return ResponseEntity.ok(otpService.sendResetOtp(payload.get("target")));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Map<String, Object>> resetPassword(@RequestBody Map<String, String> payload) {
        return ResponseEntity.ok(otpService.resetPassword(payload.get("target"), payload.get("newPassword")));
    }

    @GetMapping("/me")
    public ResponseEntity<UserResponse> getCurrentUser(@AuthenticationPrincipal UserPrincipal currentUser) {
        if (currentUser == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(UserResponse.builder()
                .id(currentUser.getId())
                .email(currentUser.getUsername())
                .role(currentUser.getAuthorities().stream().findFirst().map(a -> a.getAuthority()).orElse("ROLE_CITIZEN"))
                .build());
    }
}
