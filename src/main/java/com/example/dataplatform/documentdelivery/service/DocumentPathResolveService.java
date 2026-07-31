package com.example.dataplatform.documentdelivery.service;

import com.example.dataplatform.documentdelivery.domain.internal.ResolvedDocumentSource;

/**
 * 文档来源路径解析服务接口。
 */
public interface DocumentPathResolveService {
    ResolvedDocumentSource resolve(String path);
}
