package cl.atk.nomina.batch.procurement.diagnostics;

import cl.atk.nomina.batch.procurement.config.ProcurementDiagnosticsProperties;
import cl.atk.nomina.batch.procurement.dto.ProcurementDocumentRequest;
import cl.atk.nomina.batch.shared.logging.LoggingContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

@Service
public class ProcurementPayloadCaptureService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProcurementPayloadCaptureService.class);
    private static final Set<String> ALLOWED_PROFILES = Set.of("local", "qa");

    private final boolean enabled;
    private final String directory;
    private final ObjectMapper objectMapper;
    private final ObjectReader jsonReader;

    public ProcurementPayloadCaptureService(
            ProcurementDiagnosticsProperties properties, Environment environment, ObjectMapper objectMapper) {
        String[] profiles = environment.getActiveProfiles();
        boolean allowed = profiles.length > 0 && Arrays.stream(profiles).allMatch(ALLOWED_PROFILES::contains);
        enabled = properties.isCaptureEnabled() && allowed;
        directory = properties.getCaptureDirectory();
        this.objectMapper = objectMapper;
        jsonReader = objectMapper.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        if (properties.isCaptureEnabled() && !allowed) {
            LOGGER.warn("Captura Procurement omitida: requiere perfiles activos exclusivamente local o qa");
        }
    }

    public Capture captureRequest(String family, ProcurementCaptureContext context, String requestBody) {
        if (!enabled) {
            return null;
        }
        try {
            Capture capture = newCapture(family, context);
            writeNew(capture.file("request.json"), requestBody);
            writeMetadata(capture, null, "PREPARED");
            return capture;
        } catch (IOException | RuntimeException exception) {
            warn("request", exception);
            return null;
        }
    }

    public void capturePreview(ProcurementDocumentRequest request, ProcurementCaptureContext context) {
        if (!enabled) {
            return;
        }
        try {
            String body = objectMapper.writeValueAsString(request);
            Capture capture = newCapture(request.codTipDocumt(), context);
            writeNew(capture.file("preview.json"), body);
            writeMetadata(capture, null, "PREVIEW");
        } catch (IOException | RuntimeException exception) {
            warn("preview", exception);
        }
    }

    public void captureResponse(Capture capture, int httpStatus, String responseBody) {
        if (capture == null) {
            return;
        }
        capture.httpResponseObserved = true;
        try {
            writeNew(capture.file(isJson(responseBody) ? "response.json" : "response.txt"), responseBody);
        } catch (IOException | RuntimeException exception) {
            warn("response", exception);
        }
        writeMetadata(capture, httpStatus, "HTTP_RESPONSE");
    }

    public void captureResponseReadError(Capture capture, int httpStatus) {
        if (capture != null) {
            capture.httpResponseObserved = true;
            writeMetadata(capture, httpStatus, "RESPONSE_READ_ERROR");
        }
    }

    public void captureTransportError(Capture capture) {
        if (capture != null && !capture.httpResponseObserved) {
            writeMetadata(capture, null, "NO_HTTP_RESPONSE");
        }
    }

    private Capture newCapture(String family, ProcurementCaptureContext context) throws IOException {
        if (directory == null || directory.isBlank()) {
            throw new IOException("Capture directory missing");
        }
        String safeFamily = "CMP".equals(family) || "HNR".equals(family) ? family : "UNKNOWN";
        Long payroll = context == null ? null : context.numeroNomina();
        Long document = context == null ? null : context.idDocumento();
        ZonedDateTime timestamp = ZonedDateTime.now();
        String id = UUID.randomUUID().toString();
        Path root = Files.createDirectories(Path.of(directory).toAbsolutePath().normalize()).toRealPath();
        Path date = createSubdirectory(root, timestamp.toLocalDate().toString());
        Path destination = createSubdirectory(date, payroll == null ? "general" : "nomina-" + payroll);
        String prefix = id + "-documento-" + (document == null ? "desconocido" : document) + "-" + safeFamily;
        return new Capture(id, timestamp.toOffsetDateTime().toString(), safeFamily, LoggingContext.getJobExecutionId(),
                payroll, document,
                destination, prefix);
    }

    private Path createSubdirectory(Path parent, String name) throws IOException {
        Path child = parent.resolve(name);
        try {
            Files.createDirectory(child);
        } catch (FileAlreadyExistsException exception) {
            if (!Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                throw exception;
            }
        }
        return child;
    }

    private boolean isJson(String body) {
        try {
            JsonNode parsed = jsonReader.readValue(body);
            return parsed != null && !parsed.isMissingNode();
        } catch (JsonProcessingException exception) {
            return false;
        }
    }

    private void writeNew(Path file, String body) throws IOException {
        Files.writeString(file, body, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    private void writeMetadata(Capture capture, Integer httpStatus, String outcome) {
        try {
            String body = objectMapper.writeValueAsString(new Metadata(
                    capture.id, capture.timestamp, capture.family, capture.jobExecutionId,
                    capture.numeroNomina, capture.idDocumento,
                    httpStatus, outcome));
            Files.writeString(capture.file("metadata.json"), body, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | RuntimeException exception) {
            warn("metadata", exception);
        }
    }

    private void warn(String stage, Exception exception) {
        LOGGER.warn("Fallo en captura Procurement stage={} errorType={}", stage, exception.getClass().getSimpleName());
    }

    public static final class Capture {
        private final String id;
        private final String timestamp;
        private final String family;
        private final Long jobExecutionId;
        private final Long numeroNomina;
        private final Long idDocumento;
        private final Path directory;
        private final String prefix;
        private boolean httpResponseObserved;

        private Capture(String id, String timestamp, String family, Long jobExecutionId, Long numeroNomina, Long idDocumento,
                Path directory, String prefix) {
            this.id = id;
            this.timestamp = timestamp;
            this.family = family;
            this.jobExecutionId = jobExecutionId;
            this.numeroNomina = numeroNomina;
            this.idDocumento = idDocumento;
            this.directory = directory;
            this.prefix = prefix;
        }

        private Path file(String suffix) {
            return directory.resolve(prefix + "-" + suffix);
        }
    }

    private record Metadata(String captureId, String timestamp, String family, Long jobExecutionId,
            Long numeroNomina, Long idDocumento,
            Integer httpStatus, String outcome) {
    }
}
