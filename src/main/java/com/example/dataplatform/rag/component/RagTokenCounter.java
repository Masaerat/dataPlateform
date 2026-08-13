package com.example.dataplatform.rag.component;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagTokenCount;

public interface RagTokenCounter extends AutoCloseable {
    RagTokenCount count(String text, RagEmbeddingInputType inputType);

    @Override
    void close();
}
