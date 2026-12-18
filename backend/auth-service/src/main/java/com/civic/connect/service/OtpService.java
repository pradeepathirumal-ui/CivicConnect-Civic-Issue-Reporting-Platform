package com.civic.connect.service;

import com.civic.connect.model.User;
import com.civic.connect.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class OtpService {

    private static final long OTP_TTL_SECONDS = 300; // 5 minutes
    private final SecureRandom random = new SecureRandom();
    private final Map<String, OtpEntry> otpStore = new ConcurrentHashMap<>();

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Autowired(required = false)
    private JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String mailUsername;

    @Value("${spring.mail.password:}")
    private String mailPassword;

    public OtpService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    private static class OtpEntry {
        final String otp;
        final Instant expiresAt;

        OtpEntry(String otp, Instant expiresAt) {
            this.otp = otp;
            this.expiresAt = expiresAt;
        }
    }

    private String generateOtp() {
        int code = 100000 + random.nextInt(900000);
        return String.valueOf(code);
    }

    private boolean isMailConfigured() {
        return mailSender != null
                && mailUsername != null && !mailUsername.trim().isEmpty()
                && mailPassword != null && !mailPassword.trim().isEmpty();
    }

    public Map<String, Object> sendEmailOtp(String rawEmail) {
        if (rawEmail == null || !rawEmail.contains("@")) {
            throw new RuntimeException("Please provide a valid email address");
        }
        String email = rawEmail.trim().toLowerCase();
        String otp = generateOtp();
        otpStore.put("EMAIL:" + email, new OtpEntry(otp, Instant.now().plusSeconds(OTP_TTL_SECONDS)));

        Map<String, Object> res = new HashMap<>();
        if (isMailConfigured()) {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(mailUsername);
            message.setTo(email);
            message.setSubject("CivicConnect - Email Verification OTP");
            message.setText("Your CivicConnect verification OTP is: " + otp + "\n\nThis code is valid for 5 minutes. Do not share it with anyone.");
            mailSender.send(message);
            res.put("message", "OTP sent to " + email + ". Please check your inbox.");
            res.put("sentViaEmail", true);
        } else {
            System.out.println("[CivicConnect OTP] Email: " + email + " -> OTP: " + otp);
            res.put("message", "OTP generated for " + email + " (configure SMTP in application.properties to send real emails)");
            res.put("demoOtp", otp);
            res.put("sentViaEmail", false);
        }
        return res;
    }

    public Map<String, Object> verifyEmailOtp(String rawEmail, String otp) {
        String email = rawEmail != null ? rawEmail.trim().toLowerCase() : "";
        boolean verified = verifyKey("EMAIL:" + email, otp);
        return Map.of("verified", verified, "message", verified ? "Email verified successfully" : "Invalid or expired OTP");
    }

    public Map<String, Object> sendMobileOtp(String rawMobile) {
        String mobile = rawMobile != null ? rawMobile.replaceAll("\\D", "") : "";
        if (mobile.length() < 10) {
            throw new RuntimeException("Please provide a valid 10-digit mobile number");
        }
        String otp = generateOtp();
        otpStore.put("MOBILE:" + mobile, new OtpEntry(otp, Instant.now().plusSeconds(OTP_TTL_SECONDS)));
        System.out.println("[CivicConnect OTP] Mobile: " + mobile + " -> OTP: " + otp);

        Map<String, Object> res = new HashMap<>();
        res.put("message", "OTP sent to +91 " + mobile);
        res.put("demoOtp", otp);
        return res;
    }

    public Map<String, Object> verifyMobileOtp(String rawMobile, String otp) {
        String mobile = rawMobile != null ? rawMobile.replaceAll("\\D", "") : "";
        boolean verified = verifyKey("MOBILE:" + mobile, otp);
        return Map.of("verified", verified, "message", verified ? "Mobile verified successfully" : "Invalid or expired OTP");
    }

    public Map<String, Object> sendResetOtp(String rawTarget) {
        if (rawTarget == null || rawTarget.trim().isEmpty()) {
            throw new RuntimeException("Email or mobile number is required");
        }
        String target = rawTarget.trim();
        userRepository.findByEmailOrMobile(target, target)
                .orElseThrow(() -> new RuntimeException("No account found with " + target));

        if (target.contains("@")) {
            return sendEmailOtp(target);
        } else {
            return sendMobileOtp(target);
        }
    }

    @Transactional
    public Map<String, Object> resetPassword(String rawTarget, String newPassword) {
        if (rawTarget == null || newPassword == null || newPassword.length() < 6) {
            throw new RuntimeException("Valid target and password (min 6 chars) are required");
        }
        String target = rawTarget.trim();
        User user = userRepository.findByEmailOrMobile(target, target)
                .orElseThrow(() -> new RuntimeException("User not found"));
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        return Map.of("message", "Password reset successfully!");
    }

    private boolean verifyKey(String key, String otp) {
        if (otp == null || otp.trim().isEmpty()) return false;
        OtpEntry entry = otpStore.get(key);
        if (entry == null) return false;
        if (Instant.now().isAfter(entry.expiresAt)) {
            otpStore.remove(key);
            return false;
        }
        if (entry.otp.equals(otp.trim())) {
            otpStore.remove(key);
            return true;
        }
        return false;
    }
}
