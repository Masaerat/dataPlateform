package com.example.dataplatform.documentdelivery.service;

import com.example.dataplatform.dingtalk.domain.entity.DingtalkExportDocument;
import com.example.dataplatform.documentdelivery.domain.internal.DocumentPackageResult;

import java.util.List;

/**
 * 文档交付打包服务接口。
 */
public interface DocumentPackageService {
    DocumentPackageResult packageExport(String deliveryId,
                                        String outputDirectory,
                                        List<DingtalkExportDocument> packageableDocuments,
                                        List<DingtalkExportDocument> failedDocuments);
}
