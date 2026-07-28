package com.example.dataplatform.architecture;

import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import java.lang.annotation.Annotation;
import java.lang.reflect.Modifier;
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
        Path mapperRoot = Path.of("src/main/java/com/example/dataplatform/mapper");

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
    void servicePackageContainsOnlyContractsAndImplementationClassesLiveUnderImpl() {
        List<Class<?>> serviceClasses = List.of(
                com.example.dataplatform.service.DingtalkMarkdownExportService.class,
                com.example.dataplatform.service.export.WikiPathParser.class,
                com.example.dataplatform.service.export.DingtalkWikiPathResolver.class,
                com.example.dataplatform.service.export.DingtalkDocumentCollector.class,
                com.example.dataplatform.service.export.DocxToMarkdownConverter.class,
                com.example.dataplatform.service.export.LocalExportWriter.class,
                com.example.dataplatform.service.export.DingtalkDocumentExportWorker.class,
                com.example.dataplatform.service.export.DingtalkDocumentTaskScheduler.class
        );

        List<String> violations = serviceClasses.stream()
                .filter(type -> !type.isInterface())
                .filter(type -> !Modifier.isAbstract(type.getModifiers()))
                .filter(type -> !type.getPackageName().contains(".impl"))
                .map(Class::getName)
                .toList();

        assertThat(violations).isEmpty();
    }

    @Test
    void serviceContractsDoNotRegisterSpringBeans() {
        List<Class<?>> serviceContracts = List.of(
                com.example.dataplatform.service.DingtalkMarkdownExportService.class,
                com.example.dataplatform.service.export.WikiPathParser.class,
                com.example.dataplatform.service.export.DingtalkWikiPathResolver.class,
                com.example.dataplatform.service.export.DingtalkDocumentCollector.class,
                com.example.dataplatform.service.export.DocxToMarkdownConverter.class,
                com.example.dataplatform.service.export.LocalExportWriter.class,
                com.example.dataplatform.service.export.DingtalkDocumentExportWorker.class,
                com.example.dataplatform.service.export.DingtalkDocumentTaskScheduler.class
        );

        List<String> violations = serviceContracts.stream()
                .filter(type -> hasAnnotation(type, Service.class) || hasAnnotation(type, Component.class))
                .map(Class::getName)
                .toList();

        assertThat(violations).isEmpty();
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

    private static boolean hasAnnotation(Class<?> type, Class<? extends Annotation> annotationType) {
        return type.isAnnotationPresent(annotationType);
    }
}
