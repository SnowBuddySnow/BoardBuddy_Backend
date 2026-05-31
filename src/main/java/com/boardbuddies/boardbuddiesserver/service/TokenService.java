package com.boardbuddies.boardbuddiesserver.service;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TokenService {

    private final Map<String, ExpiringValue> tokens = new ConcurrentHashMap<>();

    public void saveRefreshToken(Long userId, String refreshToken, long expirationMillis) {
        tokens.put(refreshKey(userId), new ExpiringValue(refreshToken, expiresAt(expirationMillis)));
    }

    public String getRefreshToken(Long userId) {
        return get(refreshKey(userId));
    }

    public void deleteRefreshToken(Long userId) {
        tokens.remove(refreshKey(userId));
    }

    public void setBlackList(String accessToken, long expirationMillis) {
        if (expirationMillis > 0) {
            tokens.put(blacklistKey(accessToken), new ExpiringValue("logout", expiresAt(expirationMillis)));
        }
    }

    public boolean isBlackListed(String accessToken) {
        return get(blacklistKey(accessToken)) != null;
    }

    private String get(String key) {
        ExpiringValue value = tokens.get(key);
        if (value == null) {
            return null;
        }
        if (value.expiresAt().isBefore(Instant.now())) {
            tokens.remove(key);
            return null;
        }
        return value.value();
    }

    private Instant expiresAt(long expirationMillis) {
        return Instant.now().plusMillis(expirationMillis);
    }

    private String refreshKey(Long userId) {
        return "refresh:" + userId;
    }

    private String blacklistKey(String accessToken) {
        return "blacklist:" + accessToken;
    }

    private record ExpiringValue(String value, Instant expiresAt) {
    }
}
