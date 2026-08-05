package com.example.dataplatform.documentdelivery.mapper;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentDeliveryMigrationTests {
    @Test
    void migrationAddsStructuredErrorCodeToExportJobs() throws Exception {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:dingtalk-export-migration-" + UUID.randomUUID()
                        + ";DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false",
                "sa",
                "");
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        try (var connection = dataSource.getConnection();
             var columns = connection.getMetaData().getColumns(
                     null, null, "DINGTALK_EXPORT_JOB", "ERROR_CODE")) {
            assertThat(columns.next()).isTrue();
            assertThat(columns.getInt("COLUMN_SIZE")).isGreaterThanOrEqualTo(64);
        }
    }

    @Test
    void migratesExistingPathAndReservesLegacyOwnershipFromVersionFour() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:document-delivery-migration-" + UUID.randomUUID()
                        + ";DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false",
                "sa",
                "");
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("4"))
                .load()
                .migrate();

        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_client (
                            client_id, client_name, api_key_hash, enabled,
                            allowed_path_prefix, created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                "existing-system", "已有系统", "0".repeat(64), true,
                "知识库A/研发部", now, now);
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_client (
                            client_id, client_name, api_key_hash, enabled,
                            allowed_path_prefix, created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                "legacy", "冲突客户端", "1".repeat(64), true,
                null, now, now);
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_job (
                            delivery_id, client_id, source_type, source_path, include_subfolders,
                            refresh_policy, status, total_docs, exported_docs, failed_docs,
                            created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                "del_legacy", "legacy", "DINGTALK_WIKI", "历史知识库/目录",
                true, "REFRESH_IF_STALE", "SUCCESS", 1, 1, 0, now, now);
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_job (
                            delivery_id, client_id, source_type, source_path, include_subfolders,
                            refresh_policy, status, total_docs, exported_docs, failed_docs,
                            created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                "del_legacy_second", "legacy", "DINGTALK_WIKI", "历史知识库/目录二",
                true, "REFRESH_IF_STALE", "SUCCESS", 1, 1, 0, now, now);

        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        assertThat(jdbcTemplate.queryForList("""
                        SELECT allowed_path_prefix
                        FROM document_delivery_client_path
                        WHERE client_id = ?
                        """, String.class, "existing-system"))
                .containsExactly("知识库A/研发部");
        assertThat(jdbcTemplate.queryForObject("""
                        SELECT enabled
                        FROM document_delivery_client
                        WHERE client_id = 'legacy'
                        """, Boolean.class))
                .isFalse();
        assertThat(jdbcTemplate.queryForObject("""
                        SELECT api_key_hash
                        FROM document_delivery_client
                        WHERE client_id = 'legacy'
                        """, String.class))
                .isEqualTo("0".repeat(64));
        assertThat(jdbcTemplate.queryForObject("""
                        SELECT client_id
                        FROM document_delivery_job
                        WHERE delivery_id = 'del_legacy'
                        """, String.class))
                .isEqualTo("legacy");
        assertThat(jdbcTemplate.queryForList("""
                        SELECT idempotency_key
                        FROM document_delivery_job
                        WHERE client_id = 'legacy'
                        ORDER BY delivery_id
                        """, String.class))
                .containsExactly("legacy-del_legacy", "legacy-del_legacy_second");
        assertThat(jdbcTemplate.queryForList("""
                        SELECT request_fingerprint
                        FROM document_delivery_job
                        WHERE client_id = 'legacy'
                        """, String.class))
                .containsOnly("0".repeat(64));
        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM document_delivery_client WHERE client_id = 'legacy'"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
