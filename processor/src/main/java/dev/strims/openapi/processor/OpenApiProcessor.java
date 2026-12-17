package dev.strims.openapi.processor;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.StandardLocation;

/**
 * Generates {@code META-INF/openapi/openapi.json} and {@code openapi.yaml} from the Spring MVC, Spring WebFlux and
 * JAX-RS endpoints in the code being compiled. Add the jar as an annotation processor; no annotations or
 * configuration are needed.
 *
 * <p>Endpoints are collected in every round and the document is written once, in the last round, after other
 * processors (Lombok, MapStruct...) are done.
 */
public final class OpenApiProcessor extends AbstractProcessor {

    private final Map<String, TypeElement> sourceTypes = new LinkedHashMap<>();
    private Options options;
    private boolean generated;

    /** Called by the compiler, which finds the processor through {@code META-INF/services}. */
    public OpenApiProcessor() {
    }

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        options = Options.parse(processingEnv.getOptions(), processingEnv.getMessager());
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public Set<String> getSupportedOptions() {
        return processingEnv == null ? new LinkedHashSet<>(Options.NAMES) : Options.supported(processingEnv.getOptions());
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (!roundEnv.processingOver()) {
            for (Element element : roundEnv.getRootElements()) {
                collect(element);
            }
        } else if (!generated) {
            generated = true;
            generate();
        }
        return false; // never claim annotations: other processors must still see them
    }

    private void collect(Element element) {
        if (element instanceof TypeElement type) {
            sourceTypes.put(type.getQualifiedName().toString(), type);
            for (Element enclosed : type.getEnclosedElements()) {
                collect(enclosed);
            }
        }
    }

    private void generate() {
        long start = System.nanoTime();
        try {
            Context ctx = new Context(processingEnv, options, sourceTypes.keySet());
            List<TypeElement> types = new ArrayList<>();
            for (Map.Entry<String, TypeElement> entry : sourceTypes.entrySet()) {
                TypeElement current = processingEnv.getElementUtils().getTypeElement(entry.getKey());
                types.add(current != null ? current : entry.getValue());
            }
            List<ApiOperation> operations = new ArrayList<>();
            operations.addAll(new SpringScanner(ctx).scan(types));
            operations.addAll(new JaxRsScanner(ctx).scan(types));
            if (operations.isEmpty()) {
                if (options.verbose) {
                    note("no Spring or JAX-RS endpoints in this compilation; nothing to write.");
                }
                return;
            }
            Map<String, Object> document = new SpecBuilder(ctx, types).build(operations);
            if (options.openApi30) {
                document = Downgrade.to30(document);
            }
            List<String> written = new ArrayList<>();
            for (String format : options.formats) {
                written.add(write(format, document));
            }
            if (options.verbose) {
                Object paths = document.get("paths");
                int count = paths instanceof Map<?, ?> map ? map.size() : 0;
                note("wrote " + String.join(" and ", written) + " (" + count + " paths, "
                        + ctx.schemas.components().size() + " schemas) in "
                        + (System.nanoTime() - start) / 1_000_000 + " ms.");
            }
        } catch (IOException e) {
            fail("could not write the OpenAPI document: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            fail("failed to generate the OpenAPI document (" + e + "). This is a bug in strims-openapi; please report it "
                    + "with the stack trace below.", e);
        }
    }

    private String write(String format, Map<String, Object> document) throws IOException {
        String content = format.equals("json") ? Json.write(document) : Yaml.write(document);
        String relative = (options.outputDir.isEmpty() ? "" : options.outputDir + "/") + options.outputName + "." + format;
        FileObject file = processingEnv.getFiler().createResource(StandardLocation.CLASS_OUTPUT, "", relative);
        try (Writer writer = new OutputStreamWriter(file.openOutputStream(), StandardCharsets.UTF_8)) {
            writer.write(content);
        }
        return relative;
    }

    private void note(String message) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE, "strims-openapi: " + message);
    }

    /** A bug in this processor must not break the user's build, unless they asked for strict mode. */
    private void fail(String message, Exception e) {
        StringBuilder trace = new StringBuilder(message);
        for (StackTraceElement frame : e.getStackTrace()) {
            trace.append("\n\tat ").append(frame);
            if (!frame.getClassName().startsWith("dev.strims.")) {
                break;
            }
        }
        processingEnv.getMessager().printMessage(options.strict ? Diagnostic.Kind.ERROR : Diagnostic.Kind.WARNING,
                "strims-openapi: " + trace);
    }
}
