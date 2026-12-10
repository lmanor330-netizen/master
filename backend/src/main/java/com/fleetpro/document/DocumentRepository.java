package com.fleetpro.document;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface DocumentRepository extends JpaRepository<Document, Long>, JpaSpecificationExecutor<Document> {

    @Query("select d from Document d left join fetch d.vehicle left join fetch d.driver where d.status = "
            + "com.fleetpro.document.Document.Status.ACTIVE and d.expiryDate is not null and d.expiryDate <= :until "
            + "order by d.expiryDate")
    List<Document> activeExpiringBy(LocalDate until);

    Optional<Document> findByPreviousId(Long previousId);
}
