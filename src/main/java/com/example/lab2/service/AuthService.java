package com.example.lab2.service;

import com.example.lab2.dto.LoginRequest;
import com.example.lab2.dto.RefreshRequest;
import com.example.lab2.dto.RegisterRequest;
import com.example.lab2.dto.TokenPairResponse;
import com.example.lab2.model.SessionStatus;
import com.example.lab2.model.User;
import com.example.lab2.model.UserSession;
import com.example.lab2.repository.UserRepository;
import com.example.lab2.repository.UserSessionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

@Service
public class AuthService {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserSessionRepository sessionRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Transactional
    public TokenPairResponse register(RegisterRequest request) {
        if (request.getUsername() == null || request.getPassword() == null || request.getEmail() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing required fields");
        }

        if (userRepository.existsByUsername(request.getUsername())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "User already exists");
        }

        User user = new User();
        user.setUsername(request.getUsername());
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user.setEmail(request.getEmail());
        user.setRole("ROLE_USER");
        user.setEnabled(true);

        userRepository.save(user);

        return createTokenPair(user.getUsername(), request.getDeviceId());
    }

    @Transactional
    public TokenPairResponse login(LoginRequest request) {
        if (request.getUsername() == null || request.getPassword() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing required fields");
        }

        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        return createTokenPair(user.getUsername(), request.getDeviceId());
    }

    @Transactional
    public TokenPairResponse refresh(RefreshRequest request) {
        if (request.getRefreshToken() == null || request.getRefreshToken().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing refresh token");
        }

        String refreshToken = request.getRefreshToken();

        if (!jwtService.isTokenValid(refreshToken, "refresh")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired refresh token");
        }

        String username = jwtService.extractUsername(refreshToken);

        UserSession session = sessionRepository.findByRefreshToken(refreshToken)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown session"));

        if (session.getRefreshTokenExpiry().isBefore(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Refresh token expired");
        }

        if (session.getStatus() == SessionStatus.REVOKED) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session revoked");
        }

        if (session.getStatus() == SessionStatus.USED) {
            session.setStatus(SessionStatus.REVOKED);
            sessionRepository.save(session);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Token reused, session revoked");
        }

        if (!session.getUsername().equals(username)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session mismatch");
        }

        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

        if (!user.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User disabled");
        }

        session.setStatus(SessionStatus.USED);
        sessionRepository.save(session);

        return createTokenPair(username, session.getDeviceId());
    }

    private TokenPairResponse createTokenPair(String username, String deviceId) {
        String accessToken = jwtService.generateAccessToken(username);
        String refreshToken = jwtService.generateRefreshToken(username);

        UserSession session = new UserSession();
        session.setUsername(username);
        session.setDeviceId(deviceId);
        session.setAccessToken(accessToken);
        session.setRefreshToken(refreshToken);
        session.setAccessTokenExpiry(jwtService.extractExpiration(accessToken).toInstant());
        session.setRefreshTokenExpiry(jwtService.extractExpiration(refreshToken).toInstant());
        session.setStatus(SessionStatus.ACTIVE);

        sessionRepository.save(session);

        return new TokenPairResponse(accessToken, refreshToken);
    }
}