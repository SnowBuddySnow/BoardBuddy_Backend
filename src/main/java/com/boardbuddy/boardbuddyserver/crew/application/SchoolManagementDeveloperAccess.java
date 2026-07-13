package com.boardbuddy.boardbuddyserver.crew.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class SchoolManagementDeveloperAccess {

    private final Set<Long> developerAccountIds;

    public SchoolManagementDeveloperAccess(
            @Value("${boardbuddy.school-management.developer-account-ids:}") String configuredAccountIds
    ) {
        developerAccountIds = Arrays.stream(configuredAccountIds.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(Long::parseLong)
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean isDeveloper(Long accountId) {
        return developerAccountIds.contains(accountId);
    }
}
