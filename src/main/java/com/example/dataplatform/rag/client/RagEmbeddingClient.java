package com.example.dataplatform.rag.client;

import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingModel;
import com.example.dataplatform.rag.domain.internal.RagEmbeddingResult;

import java.util.List;

public interface RagEmbeddingClient {
    RagEmbeddingModel model();

    int maxBatchSize();

    RagEmbeddingResult embed(List<String> inputs, RagEmbeddingInputType inputType);
}
