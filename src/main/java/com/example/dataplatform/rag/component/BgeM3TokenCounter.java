package com.example.dataplatform.rag.component;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import com.example.dataplatform.config.RagTokenizationProperties;
import com.example.dataplatform.rag.domain.enums.RagEmbeddingInputType;
import com.example.dataplatform.rag.domain.internal.RagTokenCount;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToIntFunction;

public final class BgeM3TokenCounter implements RagTokenCounter {
    private static final long MAX_TOKENIZER_BYTES = 64L * 1024 * 1024;
    private static final String DJL_OPT_OUT_TRACKING = "OPT_OUT_TRACKING";
    private static final Object TOKENIZER_LOAD_LOCK = new Object();

    private final String modelName;
    private final int maxContextTokens;
    private final ToIntFunction<String> encoder;
    private final AutoCloseable resource;
    private boolean closed;

    public BgeM3TokenCounter(RagTokenizationProperties properties) {
        this(load(properties));
    }

    BgeM3TokenCounter(String modelName,
                      int maxContextTokens,
                      ToIntFunction<String> encoder,
                      AutoCloseable resource) {
        this.modelName = requireModelName(modelName);
        if (maxContextTokens <= 0) {
            throw configurationInvalid("maxContextTokens must be positive");
        }
        this.maxContextTokens = maxContextTokens;
        this.encoder = Objects.requireNonNull(encoder, "encoder must not be null");
        this.resource = Objects.requireNonNull(resource, "resource must not be null");
    }

    private BgeM3TokenCounter(LoadedTokenizer loaded) {
        this(loaded.modelName(), loaded.maxContextTokens(),
                text -> loaded.tokenizer().encode(text, true, false).getIds().length,
                loaded.tokenizer());
    }

    @Override
    public synchronized RagTokenCount count(String text, RagEmbeddingInputType inputType) {
        if (closed) {
            throw tokenizationFailed("Token counter is closed");
        }
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("text must not be blank");
        }
        Objects.requireNonNull(inputType, "inputType must not be null");
        try {
            int tokens = encoder.applyAsInt(text);
            if (tokens <= 0) {
                throw tokenizationFailed("Tokenizer returned an invalid token count");
            }
            return new RagTokenCount(modelName, inputType, tokens, maxContextTokens);
        } catch (BusinessException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw tokenizationFailed("Failed to tokenize text: " + safeMessage(exception));
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            resource.close();
        } catch (Exception exception) {
            throw tokenizationFailed("Failed to close tokenizer: " + safeMessage(exception));
        }
    }

    private static LoadedTokenizer load(RagTokenizationProperties properties) {
        Objects.requireNonNull(properties, "properties must not be null");
        String modelName = requireModelName(properties.getModel());
        if (!"bge-m3".equalsIgnoreCase(modelName)) {
            throw configurationInvalid("BgeM3TokenCounter requires model bge-m3");
        }
        if (properties.getMaxContextTokens() <= 0) {
            throw configurationInvalid("maxContextTokens must be positive");
        }
        Path tokenizerPath = validateTokenizerPath(properties.getTokenizerPath());
        String expectedSha256 = validateExpectedSha256(properties.getExpectedSha256());
        String actualSha256 = sha256(tokenizerPath);
        if (!actualSha256.equals(expectedSha256)) {
            throw configurationInvalid("tokenizer SHA-256 does not match configuration");
        }
        try {
            HuggingFaceTokenizer tokenizer = loadLocalTokenizer(tokenizerPath, properties.getMaxContextTokens());
            return new LoadedTokenizer(modelName, properties.getMaxContextTokens(), tokenizer);
        } catch (IOException | RuntimeException exception) {
            throw configurationInvalid("Failed to load tokenizer: " + safeMessage(exception));
        }
    }

    private static HuggingFaceTokenizer loadLocalTokenizer(Path tokenizerPath, int maxContextTokens)
            throws IOException {
        synchronized (TOKENIZER_LOAD_LOCK) {
            String originalTrackingSetting = System.getProperty(DJL_OPT_OUT_TRACKING);
            try {
                System.setProperty(DJL_OPT_OUT_TRACKING, Boolean.TRUE.toString());
                return HuggingFaceTokenizer.newInstance(tokenizerPath, Map.of(
                        "truncation", "false",
                        "modelMaxLength", Integer.toString(maxContextTokens)
                ));
            } finally {
                if (originalTrackingSetting == null) {
                    System.clearProperty(DJL_OPT_OUT_TRACKING);
                } else {
                    System.setProperty(DJL_OPT_OUT_TRACKING, originalTrackingSetting);
                }
            }
        }
    }

    private static Path validateTokenizerPath(Path configuredPath) {
        if (configuredPath == null) {
            throw configurationInvalid("tokenizerPath must not be null");
        }
        Path path = configuredPath.toAbsolutePath().normalize();
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) {
                throw configurationInvalid("tokenizerPath must be a regular file and not a symbolic link");
            }
            long size = Files.size(path);
            if (size <= 0 || size > MAX_TOKENIZER_BYTES) {
                throw configurationInvalid("tokenizer file size is invalid");
            }
            return path;
        } catch (BusinessException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw configurationInvalid("Failed to inspect tokenizer file: " + safeMessage(exception));
        }
    }

    private static String validateExpectedSha256(String expectedSha256) {
        if (expectedSha256 == null || !expectedSha256.matches("(?i)[0-9a-f]{64}")) {
            throw configurationInvalid("expectedSha256 must be a 64-character hexadecimal SHA-256");
        }
        return expectedSha256.toLowerCase(Locale.ROOT);
    }

    private static String sha256(Path path) {
        try (InputStream input = Files.newInputStream(path)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            for (int read; (read = input.read(buffer)) >= 0; ) {
                if (read > 0) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException exception) {
            throw configurationInvalid("Failed to calculate tokenizer SHA-256: " + safeMessage(exception));
        }
    }

    private static String requireModelName(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            throw configurationInvalid("model must not be blank");
        }
        return modelName.trim();
    }

    private static BusinessException configurationInvalid(String message) {
        return new BusinessException(ErrorCode.RAG_TOKENIZATION_CONFIGURATION_INVALID, message);
    }

    private static BusinessException tokenizationFailed(String message) {
        return new BusinessException(ErrorCode.RAG_TOKENIZATION_FAILED, message);
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }

    private record LoadedTokenizer(
            String modelName,
            int maxContextTokens,
            HuggingFaceTokenizer tokenizer
    ) {
    }
}
