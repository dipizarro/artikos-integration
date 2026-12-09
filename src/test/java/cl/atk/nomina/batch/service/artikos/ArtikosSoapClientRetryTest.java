package cl.atk.nomina.batch.service.artikos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import cl.atk.nomina.batch.config.ArtikosProperties;
import cl.atk.nomina.batch.config.ArtikosDiagnosticsProperties;
import cl.atk.nomina.batch.config.ArtikosRetryProperties;
import cl.atk.nomina.batch.domain.ResultadoNomina;
import cl.atk.nomina.batch.domain.artikos.ArtikosOperationConfig;
import cl.atk.nomina.batch.domain.artikos.ArtikosOperationType;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileConfig;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.service.NominaResultXmlService;
import cl.atk.nomina.batch.shared.logging.LoggingContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ArtikosSoapClientRetryTest {

    private static final String NOMFACTRES =
            "<Message><MessageId><MsgCode>NOMFACTRES</MsgCode></MessageId><Respuesta/></Message>";
    @TempDir
    private Path temporaryDirectory;
    private final ObjectMapper json = new ObjectMapper();

    @AfterEach
    void clearLoggingContext() {
        LoggingContext.clearAll();
    }

    @Test
    void retriesTechnicalHttp5xxAndReturnsSuccessfulBody() throws IOException {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(once(), requestTo("https://artikos.test/nominas"))
                .andRespond(withServerError());
        server.expect(once(), requestTo("https://artikos.test/nominas"))
                .andRespond(withSuccess(successSoap(), MediaType.TEXT_XML));
        ArtikosSoapClient client = client(builder.build(), retryProperties(true, 2), captureService(true, "qa"));

        String response = client.fetchNominaRawXml(ArtikosProfileType.VIDA);

        assertThat(response).contains("<MsgStatus>0</MsgStatus>");
        assertThat(metadata().path("attemptHistory").get(0).path("httpStatus").asInt()).isEqualTo(500);
        assertThat(metadata().path("attemptHistory").get(1).path("httpStatus").asInt()).isEqualTo(200);
        assertThat(Files.readString(file("-soap-response-2.xml"))).isEqualTo(successSoap());
        server.verify();
    }

    @Test
    void doesNotRetryFunctionalSoapErrorWithHttp200() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(once(), requestTo("https://artikos.test/nominas"))
                .andRespond(withSuccess(functionalErrorSoap(), MediaType.TEXT_XML));
        ArtikosSoapClient client = client(builder.build(), retryProperties(true, 3));

        String response = client.fetchNominaRawXml(ArtikosProfileType.VIDA);

        assertThat(response).contains("<MsgStatus>1</MsgStatus>");
        server.verify();
    }

    @Test
    void logsNomfactresPayloadSentToArtikos() {
        LoggerContext loggerContext = (LoggerContext) LogManager.getContext(false);
        Configuration configuration = loggerContext.getConfiguration();
        LoggerConfig loggerConfig = configuration.getLoggerConfig(ArtikosSoapClient.class.getName());
        Level originalLevel = loggerConfig.getLevel();
        MemoryAppender appender = new MemoryAppender("nomfactres-payload-appender");
        appender.start();
        configuration.addAppender(appender);
        loggerConfig.setLevel(Level.INFO);
        loggerConfig.addAppender(appender, Level.INFO, null);
        loggerContext.updateLoggers();
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(once(), requestTo("https://artikos.test/connector"))
                .andRespond(withSuccess(successSoap(), MediaType.TEXT_XML));
        ArtikosSoapClient client = client(builder.build(), retryProperties(false, 1));
        String nomfactresXml = "<Message><MessageId><MsgCode>NOMFACTRES</MsgCode></MessageId>"
                + "<Respuesta><Cabecera><NumeroNomina>15960</NumeroNomina></Cabecera></Respuesta></Message>";

        try {
            client.sendNominaResultRawXml(
                    ArtikosProfileType.VIDA,
                    new ResultadoNomina(
                            7L,
                            15960L,
                            1,
                            1,
                            0,
                            0,
                            0,
                            List.of(),
                            nomfactresXml,
                            "OK",
                            null,
                            null));

            assertThat(appender.messages())
                    .anySatisfy(message -> assertThat(message)
                            .contains("Artikos NOMFACTRES payload sent profile=VIDA numeroNomina=15960 xml=")
                            .contains(nomfactresXml)
                            .doesNotContain("TOKEN</atk:Token>"));
            server.verify();
        } finally {
            loggerConfig.removeAppender(appender.getName());
            loggerConfig.setLevel(originalLevel);
            loggerContext.updateLoggers();
            appender.stop();
        }
    }

    @Test
    void capturesMaskedSoapAndCorrelatesResponsesAcrossRetries() throws Exception {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        String response = "<Message xmlns:x=\"urn:test\"><MsgStatus>0</MsgStatus>"
                + "<x:Token kind=\"echo\">otro-secreto</x:Token><Echo>TOKEN</Echo></Message>";
        server.expect(once(), requestTo("https://artikos.test/connector"))
                .andRespond(withServerError().body("<Error>Temporal</Error>").contentType(MediaType.TEXT_XML));
        server.expect(once(), requestTo("https://artikos.test/connector"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("<atk:Token>TOKEN</atk:Token>")))
                .andRespond(withSuccess(response, MediaType.TEXT_XML));
        var client = client(builder.build(), retryProperties(true, 2), captureService(true, "qa"));

        assertThat(client.sendNominaResultRawXml(ArtikosProfileType.VIDA, result())).isEqualTo(response);

        assertThat(Files.readString(file("-nomfactres.xml"))).isEqualTo(NOMFACTRES);
        assertThat(Files.readString(file("-soap-request.xml")))
                .contains("<atk:Token>****</atk:Token>", "&lt;MsgCode&gt;NOMFACTRES&lt;/MsgCode&gt;");
        assertThat(Files.readString(file("-soap-response-1.xml"))).isEqualTo("<Error>Temporal</Error>");
        assertThat(Files.readString(file("-soap-response-2.xml")))
                .isEqualTo(response.replace("otro-secreto", "****").replace("TOKEN", "****"));
        var metadata = json.readTree(Files.readString(file("-metadata.json")));
        assertThat(metadata.path("outcome").asText()).isEqualTo("HTTP_RESPONSE");
        assertThat(metadata.path("httpStatus").asInt()).isEqualTo(200);
        assertThat(metadata.path("attempts").asInt()).isEqualTo(2);
        assertThat(metadata.path("resultStatus").asText()).isEqualTo("NOK");
        assertThat(metadata.path("jobExecutionId").asLong()).isEqualTo(7L);
        assertThat(metadata.path("numeroNomina").asLong()).isEqualTo(15960L);
        var files = captureFiles();
        assertThat(files).hasSize(5);
        for (Path path : files) {
            assertThat(path.getFileName().toString()).startsWith("job-7-NOMFACTRES-" + metadata.path("captureId").asText());
            assertThat(path.getParent().getFileName().toString()).isEqualTo("nomina-15960");
            assertThat(Files.readString(path)).doesNotContain("TOKEN", "otro-secreto");
        }
        server.verify();
    }

    @Test
    void capturesTransportFailureWithoutInventingSoapResponse() throws Exception {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(once(), requestTo("https://artikos.test/connector"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));
        var client = client(builder.build(), retryProperties(false, 1), captureService(true, "local"));

        assertThatThrownBy(() -> client.sendNominaResultRawXml(ArtikosProfileType.VIDA, result()))
                .isInstanceOf(ArtikosSoapClientException.class);

        assertThat(captureFiles()).hasSize(3).noneMatch(path -> path.toString().contains("-soap-response-"));
        assertThat(Files.readString(file("-soap-request.xml"))).doesNotContain("TOKEN");
        var metadata = json.readTree(Files.readString(file("-metadata.json")));
        assertThat(metadata.path("outcome").asText()).isEqualTo("NO_HTTP_RESPONSE");
        assertThat(metadata.path("httpStatus").isNull()).isTrue();
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({"false, local", "true, prod", "true, 'qa prod'"})
    void leavesCaptureDisabledOutsideAuthorizedConfiguration(boolean enabled, String profiles) {
        var capture = captureService(enabled, profiles.split(" "));
        var stored = capture.captureGenerated(ArtikosProfileType.VIDA, result(), NOMFACTRES,
                ArtikosPayloadCaptureService.Outcome.LOCAL_ONLY);
        assertThat(stored).isNull();
        assertThat(temporaryDirectory.resolve("capture")).doesNotExist();
    }

    @Test
    void proceedsWithOnePostWhenCaptureDirectoryIsInvalid() throws IOException {
        Files.createFile(temporaryDirectory.resolve("capture"));
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(once(), requestTo("https://artikos.test/connector"))
                .andRespond(withSuccess(successSoap(), MediaType.TEXT_XML));

        var client = client(builder.build(), retryProperties(true, 2), captureService(true, "local"));
        assertThat(client.sendNominaResultRawXml(ArtikosProfileType.VIDA, result())).isEqualTo(successSoap());
        server.verify();
    }

    @Test
    void repeatedDryRunsHaveSeparateLocalCaptures() throws IOException {
        var capture = captureService(true, "local");
        for (int repeat = 0; repeat < 2; repeat++) {
            capture.captureGenerated(ArtikosProfileType.VIDA, result(), NOMFACTRES,
                    ArtikosPayloadCaptureService.Outcome.DRY_RUN);
        }
        var files = captureFiles();
        assertThat(files).hasSize(4).noneMatch(path -> path.toString().contains("-soap-"));
        var metadata = files.stream().filter(path -> path.toString().endsWith("-metadata.json")).toList();
        assertThat(metadata).hasSize(2);
        var first = json.readTree(Files.readString(metadata.get(0)));
        var second = json.readTree(Files.readString(metadata.get(1)));
        assertThat(first.path("captureId")).isNotEqualTo(second.path("captureId"));
        assertThat(first.path("outcome").asText()).isEqualTo("DRY_RUN");
        assertThat(second.path("outcome").asText()).isEqualTo("DRY_RUN");
    }

    @ParameterizedTest
    @CsvSource({"200, SUCCESS", "200, EMPTY_QUEUE", "200, REJECTED", "200, MALFORMED", "400, REJECTED"})
    void capturesFetchExchangeWithoutInterpretingItsBody(int status, String scenario) throws IOException {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        String response = switch (scenario) {
            case "EMPTY_QUEUE" -> "<Message><MessageId><MsgStatus>1</MsgStatus></MessageId>"
                    + "<MessageOut><LogMessage><MessageText>No hay nominas para procesar</MessageText>"
                    + "</LogMessage></MessageOut></Message>";
            case "REJECTED" -> functionalErrorSoap();
            case "MALFORMED" -> "{\"password\":\"json-secret\", <bad";
            default -> successSoap();
        };
        server.expect(once(), requestTo("https://artikos.test/nominas"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("<token>TOKEN</token>")))
                .andRespond(withStatus(HttpStatus.valueOf(status)).body(response).contentType(MediaType.TEXT_XML));
        var client = client(builder.build(), retryProperties(true, 2), captureService(true, "qa"));
        LoggingContext.putJobExecutionId(7L);
        LoggingContext.putNumeroNomina(15999L);

        if (status == 400) {
            assertThatThrownBy(() -> client.fetchNominaRawXml(ArtikosProfileType.VIDA))
                    .isInstanceOf(ArtikosSoapClientException.class).hasMessageContaining("HTTP 400");
        } else {
            assertThat(client.fetchNominaRawXml(ArtikosProfileType.VIDA)).isEqualTo(response);
        }

        assertThat(file("-soap-request.xml").getParent().getFileName().toString()).isEqualTo("general");
        assertThat(Files.readString(file("-soap-request.xml"))).contains("<token>****</token>").doesNotContain("TOKEN");
        assertThat(Files.readString(file("-soap-response-1.xml"))).isEqualTo(response.replace("json-secret", "****"));
        var metadata = metadata();
        assertThat(metadata.path("operation").asText()).isEqualTo("NOMFACTERP");
        assertThat(metadata.path("numeroNomina").isNull()).isTrue();
        assertThat(metadata.path("jobExecutionId").asLong()).isEqualTo(7L);
        assertThat(metadata.has("totalDocuments")).isFalse();
        assertThat(metadata.path("attempts").asInt()).isEqualTo(1);
        assertThat(metadata.path("httpStatus").asInt()).isEqualTo(status);
        assertThat(metadata.path("outcome").asText()).isEqualTo(status == 400 ? "HTTP_ERROR" : "HTTP_RESPONSE");
        server.verify();
    }

    @Test
    void redactsDocumentLinksAndCredentialsWithoutChangingWireBodies() throws IOException {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var properties = properties();
        properties.requireOperationConfig(ArtikosProfileType.VIDA,
                ArtikosOperationType.CONSUMO_NOMINA).setToken("configured&<secret");
        String response = """
                <Envelope xmlns="http://schemas.xmlsoap.org/soap/envelope/" xmlns:x="urn:test">
                  <URL_Documento>https://example.invalid/opaque-document-secret</URL_Documento>
                  <x:Auth password="attribute-secret"><x:Token>foreign-secret</x:Token></x:Auth>
                  <Text>Authorization: Bearer bearer-secret</Text>
                  <Echo>configured&amp;amp;&amp;lt;secret</Echo>
                  <Payload>&lt;URL_Documento&gt;https://example.invalid/document?token=escaped-link-secret&amp;amp;id=3&lt;/URL_Documento&gt;</Payload>
                  <Link>https://example.invalid/view?id=3&amp;signature=signed-link-secret</Link>
                  <Nested>&amp;lt;Password&amp;gt;nested-secret&amp;lt;/Password&amp;gt;</Nested>
                  <DocFolio>42</DocFolio>
                </Envelope>
                """;
        var sentBody = new AtomicReference<String>();
        server.expect(once(), requestTo("https://artikos.test/nominas")).andExpect(request -> {
            var mockRequest = (MockClientHttpRequest) request;
            sentBody.set(mockRequest.getBodyAsString(StandardCharsets.UTF_8));
        }).andRespond(withSuccess(response, MediaType.TEXT_XML));
        var client = client(properties, builder.build(), retryProperties(false, 1), captureService(true, "local"));

        assertThat(client.fetchNominaRawXml(ArtikosProfileType.VIDA)).isEqualTo(response);
        assertThat(sentBody.get()).contains("<token>configured&amp;&lt;secret</token>");
        assertThat(Files.readString(file("-soap-request.xml"))).isEqualTo(
                sentBody.get().replace("configured&amp;&lt;secret", "****"));
        for (Path path : captureFiles()) {
            assertThat(Files.readString(path)).doesNotContain("opaque-document-secret", "attribute-secret",
                    "foreign-secret", "bearer-secret", "configured", "escaped-link-secret", "signed-link-secret",
                    "nested-secret");
        }
        assertThat(Files.readString(file("-soap-response-1.xml")))
                .contains("<DocFolio>42</DocFolio>", "&lt;URL_Documento&gt;****&lt;/URL_Documento&gt;");
        server.verify();
    }

    @Test
    void recordsHttp500ThenTimeoutAsSeparateFetchAttempts() throws IOException {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(once(), requestTo("https://artikos.test/nominas"))
                .andRespond(withServerError().body("<Error>Temporal</Error>"));
        server.expect(once(), requestTo("https://artikos.test/nominas"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));
        var client = client(builder.build(), retryProperties(true, 2), captureService(true, "qa"));

        assertThatThrownBy(() -> client.fetchNominaRawXml(ArtikosProfileType.VIDA))
                .isInstanceOf(ArtikosSoapClientException.class);

        assertThat(captureFiles()).hasSize(3);
        assertThat(Files.readString(file("-soap-response-1.xml"))).contains("Temporal");
        assertThat(metadata().path("outcome").asText()).isEqualTo("NO_HTTP_RESPONSE");
        assertThat(metadata().path("httpStatus").isNull()).isTrue();
        assertThat(metadata().path("attempts").asInt()).isEqualTo(2);
        var history = metadata().path("attemptHistory");
        assertThat(history.get(0).path("httpStatus").asInt()).isEqualTo(500);
        assertThat(history.get(0).path("outcome").asText()).isEqualTo("HTTP_ERROR");
        assertThat(history.get(1).path("outcome").asText()).isEqualTo("NO_HTTP_RESPONSE");
        server.verify();
    }

    @Test
    void recordsFetchResponseReadErrorWithHttpStatusAndWithoutBodyArtifact() throws IOException {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(once(), requestTo("https://artikos.test/nominas"))
                .andRespond(request -> new MockClientHttpResponse(new byte[0], HttpStatus.OK) {
                    @Override
                    public InputStream getBody() {
                        return new InputStream() {
                            @Override
                            public int read() throws IOException {
                                throw new IOException("Failed reading body");
                            }
                        };
                    }
                });
        var client = client(builder.build(), retryProperties(false, 1), captureService(true, "local"));

        assertThatThrownBy(() -> client.fetchNominaRawXml(ArtikosProfileType.VIDA))
                .isInstanceOf(ArtikosSoapClientException.class);

        assertThat(captureFiles()).hasSize(2);
        assertThat(metadata().path("outcome").asText()).isEqualTo("RESPONSE_READ_ERROR");
        assertThat(metadata().path("httpStatus").asInt()).isEqualTo(200);
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({"200, true, 0", "200, false, 1", "400, false, 0"})
    void capturesConfirmationPreservingPayrollAndConfirmationState(int status, boolean accepted, int state)
            throws IOException {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        String response = (accepted ? successSoap() : functionalErrorSoap()).replace("</Message>",
                "<token>ECHO_SECRET</token></Message>");
        String payroll = "&lt;NumeroNomina&gt;15960&lt;/NumeroNomina&gt;";
        String confirmationState = "&lt;EstadoRespuesta&gt;" + state + "&lt;/EstadoRespuesta&gt;";
        server.expect(once(), requestTo("https://artikos.test/connector"))
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString(payroll),
                        org.hamcrest.Matchers.containsString(confirmationState),
                        org.hamcrest.Matchers.containsString("<atk:Token>TOKEN</atk:Token>"))))
                .andRespond(withStatus(HttpStatus.valueOf(status)).body(response).contentType(MediaType.TEXT_XML));
        var client = client(builder.build(), retryProperties(true, 2), captureService(true, "local"));

        if (status == 400) {
            assertThatThrownBy(() -> client.confirmNominaRawXml(ArtikosProfileType.VIDA, 15960L, state))
                    .isInstanceOf(ArtikosSoapClientException.class).hasMessageContaining("HTTP 400");
        } else {
            assertThat(client.confirmNominaRawXml(ArtikosProfileType.VIDA, 15960L, state)).isEqualTo(response);
        }

        assertThat(Files.readString(file("-soap-request.xml"))).contains(payroll, confirmationState, "<atk:Token>****</atk:Token>")
                .doesNotContain("TOKEN");
        assertThat(Files.readString(file("-soap-response-1.xml"))).isEqualTo(response.replace("ECHO_SECRET", "****"));
        assertThat(file("-soap-request.xml").getParent().getFileName().toString()).isEqualTo("nomina-15960");
        assertThat(metadata().path("operation").asText()).isEqualTo("NOMFACTCONFIR");
        assertThat(metadata().path("numeroNomina").asLong()).isEqualTo(15960L);
        assertThat(metadata().path("httpStatus").asInt()).isEqualTo(status);
        assertThat(metadata().has("totalDocuments")).isFalse();
        assertThat(captureFiles()).hasSize(3);
        server.verify();
    }

    private JsonNode metadata() throws IOException {
        return json.readTree(Files.readString(file("-metadata.json")));
    }

    private ArtikosPayloadCaptureService captureService(boolean enabled, String... profiles) {
        var properties = new ArtikosDiagnosticsProperties();
        properties.setCaptureEnabled(enabled);
        properties.setCaptureDirectory(temporaryDirectory.resolve("capture").toString());
        var environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return new ArtikosPayloadCaptureService(properties, environment, json);
    }

    private List<Path> captureFiles() throws IOException {
        try (var paths = Files.walk(temporaryDirectory.resolve("capture"))) {
            return paths.filter(Files::isRegularFile).toList();
        }
    }

    private Path file(String suffix) throws IOException {
        var matching = captureFiles().stream().filter(path -> path.getFileName().toString().endsWith(suffix)).toList();
        assertThat(matching).hasSize(1);
        return matching.get(0);
    }

    private ResultadoNomina result() {
        return new ResultadoNomina(7L, 15960L, 2, 1, 1, 0, 0, List.of(), NOMFACTRES, "NOK", null, null);
    }

    private ArtikosSoapClient client(RestClient restClient, ArtikosRetryProperties retryProperties) {
        return client(restClient, retryProperties, mock(ArtikosPayloadCaptureService.class));
    }

    private ArtikosSoapClient client(RestClient restClient, ArtikosRetryProperties retryProperties,
            ArtikosPayloadCaptureService captureService) {
        return client(properties(), restClient, retryProperties, captureService);
    }

    private ArtikosSoapClient client(ArtikosProperties properties, RestClient restClient,
            ArtikosRetryProperties retryProperties, ArtikosPayloadCaptureService captureService) {
        return new ArtikosSoapClient(
                properties,
                new ArtikosNominaSoapRequestBuilder(),
                new ArtikosConfirmacionSoapRequestBuilder(),
                new ArtikosResultadoSoapRequestBuilder(),
                new NominaResultXmlService(),
                retryProperties,
                captureService,
                restClient);
    }

    private ArtikosRetryProperties retryProperties(boolean enabled, int maxAttempts) {
        ArtikosRetryProperties properties = new ArtikosRetryProperties();
        properties.setEnabled(enabled);
        properties.setMaxAttempts(maxAttempts);
        properties.setBackoffMs(0);
        return properties;
    }

    private ArtikosProperties properties() {
        ArtikosProperties properties = new ArtikosProperties();
        ArtikosProperties.Endpoints endpoints = new ArtikosProperties.Endpoints();
        endpoints.setNominaUrl("https://artikos.test/nominas");
        endpoints.setConnectorUrl("https://artikos.test/connector");
        properties.setEndpoints(endpoints);
        properties.setNominaSoapAction("\"AtkWs_DocExtractor/EjecutaTrx\"");
        properties.setConnectorSoapAction("\"AtkWs_DocConnectorB2B/EjecutaTrx\"");
        properties.setProfiles(Map.of(
                ArtikosProfileType.VIDA, profileConfig(),
                ArtikosProfileType.GENERALES, profileConfig()));
        return properties;
    }

    private ArtikosProfileConfig profileConfig() {
        ArtikosProfileConfig profileConfig = new ArtikosProfileConfig();
        profileConfig.setConsumoNomina(operationConfig("NOMFACTERP"));
        profileConfig.setRespuestaNomina(operationConfig("NOMFACTCONFIR"));
        profileConfig.setResultadoNomina(operationConfig("NOMFACTRES"));
        return profileConfig;
    }

    private ArtikosOperationConfig operationConfig(String msgCode) {
        ArtikosOperationConfig operationConfig = new ArtikosOperationConfig();
        operationConfig.setToken("TOKEN");
        operationConfig.setMsgCode(msgCode);
        operationConfig.setMsgFromAddress("ZSVIDA");
        operationConfig.setMsgCodFromAddress("96819630-8");
        operationConfig.setMsgToAddress("ARTIKOS");
        operationConfig.setMsgCodSis("SAF");
        operationConfig.setMsgCodExterno("EXT");
        return operationConfig;
    }

    private String successSoap() {
        return "<Message><MessageId><MsgStatus>0</MsgStatus></MessageId></Message>";
    }

    private String functionalErrorSoap() {
        return "<Message><MessageId><MsgStatus>1</MsgStatus></MessageId>"
                + "<MessageOut><LogMessage><MessageText>Error funcional</MessageText></LogMessage></MessageOut>"
                + "</Message>";
    }

    private static final class MemoryAppender extends AbstractAppender {

        private final List<String> messages = new ArrayList<>();

        private MemoryAppender(String name) {
            super(name, null, PatternLayout.createDefaultLayout(), false, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(LogEvent event) {
            messages.add(event.getMessage().getFormattedMessage());
        }

        private List<String> messages() {
            return List.copyOf(messages);
        }
    }
}
