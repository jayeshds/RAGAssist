package com.cohere.rag.service;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;

@Component
@RequiredArgsConstructor
public class StoredDocumentSchemaMigration implements ApplicationRunner {

    private static final int EMBEDDING_DIMENSIONS = 1024;

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!isPostgreSql()) {
            return;
        }

        jdbcTemplate.execute("create extension if not exists vector");
        migrateOidColumnToText("content");
        ensurePgVectorColumn();
    }

    private void ensurePgVectorColumn() {
        if (!columnExists("embedding")) {
            jdbcTemplate.execute("alter table stored_documents add column embedding vector(" + EMBEDDING_DIMENSIONS + ")");
        } else {
            jdbcTemplate.execute(
                    "alter table stored_documents alter column embedding type vector(" + EMBEDDING_DIMENSIONS
                            + ") using embedding::vector(" + EMBEDDING_DIMENSIONS + ")");
        }

        if (columnExists("embedding_json")) {
            jdbcTemplate.execute(
                    """
                            update stored_documents
                            set embedding = embedding_json::vector(1024)
                            where embedding is null
                              and embedding_json is not null
                              and nullif(trim(embedding_json), '') is not null
                            """);
        }

        jdbcTemplate.execute(
                """
                        create index if not exists stored_documents_embedding_cosine_idx
                        on stored_documents using hnsw (embedding vector_cosine_ops)
                        """);
    }

    private boolean isPostgreSql() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            return metadata.getDatabaseProductName() != null
                    && metadata.getDatabaseProductName().toLowerCase().contains("postgresql");
        }
    }

    private void migrateOidColumnToText(String columnName) {
        String dataType = jdbcTemplate.query(
                """
                        select data_type
                        from information_schema.columns
                        where table_schema = current_schema()
                          and table_name = 'stored_documents'
                          and column_name = ?
                        """,
                rs -> rs.next() ? rs.getString("data_type") : null,
                columnName);

        if (!"oid".equalsIgnoreCase(dataType)) {
            return;
        }

        jdbcTemplate.execute(
                "alter table stored_documents alter column " + columnName
                        + " type text using convert_from(lo_get(" + columnName + "), 'UTF8')");
    }

    private boolean columnExists(String columnName) {
        Integer count = jdbcTemplate.queryForObject(
                """
                        select count(*)
                        from information_schema.columns
                        where table_schema = current_schema()
                          and table_name = 'stored_documents'
                          and column_name = ?
                        """,
                Integer.class,
                columnName);
        return count != null && count > 0;
    }
}
