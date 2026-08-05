package com.example.dataplatform.documentdelivery.mapper;

import com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentRefreshPolicy;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentSourceType;
import com.example.dataplatform.documentdelivery.security.DocumentDeliveryClient;
import com.example.dataplatform.documentdelivery.security.DocumentDeliveryClientPathMapper;
import com.example.dataplatform.documentdelivery.security.DocumentDeliveryClientMapper;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@MybatisTest
class DocumentDeliveryJobMapperTests {
    @Autowired
    private DocumentDeliveryJobMapper mapper;
    @Autowired
    private DocumentDeliveryClientMapper clientMapper;
    @Autowired
    private DocumentDeliveryClientPathMapper clientPathMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private DataSource dataSource;

    @Test
    void findsDocumentDeliveryClientByClientId() {
        insertClient("system-a");

        DocumentDeliveryClient client = clientMapper.findByClientId("system-a");

        assertThat(client).isNotNull();
        assertThat(client.getClientName()).isEqualTo("系统 A");
        assertThat(client.getApiKeyHash()).isEqualTo("0".repeat(64));
        assertThat(client.getEnabled()).isTrue();
    }

    @Test
    void findsAllAllowedPathPrefixesForClient() {
        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_client (
                            client_id, client_name, api_key_hash, enabled, created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?)
                        """,
                "system-a", "系统 A", "0".repeat(64), true, now, now);
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_client_path (
                            client_id, allowed_path_prefix, created_at, updated_at
                        ) VALUES (?, ?, ?, ?), (?, ?, ?, ?)
                        """,
                "system-a", "知识库A/研发部", now, now,
                "system-a", "知识库B/产品部", now, now);

        assertThat(clientPathMapper.findAllowedPathPrefixesByClientId("system-a"))
                .containsExactlyInAnyOrder("知识库A/研发部", "知识库B/产品部");
        assertThat(clientPathMapper.findAllowedPathPrefixesByClientId("system-b")).isEmpty();
    }

    @Test
    void insertsFindsAndUpdatesDeliveryJob() {
        insertClient("system-a");
        LocalDateTime now = LocalDateTime.now();
        DocumentDeliveryJob job = new DocumentDeliveryJob();
        job.setDeliveryId("del_mapper_001");
        job.setClientId("system-a");
        job.setSourceType(DocumentSourceType.DINGTALK_WIKI);
        job.setSourcePath("知识库/目录A");
        job.setIncludeSubfolders(true);
        job.setRefreshPolicy(DocumentRefreshPolicy.REFRESH_IF_STALE);
        job.setStatus(DocumentDeliveryStatus.PENDING);
        job.setTotalDocs(0);
        job.setExportedDocs(0);
        job.setFailedDocs(0);
        job.setMessage("文档交付任务已创建。");
        job.setCreatedAt(now);
        job.setUpdatedAt(now);

        assertThat(mapper.insert(job)).isEqualTo(1);

        DocumentDeliveryJob found = mapper.findByDeliveryIdAndClientId("del_mapper_001", "system-a");
        assertThat(found.getSourcePath()).isEqualTo("知识库/目录A");
        assertThat(found.getStatus()).isEqualTo(DocumentDeliveryStatus.PENDING);
        assertThat(mapper.findByDeliveryIdAndClientId("del_mapper_001", "system-b")).isNull();

        job.setStatus(DocumentDeliveryStatus.SUCCESS);
        job.setExportJobId("exp_mapper_001");
        job.setPackagePath("E:/exports/dingtalk/.packages/del_mapper_001.zip");
        job.setPackageSizeBytes(128L);
        job.setTotalDocs(2);
        job.setExportedDocs(2);
        job.setFailedDocs(0);
        job.setFinishedAt(now.plusSeconds(1));
        job.setUpdatedAt(now.plusSeconds(1));

        assertThat(mapper.update(job)).isEqualTo(1);
        DocumentDeliveryJob updated = mapper.findByDeliveryIdAndClientId("del_mapper_001", "system-a");
        assertThat(updated.getStatus()).isEqualTo(DocumentDeliveryStatus.SUCCESS);
        assertThat(updated.getExportJobId()).isEqualTo("exp_mapper_001");
        assertThat(updated.getPackageSizeBytes()).isEqualTo(128L);
    }

    @Test
    void migrationMakesClientIdRequiredAndCreatesOwnershipIndex() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            try (ResultSet columns = metadata.getColumns(null, null, "DOCUMENT_DELIVERY_JOB", "CLIENT_ID")) {
                assertThat(columns.next()).isTrue();
                assertThat(columns.getInt("NULLABLE")).isEqualTo(DatabaseMetaData.columnNoNulls);
            }

            List<String> ownershipIndexColumns = new ArrayList<>();
            try (ResultSet indexes = metadata.getIndexInfo(null, null, "DOCUMENT_DELIVERY_JOB", false, false)) {
                while (indexes.next()) {
                    if ("IDX_DOCUMENT_DELIVERY_CLIENT_DELIVERY".equalsIgnoreCase(indexes.getString("INDEX_NAME"))) {
                        ownershipIndexColumns.add(indexes.getString("COLUMN_NAME").toLowerCase());
                    }
                }
            }
            assertThat(ownershipIndexColumns).containsExactly("client_id", "delivery_id");
        }
    }

    @Test
    void migrationMovesPathPermissionsToDedicatedTable() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            try (ResultSet oldColumn = metadata.getColumns(
                    null, null, "DOCUMENT_DELIVERY_CLIENT", "ALLOWED_PATH_PREFIX")) {
                assertThat(oldColumn.next()).isFalse();
            }
            try (ResultSet pathColumn = metadata.getColumns(
                    null, null, "DOCUMENT_DELIVERY_CLIENT_PATH", "ALLOWED_PATH_PREFIX")) {
                assertThat(pathColumn.next()).isTrue();
                assertThat(pathColumn.getInt("NULLABLE")).isEqualTo(DatabaseMetaData.columnNoNulls);
            }

            List<String> clientPathIndexColumns = new ArrayList<>();
            try (ResultSet indexes = metadata.getIndexInfo(
                    null, null, "DOCUMENT_DELIVERY_CLIENT_PATH", false, false)) {
                while (indexes.next()) {
                    if ("IDX_DOCUMENT_DELIVERY_CLIENT_PATH_CLIENT".equalsIgnoreCase(
                            indexes.getString("INDEX_NAME"))) {
                        clientPathIndexColumns.add(indexes.getString("COLUMN_NAME").toLowerCase());
                    }
                }
            }
            assertThat(clientPathIndexColumns).containsExactly("client_id");
        }
    }

    @Test
    void migrationCreatesDisabledLegacyClientAndJobOwnershipForeignKey() throws Exception {
        DocumentDeliveryClient legacyClient = clientMapper.findByClientId("legacy");
        assertThat(legacyClient).isNotNull();
        assertThat(legacyClient.getEnabled()).isFalse();

        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            List<String> ownershipForeignKeys = new ArrayList<>();
            try (ResultSet foreignKeys = metadata.getImportedKeys(
                    null, null, "DOCUMENT_DELIVERY_JOB")) {
                while (foreignKeys.next()) {
                    if ("CLIENT_ID".equalsIgnoreCase(foreignKeys.getString("FKCOLUMN_NAME"))) {
                        ownershipForeignKeys.add(
                                foreignKeys.getString("PKTABLE_NAME").toLowerCase()
                                        + "."
                                        + foreignKeys.getString("PKCOLUMN_NAME").toLowerCase());
                    }
                }
            }
            assertThat(ownershipForeignKeys).contains("document_delivery_client.client_id");
        }
    }

    private void insertClient(String clientId) {
        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_client (
                            client_id, client_name, api_key_hash, enabled, created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?)
                        """,
                clientId, "系统 A", "0".repeat(64), true, now, now);
    }
}
