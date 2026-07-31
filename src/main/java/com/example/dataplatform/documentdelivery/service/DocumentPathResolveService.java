package com.example.dataplatform.documentdelivery.service;

import com.example.dataplatform.documentdelivery.domain.internal.ResolvedDocumentSource;

public interface DocumentPathResolveService {
    ResolvedDocumentSource resolve(String path);
}
