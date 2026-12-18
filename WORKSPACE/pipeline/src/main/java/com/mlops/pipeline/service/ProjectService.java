package com.mlops.pipeline.service;

import com.mlops.pipeline.entity.AppUser;
import com.mlops.pipeline.entity.Project;
import com.mlops.pipeline.exception.DuplicateResourceException;
import com.mlops.pipeline.exception.ResourceNotFoundException;
import com.mlops.pipeline.repository.ProjectRepository;
import com.mlops.pipeline.security.AccessGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProjectService {

    private final ProjectRepository projectRepository;
    private final AccessGuard accessGuard;
    private final AuditService auditService;

    @Transactional
    public Project create(String name, String description, Integer retentionDays, AppUser owner) {
        String trimmed = name.trim();
        if (projectRepository.existsByOwnerIdAndName(owner.getId(), trimmed)) {
            throw new DuplicateResourceException("Project already exists with name: " + trimmed);
        }
        Project p = Project.builder()
                .name(trimmed)
                .description(description)
                .owner(owner)
                .retentionDays(retentionDays != null && retentionDays > 0 ? retentionDays : 365)
                .build();
        Project saved = projectRepository.save(p);
        auditService.log(owner.getUsername(), "CREATE_PROJECT", String.valueOf(saved.getId()),
                "Created project: " + saved.getName());
        return saved;
    }

    @Transactional
    public Project getOrCreateDefaultProject(AppUser owner) {
        return projectRepository.findByOwnerIdAndName(owner.getId(), "Default Project")
                .orElseGet(() -> projectRepository.findByOwnerIdOrderByCreatedAtDesc(owner.getId()).stream()
                        .findFirst()
                        .orElseGet(() -> create("Default Project",
                                "Default workspace for datasets, training runs, and models", 365, owner)));
    }

    public Page<Project> listForUser(AppUser user, Pageable pageable) {
        if (accessGuard.isReviewerOrAdmin(user)) {
            return projectRepository.findAll(pageable);
        }
        return projectRepository.findByOwnerIdOrderByCreatedAtDesc(user.getId(), pageable);
    }

    public Project getAuthorizedProject(Long projectId, AppUser user) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project not found: " + projectId));
        accessGuard.assertOwnerReviewerOrAdmin(user, project.getOwner().getId(), "project");
        return project;
    }

    public Project getOwnedProject(Long projectId, AppUser user) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project not found: " + projectId));
        accessGuard.assertOwnerOrAdmin(user, project.getOwner().getId(), "project");
        return project;
    }

    @Transactional
    public void delete(Long projectId, AppUser user) {
        Project project = getOwnedProject(projectId, user);
        projectRepository.delete(project);
        auditService.log(user.getUsername(), "DELETE_PROJECT", String.valueOf(projectId),
                "Deleted project: " + project.getName());
    }
}
