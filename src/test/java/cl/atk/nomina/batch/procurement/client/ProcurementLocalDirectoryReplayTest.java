package cl.atk.nomina.batch.procurement.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import cl.atk.nomina.batch.domain.ControlNominaEntity;
import cl.atk.nomina.batch.domain.ControlNominaStatus;
import cl.atk.nomina.batch.domain.artikos.ArtikosOperationConfig;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.procurement.config.ProcurementClientProperties;
import cl.atk.nomina.batch.procurement.diagnostics.ProcurementPayloadCaptureService;
import cl.atk.nomina.batch.procurement.lookup.ProcurementItemLookupResult;
import cl.atk.nomina.batch.procurement.lookup.ProcurementMappingLookupService;
import cl.atk.nomina.batch.service.BatchResultStore;
import cl.atk.nomina.batch.service.ControlNominaService;
import cl.atk.nomina.batch.service.artikos.ArtikosSoapClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.support.TaskExecutorJobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

@SpringBootTest(properties = {
        "spring.profiles.active=local",
        "app.datasource.url=jdbc:h2:mem:atk_directory_app;MODE=Oracle;DB_CLOSE_DELAY=-1",
        "batch.datasource.url=jdbc:h2:mem:atk_directory_batch;MODE=Oracle;DB_CLOSE_DELAY=-1",
        "artikos.source.mode=local-xml",
        "artikos.source.local-xml-path=",
        "artikos.source.local-xml-pattern=*.xml",
        "artikos.confirm.enabled=false",
        "artikos.result.enabled=false",
        "artikos.diagnostics.capture-enabled=true",
        "procurement.integration.enabled=true",
        "procurement.client.enabled=true",
        "procurement.client.base-url=https://procurement.test",
        "procurement.diagnostics.capture-enabled=true"
})
class ProcurementLocalDirectoryReplayTest {

    private static final String ENDPOINT = "https://procurement.test/api/v1/document";
    @TempDir
    static Path temporaryDirectory;

    @DynamicPropertySource
    static void directories(DynamicPropertyRegistry registry) {
        registry.add("artikos.source.local-xml-directory", () -> temporaryDirectory.resolve("input").toUri().toString());
        registry.add("artikos.diagnostics.capture-directory", () -> temporaryDirectory.resolve("artikos").toString());
        registry.add("procurement.diagnostics.capture-directory", () -> temporaryDirectory.resolve("procurement").toString());
    }

    @Autowired
    private Job nominaDocumentosContablesJob;
    @Autowired
    private JobRepository jobRepository;
    @Autowired
    private JobExplorer jobExplorer;
    @Autowired
    private ControlNominaService controlNominaService;
    @Autowired
    private BatchResultStore batchResultStore;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private MockTransport transport;
    @MockBean
    private ProcurementMappingLookupService lookup;
    @MockBean
    private ArtikosSoapClient soapClient;

    @Test
    void replaysCmpAndHnrSequentiallyWithIndependentEvidenceAndIdempotentRerun() throws Exception {
        Path input = Files.createDirectories(temporaryDirectory.resolve("input"));
        String hnr = new ClassPathResource("samples/hnr-synthetic-v2.xml").getContentAsString(StandardCharsets.UTF_8);
        String cmp = hnr.replace("<Tipo_Documento>885", "<Tipo_Documento>33")
                .replace("<Tipo_Documento>886", "<Tipo_Documento>33")
                .replace("<Tipo_ERP />", "<Tipo_ERP>FEC</Tipo_ERP>");
        Files.writeString(input.resolve("03-hnr.xml"), hnr);
        Files.writeString(input.resolve("02-cmp.xml"), cmp.replace("900042", "900041"));
        Files.writeString(input.resolve("01-cmp.xml"), cmp.replace("900042", "900040"));

        when(lookup.resolveItemForDistribution(eq("001"), anyString(), anyLong(), anyString()))
                .thenAnswer(invocation -> new ProcurementItemLookupResult(
                        "ITEM_TEST", "UN", "2", "1", invocation.getArgument(1), 2026,
                        invocation.getArgument(3), "CLP", invocation.getArgument(2)));
        when(lookup.resolveHnrRetentionRate()).thenReturn(new BigDecimal("15.25"));
        var config = new ArtikosOperationConfig();
        config.setMsgCode("NOMFACTRES");
        when(soapClient.resultadoNominaConfig(ArtikosProfileType.VIDA)).thenReturn(config);

        expectPosts("CMP", 4);
        expectPosts("HNR", 2);
        var first = run(10, 1L);
        assertCompleted(first, 3);
        transport.server().verify();
        var numbers = List.of(900040L, 900041L, 900042L);
        assertControlsAndResults(first.getId(), numbers);
        assertArtikosEvidence(first.getId(), numbers);
        assertProcurementEvidence(first.getId(), numbers);

        transport.server().reset();
        var second = run(2, 2L);
        assertCompleted(second, 2);
        transport.server().verify();
        assertControlsAndResults(second.getId(), numbers.subList(0, 2));
        assertArtikosEvidence(second.getId(), numbers.subList(0, 2));
        assertThat(metadata("procurement")).hasSize(6).allSatisfy(meta ->
                assertThat(meta.path("jobExecutionId").asLong()).isEqualTo(first.getId()));
        assertThat(controlNominaService.findByJobExecutionId(first.getId())).hasSize(3);
        verify(soapClient, never()).fetchNominaRawXml(any());
        verify(soapClient, never()).confirmNominaRawXml(any(), any(), any());
        verify(soapClient, never()).sendNominaResultRawXml(any(), any());
    }

    private JobExecution run(long limit, long runId) throws Exception {
        var launcher = new TaskExecutorJobLauncher();
        launcher.setJobRepository(jobRepository);
        launcher.afterPropertiesSet();
        return launcher.run(nominaDocumentosContablesJob, new JobParametersBuilder()
                .addString("profile", "VIDA").addString("dryRun", "false")
                .addLong("maxNominas", limit).addLong("run.id", runId).toJobParameters());
    }

    private void expectPosts(String family, int count) {
        transport.server().expect(ExpectedCount.times(count), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST)).andExpect(jsonPath("$.COD_TIP_DOCUMT").value(family))
                .andRespond(withSuccess("{\"statusCode\":0,\"message\":\"OK\"}", MediaType.APPLICATION_JSON));
    }

    private void assertCompleted(JobExecution execution, long count) {
        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        var persisted = jobExplorer.getJobExecution(execution.getId());
        assertThat(persisted.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(persisted.getStepExecutions()).singleElement().satisfies(step -> {
            assertThat(step.getReadCount()).isEqualTo(count);
            assertThat(step.getWriteCount()).isEqualTo(count);
            assertThat(step.getRollbackCount()).isZero();
        });
    }

    private void assertControlsAndResults(Long executionId, List<Long> numbers) {
        assertThat(controlNominaService.findByJobExecutionId(executionId))
                .extracting(ControlNominaEntity::getNumeroNomina).containsExactlyInAnyOrderElementsOf(numbers);
        for (Long number : numbers) {
            var control = controlNominaService.findByJobExecutionIdAndNumeroNomina(executionId, number).orElseThrow();
            assertThat(control.getStatus()).isEqualTo(ControlNominaStatus.OK);
            assertThat(control.getTotalOk()).isEqualTo(2);
            var result = batchResultStore.getNominaResult(executionId, number).orElseThrow();
            assertThat(result.nomfactresXml()).contains("<NumeroNomina>" + number + "</NumeroNomina>",
                    "<CantidadOK>2</CantidadOK>");
        }
    }

    private void assertArtikosEvidence(Long executionId, List<Long> numbers) throws IOException {
        var entries = metadata("artikos").stream()
                .filter(meta -> meta.path("jobExecutionId").asLong() == executionId)
                .toList();
        assertThat(entries).extracting(meta -> meta.path("numeroNomina").asLong())
                .containsExactlyInAnyOrderElementsOf(numbers);
        assertThat(entries).allSatisfy(meta -> assertThat(meta.path("outcome").asText()).isEqualTo("LOCAL_ONLY"));
        for (Long number : numbers) {
            var result = batchResultStore.getNominaResult(executionId, number).orElseThrow();
            try (var files = Files.walk(temporaryDirectory.resolve("artikos"))) {
                var xmlFiles = files.filter(path -> path.getFileName().toString().endsWith("-nomfactres.xml"))
                        .filter(path -> path.getFileName().toString().startsWith("job-" + executionId + "-"))
                        .filter(path -> path.getParent().getFileName().toString().equals("nomina-" + number)).toList();
                assertThat(xmlFiles).hasSize(1);
                assertThat(Files.readString(xmlFiles.get(0))).isEqualTo(result.nomfactresXml());
            }
        }
        try (var files = Files.walk(temporaryDirectory.resolve("artikos"))) {
            assertThat(files.noneMatch(path -> path.getFileName().toString().contains("-soap-"))).isTrue();
        }
    }

    private void assertProcurementEvidence(Long executionId, List<Long> numbers) throws IOException {
        var entries = metadata("procurement");
        assertThat(entries).hasSize(numbers.size() * 2).allSatisfy(meta -> {
            assertThat(meta.path("jobExecutionId").asLong()).isEqualTo(executionId);
            assertThat(meta.path("outcome").asText()).isEqualTo("HTTP_RESPONSE");
            assertThat(meta.path("httpStatus").asInt()).isEqualTo(200);
        });
        for (Long number : numbers) {
            assertThat(entries.stream().filter(meta -> meta.path("numeroNomina").asLong() == number)).hasSize(2);
            try (var files = Files.walk(temporaryDirectory.resolve("procurement"))) {
                var captures = files.filter(Files::isRegularFile)
                        .filter(path -> path.getParent().getFileName().toString().equals("nomina-" + number)).toList();
                assertThat(captures).hasSize(6);
                assertThat(captures.stream().filter(path -> path.toString().endsWith("-request.json"))).hasSize(2);
                assertThat(captures.stream().filter(path -> path.toString().endsWith("-response.json"))).hasSize(2);
            }
        }
    }

    private List<JsonNode> metadata(String area) throws IOException {
        try (var files = Files.walk(temporaryDirectory.resolve(area))) {
            var paths = files.filter(path -> path.getFileName().toString().endsWith("-metadata.json")).toList();
            var entries = new ArrayList<JsonNode>();
            for (Path path : paths) {
                entries.add(json.readTree(Files.readString(path)));
            }
            return entries;
        }
    }

    record MockTransport(RestClient client, MockRestServiceServer server) {
    }

    @TestConfiguration
    static class MockTransportConfiguration {
        @Bean
        MockTransport mockTransport() {
            var builder = RestClient.builder();
            var server = MockRestServiceServer.bindTo(builder).build();
            return new MockTransport(builder.build(), server);
        }

        @Bean
        @Primary
        ProcurementClient replayProcurementClient(ProcurementClientProperties properties, ObjectMapper json,
                MockTransport transport, ProcurementPayloadCaptureService captureService) {
            return new ProcurementClient(properties, json, transport.client(), captureService);
        }
    }
}
