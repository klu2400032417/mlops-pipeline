package com.mlops.pipeline.controller;

import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.Project;
import com.mlops.pipeline.security.AccessGuard;
import com.mlops.pipeline.service.ProjectService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/projects")
@RequiredArgsConstructor
public class ProjectController {

    private final ProjectService projectService;
    private final AccessGuard accessGuard;

    public record CreateProjectRequest(
            @NotBlank(message = "Project name is required")
            @Size(max = 120)
            String name,
            @Size(max = 1000)
            String description,
            Integer retentionDays
    ) {}

    @PostMapping
    public ResponseEntity<Project> createProject(
            @Valid @RequestBody CreateProjectRequest request,
            Authentication auth) {
        AppUser user = accessGuard.requireUser(auth);
        Project created = projectService.create(request.name(), request.description(), request.retentionDays(), user);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping
    public ResponseEntity<Page<Project>> listProjects(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication auth) {
        AppUser user = accessGuard.requireUser(auth);
        return ResponseEntity.ok(projectService.listForUser(user, PageRequest.of(page, Math.min(size, 100))));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Project> getProject(@PathVariable Long id, Authentication auth) {
        AppUser user = accessGuard.requireUser(auth);
        return ResponseEntity.ok(projectService.getAuthorizedProject(id, user));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteProject(@PathVariable Long id, Authentication auth) {
        AppUser user = accessGuard.requireUser(auth);
        projectService.delete(id, user);
        return ResponseEntity.noContent().build();
    }
}
