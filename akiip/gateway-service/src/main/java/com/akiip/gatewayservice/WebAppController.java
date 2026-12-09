package com.akiip.gatewayservice;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import jakarta.servlet.http.HttpServletRequest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Serves the built web app (Day 28: web-app/dist) when akiip.edge.web-app-dir is set. Any path that is not a file
 * gets index.html, so the React router handles /incidents/42 etc. Files under /assets are cached for a year
 * (Vite puts a content hash in their names); index.html is never cached.
 */
@RestController
class WebAppController {

    private final Path root;

    WebAppController(EdgeProperties properties) {
        this.root = properties.webAppDir() == null || properties.webAppDir().isBlank()
                ? null : Path.of(properties.webAppDir()).toAbsolutePath().normalize();
    }

    @GetMapping({"/", "/{path:^(?!api|actuator|internal).*$}/**"})
    ResponseEntity<Resource> serve(HttpServletRequest request) {
        if (root == null || !Files.isDirectory(root)) {
            return ResponseEntity.notFound().build();
        }
        Path file = root.resolve(request.getRequestURI().substring(1)).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) {
            file = root.resolve("index.html");
        }
        boolean hashed = file.startsWith(root.resolve("assets"));
        MediaType type = MediaTypeFactory.getMediaType(file.getFileName().toString()).orElse(MediaType.APPLICATION_OCTET_STREAM);
        return ResponseEntity.ok().contentType(type)
                .cacheControl(hashed ? CacheControl.maxAge(Duration.ofDays(365)).cachePublic() : CacheControl.noCache())
                .body(new FileSystemResource(file));
    }
}
