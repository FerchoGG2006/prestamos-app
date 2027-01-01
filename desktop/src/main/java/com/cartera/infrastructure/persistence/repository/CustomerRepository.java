package com.cartera.infrastructure.persistence.repository;

import com.cartera.infrastructure.persistence.entity.CustomerEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface CustomerRepository extends JpaRepository<CustomerEntity, String> {
    List<CustomerEntity> findAllByDocumentNumber(String documentNumber);

    default Optional<CustomerEntity> findByDocumentNumber(String documentNumber) {
        if (documentNumber == null) return Optional.empty();
        return findAllByDocumentNumber(documentNumber).stream().findFirst();
    }

    List<CustomerEntity> findByRouteId(String routeId);
    List<CustomerEntity> findByFullNameContainingIgnoreCaseOrDocumentNumberContaining(String name, String doc);
}
