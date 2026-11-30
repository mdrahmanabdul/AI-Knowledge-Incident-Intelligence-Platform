package com.akiip.query.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Day 4 check: "a token with group claims reaches the controller".
 * GET /api/v1/me returns who Keycloak says you are: subject, username, tenant and groups.
 */
@RestController
@RequestMapping("/api/v1")
class MeController {

    @GetMapping("/me")
    CurrentUser me(CurrentUser user) {
        return user;
    }
}
