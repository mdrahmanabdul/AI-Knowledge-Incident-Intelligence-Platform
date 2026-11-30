package com.akiip.query.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Example of group-based authorization: only members of the Keycloak group
 * "platform-admins" (carol) may call this; everyone else gets 403 problem+json.
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminPingController {

    // public: @PreAuthorize works through a Spring proxy, which reliably intercepts public methods
    @GetMapping("/ping")
    @PreAuthorize("hasAuthority('GROUP_platform-admins')")
    public Map<String, Object> ping(CurrentUser user) {
        return Map.of("status", "ok", "admin", user.username());
    }
}
