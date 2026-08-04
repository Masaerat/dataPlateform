package com.example.dataplatform.architecture;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LayeringArchitectureTests {
    private static final List<String> MAPPER_SQL_ANNOTATIONS = List.of(
            "org.apache.ibatis.annotations.Select",
            "org.apache.ibatis.annotations.Insert",
            "org.apache.ibatis.annotations.Update",
            "org.apache.ibatis.annotations.Delete",
            "org.apache.ibatis.annotations.InsertProvider",
            "org.apache.ibatis.annotations.UpdateProvider",
            "org.apache.ibatis.annotations.DeleteProvider",
            "org.apache.ibatis.annotations.SelectProvider"
    );

    @Test
    void mapperInterfacesDoNotContainSqlAnnotations() throws Exception {
        Path mapperRoot = Path.of("src/main/java/com/example/dataplatform/dingtalk/mapper");

        List<String> violations = Files.walk(mapperRoot)
                .filter(path -> path.toString().endsWith(".java"))
                .flatMap(path -> MAPPER_SQL_ANNOTATIONS.stream()
                        .filter(annotation -> contains(path, "import " + annotation)
                                || contains(path, "@" + simpleName(annotation)))
                        .map(annotation -> mapperRoot.relativize(path) + " uses " + simpleName(annotation)))
                .toList();

        assertThat(violations).isEmpty();
    }

    @Test
    void serviceRootContainsOnlyApplicationContractsAndApprovedImplementationDirectories() throws Exception {
        Path serviceRoot = Path.of("src/main/java/com/example/dataplatform/dingtalk/service");
        List<String> implementationDirectories = List.of("impl", "cache");

        List<String> unexpectedEntries = Files.list(serviceRoot)
                .filter(path -> {
                    String name = path.getFileName().toString();
                    return Files.isDirectory(path)
                            ? !implementationDirectories.contains(name)
                            : !name.endsWith("Service.java");
                })
                .map(path -> serviceRoot.relativize(path).toString())
                .toList();

        assertThat(unexpectedEntries).isEmpty();
    }

    @Test
    void oldTopLevelTechnicalPackagesDoNotContainJavaFiles() throws Exception {
        List<Path> oldTechnicalPackages = List.of(
                Path.of("src/main/java/com/example/dataplatform/controller"),
                Path.of("src/main/java/com/example/dataplatform/dto"),
                Path.of("src/main/java/com/example/dataplatform/entity"),
                Path.of("src/main/java/com/example/dataplatform/enums"),
                Path.of("src/main/java/com/example/dataplatform/mapper"),
                Path.of("src/main/java/com/example/dataplatform/util"),
                Path.of("src/main/java/com/example/dataplatform/vo"),
                Path.of("src/main/java/com/example/dataplatform/service/export"),
                Path.of("src/main/java/com/example/dataplatform/service/dingtalk")
        );

        List<String> leftovers = oldTechnicalPackages.stream()
                .filter(Files::exists)
                .flatMap(path -> walkJavaFiles(path).stream())
                .toList();

        assertThat(leftovers).isEmpty();
    }

    private static boolean contains(Path path, String pattern) {
        try {
            return Files.readString(path).contains(pattern);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String simpleName(String fullyQualifiedName) {
        return fullyQualifiedName.substring(fullyQualifiedName.lastIndexOf('.') + 1);
    }

    private static List<String> walkJavaFiles(Path root) {
        try {
            return Files.walk(root)
                    .filter(path -> path.toString().endsWith(".java"))
                    .map(Path::toString)
                    .toList();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
