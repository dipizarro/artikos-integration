package cl.atk.nomina.batch.procurement.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import cl.atk.nomina.batch.procurement.config.ProcurementClientProperties;
import cl.atk.nomina.batch.procurement.config.ProcurementDiagnosticsProperties;
import cl.atk.nomina.batch.procurement.diagnostics.ProcurementCaptureContext;
import cl.atk.nomina.batch.procurement.diagnostics.ProcurementPayloadCaptureService;
import cl.atk.nomina.batch.procurement.dto.ProcurementDocumentRequest;
import cl.atk.nomina.batch.procurement.exception.ProcurementClientException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ProcurementPayloadCaptureTest {

    private static final String URL = "https://procurement.test";
    private static final String ENDPOINT = URL + "/api/v1/document";
    private static final String ACCEPTED = "{\"payload\":null,\"statusCode\":0,\"message\":\"success\",\"error\":null}";
    private static final ProcurementCaptureContext CONTEXT = new ProcurementCaptureContext(900042L, 9000421L);

    @TempDir
    private Path temporaryDirectory;
    private final ObjectMapper json = new ObjectMapper();
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    @ParameterizedTest
    @CsvSource({
            "local, CMP, 201, 0",
            "qa, HNR, 201, 0",
            "local, HNR, 400, -20",
            "local, HNR, 400, 42",
            "local, HNR, 500, 42",
            "local, HNR, 200,"
    })
    void capturesExactHttpBodiesAndStatus(String profile, String family, int status, Integer code) throws Exception {
        var request = request(family);
        String body = responseBody(code);
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST)).andExpect(httpRequest -> {
            byte[] sent = ((MockClientHttpRequest) httpRequest).getBodyAsBytes();
            assertThat(Files.readAllBytes(onlyFile("-request.json"))).isEqualTo(sent);
            assertThat(Files.readString(onlyFile("-request.json"))).isEqualTo(json.writeValueAsString(request));
            assertThat(metadata().path("outcome").asText()).isEqualTo("PREPARED");
        }).andRespond(withStatus(HttpStatus.valueOf(status)).body(body)
                .contentType(code == null ? MediaType.TEXT_PLAIN : MediaType.APPLICATION_JSON));
        var client = client(captureService(true, profile));

        if (status == 500 || code == null) {
            assertThatThrownBy(() -> client.postDocument(request, CONTEXT)).isInstanceOf(ProcurementClientException.class);
        } else {
            var result = client.postDocument(request, CONTEXT);
            assertThat(result.statusCode()).isEqualTo(code);
            assertThat(result.successful()).isEqualTo(status == 201);
        }

        var capturedRequest = onlyFile("-request.json");
        var capturedResponse = onlyFile(code == null ? "-response.txt" : "-response.json");
        var metadata = metadata();
        assertThat(Files.readString(capturedResponse)).isEqualTo(body);
        assertThat(capturedRequest.getParent()).isEqualTo(capturedResponse.getParent());
        assertThat(capturedRequest.getParent().getFileName().toString()).isEqualTo("nomina-900042");
        assertThat(capturedRequest.getParent().getParent().getFileName().toString())
                .isEqualTo(metadata.path("timestamp").asText().substring(0, 10));
        String prefix = metadata.path("captureId").asText() + "-documento-9000421-" + family;
        assertThat(files()).extracting(path -> path.getFileName().toString())
                .allMatch(name -> name.startsWith(prefix)).hasSize(3);
        assertThat(metadata.path("family").asText()).isEqualTo(family);
        assertThat(metadata.path("numeroNomina").asLong()).isEqualTo(900042L);
        assertThat(metadata.path("idDocumento").asLong()).isEqualTo(9000421L);
        assertThat(metadata.path("httpStatus").asInt()).isEqualTo(status);
        assertThat(metadata.path("outcome").asText()).isEqualTo("HTTP_RESPONSE");
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({"false, local", "true, prod", "true, 'qa prod'", "true, ''"})
    void omitsCaptureWhenDisabledOrOutsideTestProfiles(boolean enabled, String profiles) throws Exception {
        server.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.CREATED)
                .body(ACCEPTED).contentType(MediaType.APPLICATION_JSON));

        var result = client(captureService(enabled, profiles.isEmpty() ? new String[0] : profiles.split(" ")))
                .postDocument(request("CMP"), CONTEXT);

        assertThat(result.successful()).isTrue();
        assertThat(root()).doesNotExist();
        server.verify();
    }

    @Test
    void keepsRequestAndMetadataWhenTransportTimesOut() throws Exception {
        server.expect(requestTo(ENDPOINT)).andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(() -> client(captureService(true, "qa")).postDocument(request("HNR")))
                .isInstanceOf(ProcurementClientException.class);

        assertThat(onlyFile("-request.json").getParent().getFileName().toString()).isEqualTo("general");
        assertThat(files()).hasSize(2);
        assertThat(metadata().path("httpStatus").isNull()).isTrue();
        assertThat(metadata().path("outcome").asText()).isEqualTo("NO_HTTP_RESPONSE");
        server.verify();
    }

    @Test
    void invalidDirectoryDoesNotChangeResultOrRepeatPost() throws Exception {
        Files.createFile(root());
        server.expect(requestTo(ENDPOINT)).andRespond(withStatus(HttpStatus.CREATED)
                .body(ACCEPTED).contentType(MediaType.APPLICATION_JSON));

        var result = client(captureService(true, "local")).postDocument(request("HNR"), CONTEXT);

        assertThat(result.successful()).isTrue();
        assertThat(Files.size(root())).isZero();
        server.verify();
    }

    @Test
    void concurrentAndRepeatedCapturesUseUniqueNamesAndSafePathComponents() throws IOException {
        var captureService = captureService(true, "local");
        IntStream.range(0, 8).parallel().forEach(index -> {
            var capture = captureService.captureRequest("../../outside", CONTEXT, "{}");
            captureService.captureResponse(capture, 201, ACCEPTED);
        });
        var repeat = captureService.captureRequest("../../outside", CONTEXT, "{}");
        captureService.captureResponse(repeat, 201, ACCEPTED);

        assertThat(files()).hasSize(27).doesNotHaveDuplicates()
                .allMatch(path -> path.getParent().getFileName().toString().equals("nomina-900042"))
                .allMatch(path -> path.getFileName().toString().contains("-documento-9000421-UNKNOWN-"));
    }

    private String responseBody(Integer code) {
        if (code == null) {
            return "<html>Respuesta inválida</html>\r\n";
        }
        return switch (code) {
            case 0 -> ACCEPTED;
            case -20 -> """
                    {"payload":null,"statusCode":-20,"message":null,"error":"El registro que intenta crear ya existe en la base de datos"}
                    """;
            default -> "{\"statusCode\":42,\"error\":\"Campo inválido\"}\r\n";
        };
    }

    private ProcurementDocumentRequest request(String family) throws IOException {
        String resource = "samples/procurement/" + ("CMP".equals(family)
                ? "ZSGRALES_Nom15961_v2.xml.cmp.json" : "hnr-885.json");
        try (var stream = new ClassPathResource(resource).getInputStream()) {
            var payload = json.readTree(stream);
            return json.treeToValue(payload.isArray() ? payload.get(0) : payload, ProcurementDocumentRequest.class);
        }
    }

    private ProcurementClient client(ProcurementPayloadCaptureService captureService) {
        var properties = new ProcurementClientProperties();
        properties.setEnabled(true);
        properties.setBaseUrl(URL);
        return new ProcurementClient(properties, json, builder.build(), captureService);
    }

    private ProcurementPayloadCaptureService captureService(boolean enabled, String... profiles) {
        var properties = new ProcurementDiagnosticsProperties();
        properties.setCaptureEnabled(enabled);
        properties.setCaptureDirectory(root().toString());
        var environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return new ProcurementPayloadCaptureService(properties, environment, json);
    }

    private Path root() {
        return temporaryDirectory.resolve("capture");
    }

    private List<Path> files() throws IOException {
        try (var paths = Files.walk(root())) {
            return paths.filter(Files::isRegularFile).toList();
        }
    }

    private Path onlyFile(String suffix) throws IOException {
        var matching = files().stream().filter(path -> path.getFileName().toString().endsWith(suffix)).toList();
        assertThat(matching).hasSize(1);
        return matching.get(0);
    }

    private JsonNode metadata() throws IOException {
        return json.readTree(Files.readString(onlyFile("-metadata.json")));
    }
}
