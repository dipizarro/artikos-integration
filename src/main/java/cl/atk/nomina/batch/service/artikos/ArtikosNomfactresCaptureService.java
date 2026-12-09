package cl.atk.nomina.batch.service.artikos;

import cl.atk.nomina.batch.config.ArtikosDiagnosticsProperties;
import cl.atk.nomina.batch.domain.ResultadoNomina;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class ArtikosNomfactresCaptureService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ArtikosNomfactresCaptureService.class);
    private static final Set<String> ALLOWED_PROFILES = Set.of("local", "qa");
    private static final Pattern TOKEN_ELEMENT = Pattern.compile(
            "(?is)(<(?:[\\w.-]+:)?Token(?:\\s+[^>]*)?>).*?(</(?:[\\w.-]+:)?Token\\s*>)");

    private final boolean enabled;
    private final String directory;
    private final ObjectMapper objectMapper;

    public ArtikosNomfactresCaptureService(
            ArtikosDiagnosticsProperties properties, Environment environment, ObjectMapper objectMapper) {
        String[] profiles = environment.getActiveProfiles();
        boolean allowed = profiles.length > 0 && Arrays.stream(profiles).allMatch(ALLOWED_PROFILES::contains);
        enabled = properties.isCaptureEnabled() && allowed;
        directory = properties.getCaptureDirectory();
        this.objectMapper = objectMapper;
        if (properties.isCaptureEnabled() && !allowed) {
            LOGGER.warn("Captura NOMFACTRES omitida: requiere perfiles activos exclusivamente local o qa");
        }
    }

    public Capture captureGenerated(ArtikosProfileType profile, ResultadoNomina result, String xml, Outcome outcome) {
        if (!enabled || !StringUtils.hasText(xml)) {
            return null;
        }
        try {
            if (!StringUtils.hasText(directory)) {
                throw new IOException("Capture directory missing");
            }
            var timestamp = ZonedDateTime.now();
            Path root = Files.createDirectories(Path.of(directory).toAbsolutePath().normalize()).toRealPath();
            Path date = createSubdirectory(root, timestamp.toLocalDate().toString());
            Path payroll = createSubdirectory(date, result.numeroNomina() == null ? "general" : "nomina-" + result.numeroNomina());
            String id = UUID.randomUUID().toString();
            var capture = new Capture(payroll, id, timestamp.toOffsetDateTime().toString(), profile, result);
            writeNew(capture.file("nomfactres.xml"), xml);
            writeMetadata(capture, outcome);
            return capture;
        } catch (IOException | RuntimeException exception) {
            warn("nomfactres", exception);
            return null;
        }
    }

    void captureRequest(Capture capture, String request, String token) {
        writeSoap(capture, "soap-request.xml", request, token);
    }

    void startAttempt(Capture capture) {
        if (capture != null) {
            capture.attempts++;
            capture.httpStatus = null;
        }
    }

    void captureResponse(Capture capture, int status, boolean httpError, String response, String token) {
        if (capture != null) {
            capture.httpStatus = status;
            writeSoap(capture, "soap-response-" + capture.attempts + ".xml", response, token);
            writeMetadata(capture, httpError ? Outcome.HTTP_ERROR : Outcome.HTTP_RESPONSE);
        }
    }

    void responseReadFailed(Capture capture, int status) {
        if (capture != null) {
            capture.httpStatus = status;
            writeMetadata(capture, Outcome.RESPONSE_READ_ERROR);
        }
    }

    void transportFailed(Capture capture) {
        if (capture != null && capture.httpStatus == null) {
            writeMetadata(capture, Outcome.NO_HTTP_RESPONSE);
        }
    }

    private void writeSoap(Capture capture, String suffix, String body, String token) {
        if (capture != null) {
            try {
                writeNew(capture.file(suffix), maskTokens(body, token));
            } catch (IOException | RuntimeException exception) {
                warn(suffix, exception);
            }
        }
    }

    private String maskTokens(String xml, String token) {
        String masked = TOKEN_ELEMENT.matcher(xml).replaceAll("$1****$2");
        if (!StringUtils.hasText(token)) {
            return masked;
        }
        String escaped = escapeToken(token);
        return masked.replace(escapeToken(escaped), "****").replace(escaped, "****").replace(token, "****");
    }

    private String escapeToken(String token) {
        return token.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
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

    private void writeNew(Path file, String body) throws IOException {
        Files.writeString(file, body, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    private void writeMetadata(Capture capture, Outcome outcome) {
        var result = capture.result;
        try {
            String body = objectMapper.writeValueAsString(new Metadata(
                    capture.id, capture.timestamp, capture.profile, result.jobExecutionId(), result.numeroNomina(),
                    result.status(), result.totalDocuments(), result.totalOk(), result.totalNok(), capture.attempts,
                    capture.httpStatus, outcome));
            Files.writeString(capture.file("metadata.json"), body, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | RuntimeException exception) {
            warn("metadata", exception);
        }
    }

    private void warn(String stage, Exception exception) {
        LOGGER.warn("Fallo en captura NOMFACTRES stage={} errorType={}", stage, exception.getClass().getSimpleName());
    }

    public enum Outcome {
        DRY_RUN, LOCAL_ONLY, PREPARED, HTTP_RESPONSE, HTTP_ERROR, RESPONSE_READ_ERROR, NO_HTTP_RESPONSE
    }

    public static final class Capture {
        private final Path directory;
        private final String id;
        private final String timestamp;
        private final ArtikosProfileType profile;
        private final ResultadoNomina result;
        private int attempts;
        private Integer httpStatus;

        private Capture(Path directory, String id, String timestamp, ArtikosProfileType profile, ResultadoNomina result) {
            this.directory = directory;
            this.id = id;
            this.timestamp = timestamp;
            this.profile = profile;
            this.result = result;
        }

        private Path file(String suffix) {
            String job = result.jobExecutionId() == null ? "desconocido" : result.jobExecutionId().toString();
            return directory.resolve("job-" + job + "-" + id + "-" + suffix);
        }
    }

    private record Metadata(String captureId, String timestamp, ArtikosProfileType profile, Long jobExecutionId,
            Long numeroNomina, String resultStatus, Integer totalDocuments, Integer totalOk, Integer totalNok,
            int attempts, Integer httpStatus, Outcome outcome) {
    }
}
