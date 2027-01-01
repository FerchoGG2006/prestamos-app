package com.cartera.infrastructure.persistence.repository;

import com.cartera.infrastructure.persistence.entity.CollectionSessionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface CollectionSessionRepository extends JpaRepository<CollectionSessionEntity, String> {
    Optional<CollectionSessionEntity> findFirstByRouteIdAndSessionDateLessThanAndStatusInOrderBySessionDateDescClosedAtDesc(
            String routeId, String date, java.util.List<String> statuses);

    Optional<CollectionSessionEntity> findByRouteIdAndSessionDate(String routeId, String sessionDate);
    java.util.List<CollectionSessionEntity> findAllByRouteIdAndSessionDate(String routeId, String sessionDate);
}
