package com.mlops.pipeline.repository;

import com.mlops.pipeline.entity.Project;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProjectRepository extends JpaRepository<Project, Long> {
    Page<Project> findByOwnerIdOrderByCreatedAtDesc(Long ownerId, Pageable pageable);
    List<Project> findByOwnerIdOrderByCreatedAtDesc(Long ownerId);
    Optional<Project> findByIdAndOwnerId(Long id, Long ownerId);
    Optional<Project> findByOwnerIdAndName(Long ownerId, String name);
    boolean existsByOwnerIdAndName(Long ownerId, String name);
}
