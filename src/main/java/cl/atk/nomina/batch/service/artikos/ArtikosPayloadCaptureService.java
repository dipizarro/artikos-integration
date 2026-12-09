package cl.atk.nomina.batch.service.artikos;

import cl.atk.nomina.batch.config.ArtikosDiagnosticsProperties;
import cl.atk.nomina.batch.domain.ResultadoNomina;
import cl.atk.nomina.batch.domain.artikos.ArtikosOperation;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.shared.logging.LoggingContext;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class ArtikosPayloadCaptureService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ArtikosPayloadCaptureService.class);
    private static final Set<String> ALLOWED_PROFILES = Set.of("local", "qa");
    private static final String LT = "(?:<|&(?:amp;){0,2}lt;|&#(?:60|x3c);)";
    private static final String GT = "(?:>|&(?:amp;){0,2}gt;|&#(?:62|x3e);)";
    private static final String SECRET_FIELD = "(?:(?:(?:access|refresh|auth)[_-]?)?token|password|passwd"
            + "|(?:client[_-]?)?secret|credentials?|authorization|api[_-]?key)";
    private static final Pattern PRIVATE_ELEMENT = Pattern.compile(
            "(?is)(" + LT + "((?:[\\w.-]+:)?(?:" + SECRET_FIELD + "|URL[_-]?Documento))(?:\\s+.*?)?"
                    + GT + ").*?(" + LT + "/\\2\\s*" + GT + ")");
    private static final Pattern JSON_CREDENTIAL = Pattern.compile(
            "(?i)(\"" + SECRET_FIELD + "\"\\s*:\\s*\")(?:\\\\.|[^\"\\\\])*+(\")");
    private static final Pattern AUTH_VALUE = Pattern.compile(
            "(?i)(\\bAuthorization\\s*[:=]\\s*(?:Bearer|Basic)\\s+)[\\w+/=.~-]+");
    private static final Pattern CREDENTIAL_ATTRIBUTE = Pattern.compile(
            "(?is)(\\s+(?:[\\w.-]+:)?" + SECRET_FIELD + "\\s*=\\s*([\"'])).*?\\2");
    private static final Pattern URL = Pattern.compile(
            "(?i)https?://(?:(?!&(?:amp;){0,2}(?:lt|gt|quot|apos);|&#(?:34|39|60|62|x22|x27|x3c|x3e);)"
                    + "[^\\s<>\"'])++");

    private final boolean enabled;
    private final String directory;
    private final ObjectMapper objectMapper;

    public ArtikosPayloadCaptureService(
            ArtikosDiagnosticsProperties properties, Environment environment, ObjectMapper objectMapper) {
        String[] profiles = environment.getActiveProfiles();
        boolean allowed = profiles.length > 0 && Arrays.stream(profiles).allMatch(ALLOWED_PROFILES::contains);
        enabled = properties.isCaptureEnabled() && allowed;
        directory = properties.getCaptureDirectory();
        this.objectMapper = objectMapper;
        if (properties.isCaptureEnabled() && !allowed) {
            LOGGER.warn("Captura SOAP Artikos omitida: requiere perfiles activos exclusivamente local o qa");
        }
    }

    public Capture captureGenerated(ArtikosProfileType profile, ResultadoNomina result, String xml, Outcome outcome) {
        if (!enabled || !StringUtils.hasText(xml)) {
            return null;
        }
        var summary = new Summary(result.status(), result.totalDocuments(), result.totalOk(), result.totalNok());
        var context = new CaptureContext(ArtikosOperation.NOMFACTRES, profile,
                result.jobExecutionId() == null ? loggedJobId() : result.jobExecutionId(), result.numeroNomina(), summary);
        var capture = openCapture(context);
        if (capture != null) {
            try {
                writeNew(capture.file("nomfactres.xml"), xml);
            } catch (IOException | RuntimeException exception) {
                warn("nomfactres", exception);
            }
            writeMetadata(capture, null, outcome);
        }
        return capture;
    }

    Capture prepare(ArtikosOperation operation, ArtikosProfileType profile, Long numeroNomina) {
        if (!enabled) {
            return null;
        }
        var capture = openCapture(new CaptureContext(operation, profile, loggedJobId(), numeroNomina, null));
        if (capture != null) {
            writeMetadata(capture, null, Outcome.PREPARED);
        }
        return capture;
    }

    private Capture openCapture(CaptureContext context) {
        try {
            if (!StringUtils.hasText(directory)) {
                throw new IOException("Capture directory missing");
            }
            var timestamp = ZonedDateTime.now();
            Path root = Files.createDirectories(Path.of(directory).toAbsolutePath().normalize()).toRealPath();
            Path date = createSubdirectory(root, timestamp.toLocalDate().toString());
            Long number = context.numeroNomina();
            Path payroll = createSubdirectory(date, number == null ? "general" : "nomina-" + number);
            return new Capture(payroll, UUID.randomUUID().toString(), timestamp.toOffsetDateTime().toString(), context);
        } catch (IOException | RuntimeException exception) {
            warn("prepare", exception);
            return null;
        }
    }

    private Long loggedJobId() {
        String job = LoggingContext.snapshot().get(LoggingContext.JOB_EXECUTION_ID);
        try {
            return job == null ? null : Long.valueOf(job);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    void captureRequest(Capture capture, String request, String token) {
        writeSoap(capture, "soap-request.xml", request, token);
    }

    void startAttempt(Capture capture) {
        if (capture != null) {
            capture.attempts++;
        }
    }

    void captureResponse(Capture capture, int status, boolean httpError, String response, String token) {
        if (capture != null) {
            if (!response.isEmpty()) {
                writeSoap(capture, "soap-response-" + capture.attempts + ".xml", response, token);
            }
            completeAttempt(capture, status, httpError ? Outcome.HTTP_ERROR : Outcome.HTTP_RESPONSE);
        }
    }

    void responseReadFailed(Capture capture, int status) {
        if (capture != null) {
            completeAttempt(capture, status, Outcome.RESPONSE_READ_ERROR);
        }
    }

    void transportFailed(Capture capture) {
        if (capture != null && capture.history.size() < capture.attempts) {
            completeAttempt(capture, null, Outcome.NO_HTTP_RESPONSE);
        }
    }

    private void completeAttempt(Capture capture, Integer httpStatus, Outcome outcome) {
        capture.history.add(new Attempt(capture.attempts, httpStatus, outcome));
        writeMetadata(capture, httpStatus, outcome);
    }

    private void writeSoap(Capture capture, String suffix, String body, String token) {
        if (capture != null) {
            try {
                writeNew(capture.file(suffix), sanitizeSoap(body, token));
            } catch (IOException | RuntimeException exception) {
                warn(suffix, exception);
            }
        }
    }

    private String sanitizeSoap(String body, String token) {
        String masked = PRIVATE_ELEMENT.matcher(body).replaceAll("$1****$3");
        masked = JSON_CREDENTIAL.matcher(masked).replaceAll("$1****$2");
        masked = AUTH_VALUE.matcher(masked).replaceAll("$1****");
        masked = CREDENTIAL_ATTRIBUTE.matcher(masked).replaceAll("$1****$2");
        masked = URL.matcher(masked).replaceAll(match -> {
            String url = match.group();
            return url.contains("?") || url.contains("#") || url.contains("@")
                    || url.contains("%3f") || url.contains("%3F") || url.contains("%23")
                    ? "****" : Matcher.quoteReplacement(url);
        });
        if (StringUtils.hasText(token)) {
            String escaped = escapeToken(token);
            masked = masked.replace(escapeToken(escaped), "****").replace(escaped, "****").replace(token, "****");
        }
        return masked;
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

    private void writeMetadata(Capture capture, Integer httpStatus, Outcome outcome) {
        var context = capture.context;
        try {
            String body = objectMapper.writeValueAsString(new Metadata(
                    capture.id, context.operation(), capture.timestamp, context.profile(), context.jobExecutionId(),
                    context.numeroNomina(), context.summary(), capture.attempts, httpStatus, outcome, capture.history));
            Files.writeString(capture.file("metadata.json"), body, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | RuntimeException exception) {
            warn("metadata", exception);
        }
    }

    private void warn(String stage, Exception exception) {
        LOGGER.warn("Fallo en captura SOAP Artikos stage={} errorType={}", stage, exception.getClass().getSimpleName());
    }

    public enum Outcome {
        DRY_RUN, LOCAL_ONLY, PREPARED, HTTP_RESPONSE, HTTP_ERROR, RESPONSE_READ_ERROR, NO_HTTP_RESPONSE
    }

    public static final class Capture {
        private final Path directory;
        private final String id;
        private final String timestamp;
        private final CaptureContext context;
        private final List<Attempt> history = new ArrayList<>();
        private int attempts;

        private Capture(Path directory, String id, String timestamp, CaptureContext context) {
            this.directory = directory;
            this.id = id;
            this.timestamp = timestamp;
            this.context = context;
        }

        private Path file(String suffix) {
            String job = context.jobExecutionId() == null ? "desconocido" : context.jobExecutionId().toString();
            return directory.resolve("job-" + job + "-" + context.operation() + "-" + id + "-" + suffix);
        }
    }

    private record CaptureContext(ArtikosOperation operation, ArtikosProfileType profile, Long jobExecutionId,
            Long numeroNomina, Summary summary) {
    }

    private record Summary(String resultStatus, Integer totalDocuments, Integer totalOk, Integer totalNok) {
    }

    private record Attempt(int number, Integer httpStatus, Outcome outcome) {
    }

    private record Metadata(String captureId, ArtikosOperation operation, String timestamp, ArtikosProfileType profile,
            Long jobExecutionId, Long numeroNomina, @JsonUnwrapped Summary summary, int attempts, Integer httpStatus,
            Outcome outcome, List<Attempt> attemptHistory) {
    }
}
