package com.cohere.rag.service;

import com.cohere.api.types.EmbedInputType;
import com.cohere.rag.model.Document;
import com.cohere.rag.model.StoredDocument;
import com.cohere.rag.repository.StoredDocumentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class VectorStoreService {

    private final CohereService cohereService;
    private final StoredDocumentRepository storedDocumentRepository;
    private final JdbcTemplate jdbcTemplate;

    @Value("${app.rag.embed-batch-size:48}")
    private int embedBatchSize;

    @Value("${app.rag.chunk-size:2200}")
    private int chunkSize;

    @Value("${app.rag.chunk-overlap:250}")
    private int chunkOverlap;

    public void addDocument(String content, String tenantId, String classId) {
        addDocuments(List.of(content), null, tenantId, classId);
    }

    @Transactional
    public void addDocuments(List<String> contents, String title, String tenantId, String classId) {
        List<String> sanitizedContents = sanitizeContents(contents);
        if (sanitizedContents.isEmpty()) {
            return;
        }

        int batchSize = Math.max(1, embedBatchSize);
        for (int i = 0; i < sanitizedContents.size(); i += batchSize) {
            int end = Math.min(i + batchSize, sanitizedContents.size());
            List<String> batch = sanitizedContents.subList(i, end);
            List<List<Double>> cohereEmbeddings = cohereService.getEmbeddings(batch, EmbedInputType.SEARCH_DOCUMENT);
            List<StoredDocument> storedDocuments = new ArrayList<>(batch.size());
            for (int j = 0; j < batch.size(); j++) {
                storedDocuments.add(StoredDocument.builder()
                        .tenantId(tenantId)
                        .classId(classId)
                        .content(batch.get(j))
                        .source(title != null ? title : "unknown")
                        .build());
            }
            insertStoredDocuments(storedDocuments, cohereEmbeddings);
        }
    }

    public void indexLongText(String text, String title, String tenantId, String classId) {
        List<String> chunks = chunkText(sanitizeText(text), chunkSize, chunkOverlap);
        addDocuments(chunks, title, tenantId, classId);
    }

    @Transactional(readOnly = true)
    public List<String> getClassIdsForTenant(String tenantId) {
        return storedDocumentRepository.findDistinctClassIdsByTenantId(tenantId);
    }

    private List<String> chunkText(String text, int chunkSize, int overlap) {
        List<String> chunks = new java.util.ArrayList<>();
        if (text == null || text.isEmpty())
            return chunks;

        String[] sentences = text.split("(?<=[.!?])\\s+");
        StringBuilder currentChunk = new StringBuilder();

        for (String sentence : sentences) {
            if (currentChunk.length() + sentence.length() > chunkSize && currentChunk.length() > 0) {
                chunks.add(currentChunk.toString().trim());
                String previousContent = currentChunk.toString();
                currentChunk = new StringBuilder();
                int overlapStart = Math.max(0, previousContent.length() - overlap);
                currentChunk.append(previousContent.substring(overlapStart)).append(" ");
            }
            currentChunk.append(sentence).append(" ");
        }

        if (currentChunk.length() > 0) {
            chunks.add(currentChunk.toString().trim());
        }
        return chunks;
    }

    @Transactional(readOnly = true)
    public List<Document> findSimilar(String query, String tenantId, String classId, int limit) {
        return findSimilar(query, tenantId, List.of(classId), limit);
    }

    @Transactional(readOnly = true)
    public List<Document> findSimilar(String query, String tenantId, List<String> classIds, int limit) {
        List<Double> queryEmbedding = cohereService.getEmbeddings(List.of(query), EmbedInputType.SEARCH_QUERY).get(0);
        List<String> effectiveClassIds = normalizeClassIds(classIds);
        return querySimilarDocuments(tenantId, effectiveClassIds, queryEmbedding, limit);
    }

    private List<String> normalizeClassIds(Collection<String> classIds) {
        if (classIds == null || classIds.isEmpty()) {
            return List.of("common");
        }

        Set<String> normalized = new LinkedHashSet<>();
        for (String classId : classIds) {
            if (classId == null) {
                continue;
            }

            String trimmed = classId.trim();
            if (!trimmed.isEmpty()) {
                normalized.add(trimmed);
            }
        }

        if (normalized.isEmpty()) {
            normalized.add("common");
        } else {
            normalized.add("common");
        }

        return List.copyOf(normalized);
    }

    private void insertStoredDocuments(List<StoredDocument> storedDocuments, List<List<Double>> embeddings) {
        String sql = """
                insert into stored_documents (id, tenant_id, class_id, content, source, embedding)
                values (?, ?, ?, ?, ?, cast(? as vector))
                """;

        List<Object[]> batchArgs = new ArrayList<>(storedDocuments.size());
        for (int i = 0; i < storedDocuments.size(); i++) {
            StoredDocument storedDocument = storedDocuments.get(i);
            batchArgs.add(new Object[] {
                    UUID.randomUUID().toString(),
                    storedDocument.getTenantId(),
                    storedDocument.getClassId(),
                    storedDocument.getContent(),
                    storedDocument.getSource(),
                    toVectorLiteral(embeddings.get(i))
            });
        }

        jdbcTemplate.batchUpdate(sql, batchArgs);
    }

    private List<Document> querySimilarDocuments(String tenantId, List<String> classIds, List<Double> queryEmbedding, int limit) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("""
                select tenant_id, class_id, content, source, (1 - (embedding <=> cast(? as vector))) as score
                from stored_documents
                where tenant_id = ?
                  and embedding is not null
                """);
        args.add(toVectorLiteral(queryEmbedding));
        args.add(tenantId);

        if (classIds != null && !classIds.isEmpty()) {
            sql.append(" and class_id in (");
            for (int i = 0; i < classIds.size(); i++) {
                if (i > 0) {
                    sql.append(", ");
                }
                sql.append("?");
                args.add(classIds.get(i));
            }
            sql.append(")");
        }

        sql.append(" order by embedding <=> cast(? as vector) limit ?");
        args.add(toVectorLiteral(queryEmbedding));
        args.add(limit);

        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> Document.builder()
                .tenantId(rs.getString("tenant_id"))
                .classId(rs.getString("class_id"))
                .content(rs.getString("content"))
                .metadata(Map.of("source", rs.getString("source")))
                .score(rs.getFloat("score"))
                .build(), args.toArray());
    }

    private String toVectorLiteral(List<Double> embedding) {
        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < embedding.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(embedding.get(i));
        }
        return builder.append(']').toString();
    }

    static String sanitizeText(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }

        StringBuilder sanitized = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char current = text.charAt(i);
            if (current == '\u0000') {
                continue;
            }
            if (Character.isISOControl(current) && current != '\n' && current != '\r' && current != '\t') {
                continue;
            }
            sanitized.append(current);
        }
        return sanitized.toString().trim();
    }

    private List<String> sanitizeContents(List<String> contents) {
        List<String> sanitizedContents = new ArrayList<>(contents.size());
        for (String content : contents) {
            String sanitized = sanitizeText(content);
            if (!sanitized.isEmpty()) {
                sanitizedContents.add(sanitized);
            }
        }
        return sanitizedContents;
    }
}
