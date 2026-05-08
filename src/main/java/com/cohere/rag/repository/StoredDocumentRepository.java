package com.cohere.rag.repository;

import com.cohere.rag.model.StoredDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface StoredDocumentRepository extends JpaRepository<StoredDocument, String> {

    @Query("""
            select distinct document.classId
            from StoredDocument document
            where document.tenantId = :tenantId
            order by document.classId
            """)
    List<String> findDistinctClassIdsByTenantId(@Param("tenantId") String tenantId);
}
