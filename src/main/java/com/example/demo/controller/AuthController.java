package com.example.demo.controller;

import java.time.LocalDateTime;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.example.demo.model.RefreshToken;
import com.example.demo.model.UserModel;
import com.example.demo.repository.UsersRepository;
import com.example.demo.service.JwtService;
import com.example.demo.service.UserService;
import com.example.demo.repository.RefreshTokenRepository;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;
    private final JwtService jwtService;
    private final UsersRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;

    // ================= SIGNUP =================
    @PostMapping("/signup")
    public Object signup(@RequestBody UserModel user) {
        return userService.registerUser(user);
    }

    // ================= LOGIN =================
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody UserModel req,
                                   HttpServletResponse response) {

        UserModel user = userRepository.findByEmail(req.getEmail())
                .orElseThrow(() -> new RuntimeException("Invalid credentials"));

        if (!userService.authenticateUser(req.getEmail(), req.getPassword())) {
            throw new RuntimeException("Invalid credentials");
        }

        String accessToken = jwtService.generateAccessToken(user.getEmail());
        String refreshTokenValue = jwtService.generateRefreshToken(user.getEmail());

        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setUser(user);
        refreshToken.setToken(refreshTokenValue);
        refreshToken.setExpiry(LocalDateTime.now().plusMinutes(3));
        refreshToken.setRevoked(false);

        refreshTokenRepository.save(refreshToken);

        setRefreshCookie(response, refreshTokenValue);

        return ResponseEntity.ok(Map.of("accessToken", accessToken));
    }

    // ================= REFRESH (ROTATION ENABLED) =================
    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(HttpServletRequest request,
                                     HttpServletResponse response) {

        String refreshTokenValue = extractCookie(request, "refreshToken");
        if (refreshTokenValue == null) {
            return ResponseEntity.status(401).build();
        }

        RefreshToken oldToken = refreshTokenRepository
                .findByToken(refreshTokenValue)
                .orElseThrow(() -> new RuntimeException("Invalid refresh token"));
        if (oldToken.isRevoked()) {
            return ResponseEntity.status(401).body("Refresh token reused");
        }

        if (oldToken.getExpiry().isBefore(LocalDateTime.now())) {
            return ResponseEntity.status(401).body("Refresh token expired");
        }

        // 🔥 REVOKE OLD TOKEN
        oldToken.setRevoked(true);
        refreshTokenRepository.save(oldToken);

        // 🔁 ISSUE NEW REFRESH TOKEN
        String newRefreshTokenValue =
                jwtService.generateRefreshToken(oldToken.getUser().getEmail());

        RefreshToken newToken = new RefreshToken();
        newToken.setUser(oldToken.getUser());
        newToken.setToken(newRefreshTokenValue);
        newToken.setExpiry(LocalDateTime.now().plusMinutes(3));

        refreshTokenRepository.save(newToken);

        // 🍪 UPDATE COOKIE
        Cookie cookie = new Cookie("refreshToken", newRefreshTokenValue);
        cookie.setHttpOnly(true);
        cookie.setSecure(false); // true in prod
        cookie.setPath("/api/auth/refresh");
        cookie.setMaxAge(3 * 60);
        response.addCookie(cookie);

        // 🎟️ ISSUE NEW ACCESS TOKEN
        String newAccessToken =
                jwtService.generateAccessToken(oldToken.getUser().getEmail());

        return ResponseEntity.ok(Map.of("accessToken", newAccessToken));
    }


    // ================= COOKIE UTILS =================
    private void setRefreshCookie(HttpServletResponse response, String value) {
        Cookie cookie = new Cookie("refreshToken", value);
        cookie.setHttpOnly(true);
        cookie.setSecure(false); // true in prod
        cookie.setPath("/api/auth/refresh");
        cookie.setMaxAge(3 * 60);
        response.addCookie(cookie);
    }

    private String extractCookie(HttpServletRequest request, String cookieName) {
        if (request.getCookies() == null) return null;

        for (Cookie cookie : request.getCookies()) {
            if (cookieName.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
