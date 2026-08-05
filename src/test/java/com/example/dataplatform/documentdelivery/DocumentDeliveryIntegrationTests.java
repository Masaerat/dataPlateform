package com.example.dataplatform.documentdelivery;

import com.example.dataplatform.dingtalk.client.DingtalkClient;
import com.example.dataplatform.dingtalk.client.response.DingtalkExportSubmitResult;
import com.example.dataplatform.dingtalk.client.response.DingtalkNode;
import com.example.dataplatform.dingtalk.client.response.DingtalkNodePage;
import com.example.dataplatform.dingtalk.client.response.DingtalkWorkspace;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportDocumentStatus;
import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportDocumentMapper;
import com.example.dataplatform.dingtalk.mapper.DingtalkExportJobMapper;
import com.example.dataplatform.documentdelivery.cleanup.DocumentDeliveryCleanupService;
import com.example.dataplatform.documentdelivery.domain.enums.DocumentDeliveryStatus;
import com.example.dataplatform.documentdelivery.mapper.DocumentDeliveryJobMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:document-delivery-e2e;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=true",
        "dingtalk.export.app-key=test-app-key",
        "dingtalk.export.app-secret=test-app-secret",
        "dingtalk.export.operator-id=test-operator",
        "dingtalk.export.export-poll-interval-seconds=1",
        "dingtalk.export.document-timeout-seconds=10",
        "document-delivery.package-retention-hours=24"
})
@AutoConfigureMockMvc
class DocumentDeliveryIntegrationTests {
    private static final String CLIENT_A = "client-a";
    private static final String CLIENT_B = "client-b";
    private static final String API_KEY_A = "client-a-api-key-with-at-least-32-bytes";
    private static final String API_KEY_B = "client-b-api-key-with-at-least-32-bytes";
    private static final String OPERATOR_ID = "test-operator";
    private static final String DOCUMENT_ID = "doc-e2e-001";
    private static final String MARKDOWN_URL = "https://dingtalk.test/doc-e2e-001.md";
    private static final String DOCX_URL = "https://dingtalk.test/doc-e2e-001.docx";
    private static final String EXPECTED_MARKDOWN_ENTRY = "研发部/项目一/交付测试文档/README.md";
    private static final String EXPECTED_MARKDOWN = "# 交付测试文档\n\n交付正文完整内容。\n";
    private static final Path DELIVERY_OUTPUT_DIRECTORY = createTemporaryDirectory();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private DocumentDeliveryJobMapper deliveryJobMapper;
    @Autowired
    private DingtalkExportJobMapper exportJobMapper;
    @Autowired
    private DingtalkExportDocumentMapper exportDocumentMapper;
    @Autowired
    private DocumentDeliveryCleanupService cleanupService;

    @MockitoBean
    private DingtalkClient dingtalkClient;

    @DynamicPropertySource
    static void deliveryOutputDirectory(DynamicPropertyRegistry registry) {
        registry.add("dingtalk.export.delivery-output-directory", DELIVERY_OUTPUT_DIRECTORY::toString);
    }

    @BeforeEach
    void setUp() throws Exception {
        deleteChildren(DELIVERY_OUTPUT_DIRECTORY);
        jdbcTemplate.update("DELETE FROM dingtalk_export_document");
        jdbcTemplate.update("DELETE FROM dingtalk_export_job");
        jdbcTemplate.update("DELETE FROM dingtalk_document_sync_state");
        jdbcTemplate.update("DELETE FROM document_delivery_job");
        jdbcTemplate.update("DELETE FROM document_delivery_client_path");
        jdbcTemplate.update("DELETE FROM document_delivery_client WHERE client_id IN (?, ?)", CLIENT_A, CLIENT_B);
        createClient(CLIENT_A, API_KEY_A, "知识库A/研发部");
        createClient(CLIENT_B, API_KEY_B, "知识库B/产品部");
        stubDingtalkClient();
    }

    @Test
    void clientOwnedDeliveryUsesOneRealExportJobPackagesExpectedMarkdownAndExpiresAfterCleanup() throws Exception {
        MvcResult creation = mockMvc.perform(post("/api/document-deliveries")
                        .headers(clientHeaders(CLIENT_A, API_KEY_A, "e2e-request-001"))
                        .contentType("application/json")
                        .content("""
                                {
                                  "path": "知识库A/研发部/项目一",
                                  "includeSubfolders": true,
                                  "refreshPolicy": "REFRESH_IF_STALE"
                                }
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        String deliveryId = jsonText(creation, "$.deliveryId");

        mockMvc.perform(post("/api/document-deliveries")
                        .headers(clientHeaders(CLIENT_A, API_KEY_A, "e2e-request-001"))
                        .contentType("application/json")
                        .content("""
                                {
                                  "path": "知识库A/研发部/项目一",
                                  "includeSubfolders": true,
                                  "refreshPolicy": "REFRESH_IF_STALE"
                                }
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.deliveryId").value(deliveryId));

        var deliveryJob = waitForSuccess(deliveryId);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM document_delivery_job", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM dingtalk_export_job", Integer.class)).isEqualTo(1);
        assertThat(deliveryJob.getExportJobId()).isNotBlank();
        assertThat(exportJobMapper.findByJobId(deliveryJob.getExportJobId()).getStatus())
                .isEqualTo(DingtalkExportJobStatus.SUCCESS);
        assertThat(exportDocumentMapper.findByJobId(deliveryJob.getExportJobId()))
                .singleElement()
                .satisfies(document -> assertThat(document.getStatus()).isEqualTo(DingtalkExportDocumentStatus.SUCCESS));

        mockMvc.perform(get("/api/document-deliveries/{deliveryId}", deliveryId)
                        .headers(clientHeaders(CLIENT_B, API_KEY_B, null)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_NOT_FOUND"));

        MvcResult download = mockMvc.perform(get("/api/document-deliveries/{deliveryId}/download", deliveryId)
                        .headers(clientHeaders(CLIENT_A, API_KEY_A, null)))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/zip"))
                .andReturn();
        assertZipContainsExpectedMarkdown(download.getResponse().getContentAsByteArray());

        assertThat(cleanupService.cleanupExpired(LocalDateTime.now().plusHours(25))).isEqualTo(1);

        mockMvc.perform(get("/api/document-deliveries/{deliveryId}/download", deliveryId)
                        .headers(clientHeaders(CLIENT_A, API_KEY_A, null)))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_DELIVERY_EXPIRED"));
    }

    private void stubDingtalkClient() throws IOException {
        LocalDateTime remoteUpdatedAt = LocalDateTime.of(2026, 8, 5, 12, 0);
        when(dingtalkClient.listWorkspaces(eq(OPERATOR_ID), nullable(String.class)))
                .thenReturn(new DingtalkNodePage<>(List.of(
                        new DingtalkWorkspace("workspace-a", "知识库A", "workspace-root")), null));
        when(dingtalkClient.listNodes(eq(OPERATOR_ID), eq("workspace-root"), nullable(String.class)))
                .thenReturn(new DingtalkNodePage<>(List.of(new DingtalkNode("folder-rd", "研发部", "FOLDER")), null));
        when(dingtalkClient.listNodes(eq(OPERATOR_ID), eq("folder-rd"), nullable(String.class)))
                .thenReturn(new DingtalkNodePage<>(List.of(new DingtalkNode("folder-project", "项目一", "FOLDER")), null));
        when(dingtalkClient.listNodes(eq(OPERATOR_ID), eq("folder-project"), nullable(String.class)))
                .thenReturn(new DingtalkNodePage<>(List.of(new DingtalkNode(
                        DOCUMENT_ID, "交付测试文档", "FILE", remoteUpdatedAt, "version-1")), null));
        when(dingtalkClient.submitExport(OPERATOR_ID, DOCUMENT_ID, "markdown"))
                .thenReturn(new DingtalkExportSubmitResult("task-markdown", MARKDOWN_URL));
        when(dingtalkClient.submitExport(OPERATOR_ID, DOCUMENT_ID, "docx"))
                .thenReturn(new DingtalkExportSubmitResult("task-docx", DOCX_URL));
        doAnswer(invocation -> {
            String downloadUrl = invocation.getArgument(0);
            Path targetFile = invocation.getArgument(1);
            if (MARKDOWN_URL.equals(downloadUrl)) {
                Files.writeString(targetFile, EXPECTED_MARKDOWN, StandardCharsets.UTF_8);
            } else if (DOCX_URL.equals(downloadUrl)) {
                writeMinimalDocx(targetFile);
            } else {
                throw new AssertionError("未预期的钉钉下载地址: " + downloadUrl);
            }
            return null;
        }).when(dingtalkClient).downloadFile(any(String.class), any(Path.class));
    }

    private void createClient(String clientId, String apiKey, String allowedPath) throws Exception {
        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_client (
                            client_id, client_name, api_key_hash, enabled, created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?)
                        """,
                clientId, clientId, sha256(apiKey), true, now, now);
        jdbcTemplate.update("""
                        INSERT INTO document_delivery_client_path (
                            client_id, allowed_path_prefix, created_at, updated_at
                        ) VALUES (?, ?, ?, ?)
                        """,
                clientId, allowedPath, now, now);
    }

    private com.example.dataplatform.documentdelivery.domain.entity.DocumentDeliveryJob waitForSuccess(String deliveryId)
            throws Exception {
        long deadline = System.nanoTime() + 15_000_000_000L;
        while (System.nanoTime() < deadline) {
            var job = deliveryJobMapper.findByDeliveryIdAndClientId(deliveryId, CLIENT_A);
            if (job != null && job.getStatus() == DocumentDeliveryStatus.SUCCESS) {
                mockMvc.perform(get("/api/document-deliveries/{deliveryId}", deliveryId)
                                .headers(clientHeaders(CLIENT_A, API_KEY_A, null)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("SUCCESS"))
                        .andExpect(jsonPath("$.packagePath").doesNotExist())
                        .andExpect(jsonPath("$.exportJobId").doesNotExist());
                return job;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("文档交付任务未在 15 秒内完成: " + deliveryId);
    }

    private org.springframework.http.HttpHeaders clientHeaders(String clientId, String apiKey, String idempotencyKey) {
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.add("X-Client-Id", clientId);
        headers.add("X-Api-Key", apiKey);
        if (idempotencyKey != null) {
            headers.add("Idempotency-Key", idempotencyKey);
        }
        return headers;
    }

    private String jsonText(MvcResult result, String path) throws Exception {
        return com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), path);
    }

    private void assertZipContainsExpectedMarkdown(byte[] archive) throws IOException {
        assertThat(archive).isNotEmpty();
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                assertThat(name).doesNotStartWith("/").doesNotContain("\\");
                assertThat(Path.of(name).normalize().toString()).doesNotStartWith("..");
                entries.put(name, zip.readAllBytes());
            }
        }
        assertThat(entries).isNotEmpty();
        assertThat(entries.keySet().stream().filter(name -> name.endsWith(".md")).toList())
                .containsExactly(EXPECTED_MARKDOWN_ENTRY);
        assertThat(new String(entries.get(EXPECTED_MARKDOWN_ENTRY), StandardCharsets.UTF_8))
                .isEqualTo(EXPECTED_MARKDOWN);
    }

    private void writeMinimalDocx(Path targetFile) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(targetFile))) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write("""
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body><w:p><w:r><w:t>测试文档</w:t></w:r></w:p></w:body>
                    </w:document>
                    """.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static Path createTemporaryDirectory() {
        try {
            return Files.createTempDirectory("document-delivery-e2e-");
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void deleteChildren(Path directory) throws IOException {
        try (var children = Files.list(directory)) {
            for (Path child : children.toList()) {
                Files.walkFileTree(child, new SimpleFileVisitor<>() {
                    @Override
                    public java.nio.file.FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                        Files.deleteIfExists(file);
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }

                    @Override
                    public java.nio.file.FileVisitResult postVisitDirectory(Path path, IOException exception) throws IOException {
                        Files.deleteIfExists(path);
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                });
            }
        }
    }

    @AfterAll
    static void deleteTemporaryDirectory() throws IOException {
        deleteChildren(DELIVERY_OUTPUT_DIRECTORY);
        Files.deleteIfExists(DELIVERY_OUTPUT_DIRECTORY);
    }
}
