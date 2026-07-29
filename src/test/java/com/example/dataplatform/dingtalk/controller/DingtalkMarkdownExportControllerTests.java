package com.example.dataplatform.dingtalk.controller;

import com.example.dataplatform.dingtalk.domain.enums.DingtalkExportJobStatus;
import com.example.dataplatform.dingtalk.service.DingtalkMarkdownExportService;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportCreateResponse;
import com.example.dataplatform.dingtalk.domain.vo.DingtalkMarkdownExportJobResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DingtalkMarkdownExportController.class)
class DingtalkMarkdownExportControllerTests {
    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DingtalkMarkdownExportService exportService;

    @Test
    void createsExportJob() throws Exception {
        when(exportService.create(any()))
                .thenReturn(new DingtalkMarkdownExportCreateResponse("exp_001", DingtalkExportJobStatus.PENDING));

        mockMvc.perform(post("/api/dingtalk/markdown-exports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "wikiPath": "software/ai/version",
                                  "outputDirectory": "E:/exports/dingtalk"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value("exp_001"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void getsExportJob() throws Exception {
        DingtalkMarkdownExportJobResponse response = new DingtalkMarkdownExportJobResponse();
        response.setJobId("exp_001");
        response.setStatus(DingtalkExportJobStatus.SUCCESS);
        response.setTotalDocs(2);
        response.setExportedDocs(2);
        response.setFailedDocs(0);
        when(exportService.get("exp_001")).thenReturn(response);

        mockMvc.perform(get("/api/dingtalk/markdown-exports/exp_001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value("exp_001"))
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.totalDocs").value(2));
    }
}
