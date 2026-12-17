package cl.atk.nomina.batch.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cl.atk.nomina.batch.api.dto.ProcurementDocumentDiagnosticRequest;
import cl.atk.nomina.batch.procurement.HnrQaTestSetup;
import cl.atk.nomina.batch.procurement.client.ProcurementClient;
import cl.atk.nomina.batch.procurement.config.ProcurementDiagnosticsProperties;
import cl.atk.nomina.batch.procurement.diagnostics.ProcurementCaptureContext;
import cl.atk.nomina.batch.procurement.diagnostics.ProcurementPayloadCaptureService;
import cl.atk.nomina.batch.procurement.dto.ProcurementDocumentPostResult;
import cl.atk.nomina.batch.procurement.dto.ProcurementDocumentRequest;
import cl.atk.nomina.batch.procurement.lookup.ProcurementItemLookupResult;
import cl.atk.nomina.batch.service.NominaXmlParserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ProcurementDiagnosticRoutesTest {

    private static final String BASE_PATH = "/api/v1/dev/procurement/documents";
    @TempDir
    private Path captures;
    private final HnrQaTestSetup setup = new HnrQaTestSetup();
    private final ProcurementClient client = mock(ProcurementClient.class);
    private final ObjectMapper json = new ObjectMapper();
    private final MockMvc mvc = mvc(setup.parser());

    @Test
    void previewsCmpUsingExistingMapperOutsideHnrTestEnvironment() throws Exception {
        var cmpParser = new NominaXmlParserService(new ClassPathResource("samples/ZSGRALES_Cod_Cta_Pago_Proveedor.xml"));
        when(setup.lookup.resolveItemForDistribution(eq("002"), eq("CM"), anyLong(), eq("IVA")))
                .thenReturn(new ProcurementItemLookupResult("ITEM_CMP", "UN", "2", "1", "CM", 2026, "IVA", "CLP", 1L));

        request(mvc(cmpParser), "/preview", "GENERALES", null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.COD_TIP_DOCUMT").value("CMP"))
                .andExpect(jsonPath("$.CMP.CMP_DOCUMT.COD_CUENTA").value("2154424000"));
        verifyNoInteractions(client);
    }

    @ParameterizedTest
    @CsvSource({"local, 0, 9001, 8000, 0", "qa, 1, 9002, 294985, 44985"})
    void previewsHnrWithoutSending(String springProfile, int index, int folio, int total, int retention) throws Exception {
        setup.configureLocalReplay();
        setup.environment.setActiveProfiles(springProfile);
        setup.stubHnrLookup();

        var properties = new ProcurementDiagnosticsProperties();
        properties.setCaptureEnabled(true);
        properties.setCaptureDirectory(captures.toString());
        var captureService = new ProcurementPayloadCaptureService(properties, setup.environment, json);
        var previewMvc = MockMvcBuilders.standaloneSetup(
                new ProcurementDiagnosticController(setup.parser(), setup.mapper(), client, captureService)).build();
        var response = request(previewMvc, "/preview", "VIDA", index, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.COD_TIP_DOCUMT").value("HNR"))
                .andExpect(jsonPath("$.HNR.HNR_DOCUMT.NUM_DOCHON").value(folio))
                .andExpect(jsonPath("$.HNR.HNR_DOCUMT.MTO_NETO_HNR").value(total))
                .andExpect(jsonPath("$.HNR.HNR_DOCUMT.MTO_RETN_HNR").value(retention))
                .andExpect(jsonPath("$.HNR.HNR_DOCUMT_DET.length()").value(1))
                .andExpect(jsonPath("$.HNR.HNR_DOCUMT_DET[0].MTO_RETN_ITEM").value(retention))
                .andReturn().getResponse();
        try (var paths = Files.walk(captures)) {
            var files = paths.filter(Files::isRegularFile).toList();
            assertThat(files).hasSize(2);
            var preview = files.stream().filter(path -> path.toString().endsWith("-preview.json"))
                    .findFirst().orElseThrow();
            assertThat(Files.readString(preview)).isEqualTo(response.getContentAsString());
            var metadata = files.stream().filter(path -> path.toString().endsWith("-metadata.json"))
                    .findFirst().orElseThrow();
            assertThat(json.readTree(Files.readString(metadata)).path("outcome").asText()).isEqualTo("PREVIEW");
        }
        verify(setup.lookup).resolveItemForDistribution("001", "HO", 6123004000L, index == 0 ? "EXE" : "RET");
        verifyNoInteractions(client);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/preview", "/test"})
    void rejectsHnrWithExtraDistributionFromRawXml(String route) throws Exception {
        setup.configureLocalReplay();

        request(mvc, route, "VIDA", 0, setup.hnrWithExtraDistribution())
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("exactly one accounting distribution (found 2)")));
        verifyNoInteractions(setup.lookup, client);
    }

    @Test
    void testRouteSendsMappedHnrAndKeepsRejectionEvidence() throws Exception {
        setup.configureLocalReplay();
        setup.stubHnrLookup();
        var payload = ArgumentCaptor.forClass(ProcurementDocumentRequest.class);
        when(client.postDocument(any(), any())).thenReturn(
                new ProcurementDocumentPostResult(false, 42, "Rejected", "Campo pendiente", null, "{}"));

        request(mvc, "/test", "VIDA", 1, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sent").value(true))
                .andExpect(jsonPath("$.status").value("NOK"))
                .andExpect(jsonPath("$.procurementStatusCode").value(42))
                .andExpect(jsonPath("$.errorMessage").value("Campo pendiente"));
        verify(client).postDocument(payload.capture(), eq(new ProcurementCaptureContext(900042L, 9000422L)));
        assertThat(payload.getValue().hnr().hnrDocumt().numDochon()).isEqualTo(9002L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/preview", "/test"})
    void blocksHnrByDefaultBeforeLookupOrHttp(String route) throws Exception {
        request(mvc, route, "VIDA", 0, null)
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("require local/qa profiles")));
        verifyNoInteractions(setup.lookup, client);
    }

    @ParameterizedTest
    @MethodSource("invalidRuntimeConditions")
    void blocksHnrWhenRuntimeConditionsAreNotMet(Consumer<HnrQaTestSetup> change) throws Exception {
        setup.configureLocalReplay();
        change.accept(setup);

        for (String route : new String[] {"/preview", "/test"}) {
            request(mvc, route, "VIDA", 0, null).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(setup.lookup, client);
    }

    static Stream<Consumer<HnrQaTestSetup>> invalidRuntimeConditions() {
        return Stream.of(
                setup -> setup.environment.setActiveProfiles("qa", "prod"),
                setup -> setup.environment.setActiveProfiles(),
                setup -> setup.source.setMode("remote"),
                setup -> setup.outbound.getConfirm().setEnabled(true),
                setup -> setup.outbound.getResult().setEnabled(true));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 2})
    void rejectsInvalidIndex(int index) throws Exception {
        request(mvc, "/preview", "VIDA", index, null).andExpect(status().isBadRequest());
        verifyNoInteractions(setup.lookup, client);
    }

    @Test
    void rejectsInvalidXmlProfileAndUnsupportedFamily() throws Exception {
        request(mvc, "/preview", "VIDA", 0, "<").andExpect(status().isBadRequest());
        request(mvc, "/preview", "INVALID", 0, null).andExpect(status().isBadRequest());
        String unsupported = setup.hnrWithExtraDistribution().replace("<Tipo_Documento>885", "<Tipo_Documento>999");
        request(mvc, "/preview", "VIDA", 0, unsupported)
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Unsupported Artikos Tipo_Documento")));
        verifyNoInteractions(setup.lookup, client);
    }

    private MockMvc mvc(NominaXmlParserService parser) {
        return MockMvcBuilders.standaloneSetup(new ProcurementDiagnosticController(
                parser, setup.mapper(), client, mock(ProcurementPayloadCaptureService.class))).build();
    }

    private ResultActions request(
            MockMvc mvc, String route, String profile, Integer index, String xml) throws Exception {
        return mvc.perform(post(BASE_PATH + route).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(new ProcurementDocumentDiagnosticRequest(profile, index, xml))));
    }
}
