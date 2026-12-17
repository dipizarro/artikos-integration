package cl.atk.nomina.batch.procurement.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import cl.atk.nomina.batch.batch.processor.ArtikosNominaItemProcessor;
import cl.atk.nomina.batch.batch.writer.ArtikosNominaResultItemWriter;
import cl.atk.nomina.batch.config.ArtikosDiagnosticsProperties;
import cl.atk.nomina.batch.domain.ControlNominaEntity;
import cl.atk.nomina.batch.domain.ControlNominaStatus;
import cl.atk.nomina.batch.domain.Nomina;
import cl.atk.nomina.batch.domain.ResultadoDocumento;
import cl.atk.nomina.batch.domain.artikos.ArtikosFetchedNomina;
import cl.atk.nomina.batch.domain.artikos.ArtikosOperationConfig;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.procurement.HnrQaTestSetup;
import cl.atk.nomina.batch.procurement.config.ProcurementClientProperties;
import cl.atk.nomina.batch.procurement.diagnostics.ProcurementPayloadCaptureService;
import cl.atk.nomina.batch.procurement.exception.ProcurementMappingException;
import cl.atk.nomina.batch.procurement.mapper.ProcurementResultMapper;
import cl.atk.nomina.batch.procurement.service.ProcurementDocumentProcessingService;
import cl.atk.nomina.batch.procurement.service.ProcurementDuplicateDetector;
import cl.atk.nomina.batch.procurement.service.ProcurementIntegrationService;
import cl.atk.nomina.batch.repository.ControlNominaJpaRepository;
import cl.atk.nomina.batch.service.BatchResultStore;
import cl.atk.nomina.batch.service.ControlNominaCompanyResolver;
import cl.atk.nomina.batch.service.ControlNominaService;
import cl.atk.nomina.batch.service.NominaErrorPolicyService;
import cl.atk.nomina.batch.service.NominaProcessingService;
import cl.atk.nomina.batch.service.NominaReprocessingPolicyService;
import cl.atk.nomina.batch.service.NominaResultXmlService;
import cl.atk.nomina.batch.service.artikos.ArtikosGenericSoapResponseParser;
import cl.atk.nomina.batch.service.artikos.ArtikosPayloadCaptureService;
import cl.atk.nomina.batch.service.artikos.ArtikosSoapClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.StringReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.batch.item.Chunk;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

class ProcurementHnrIntegrationTest {

    private static final String BASE_URL = "https://procurement.test";
    private static final String ENDPOINT = BASE_URL + "/api/v1/document";
    private static final String REJECTION = "Campo inválido: A & B < C > D \"comillas\" 'apóstrofo'";
    @TempDir
    private Path captureDirectory;
    private final HnrQaTestSetup setup = new HnrQaTestSetup();
    private final ObjectMapper json = new ObjectMapper();
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    @BeforeEach
    void configureQa() {
        setup.configureLocalReplay();
        setup.stubHnrLookup();
    }

    @Test
    void postsOneLinePerDocumentAndBuildsNomfactresWithOriginalDataAndStatuses() throws Exception {
        var nomina = setup.parser().parseSampleFile();
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST)).andExpect(request -> {
            var root = json.readTree(((MockClientHttpRequest) request).getBodyAsBytes());
            var hnr = root.path("HNR");
            var header = hnr.path("HNR_DOCUMT");
            var lines = hnr.path("HNR_DOCUMT_DET");
            assertThat(root.path("COD_TIP_DOCUMT").asText()).isEqualTo("HNR");
            assertThat(root.path("CMP").isNull()).isTrue();
            assertSupplierAnalysis(hnr, 10000001L);
            assertThat(header.path("COD_TIP_DOCUMT").asText()).isEqualTo("BHE");
            assertThat(header.path("A_IND_VIGE").asText()).isEqualTo("V");
            assertThat(header.path("GLS_DOCUMT").asText()).isEqualTo("BHE/9001 PROVEEDOR SINTETICO 1");
            assertThat(header.path("NUM_DOCHON").asInt()).isEqualTo(9001);
            assertThat(header.path("FEC_COMPRB").asText()).isEqualTo("2026-11-26");
            assertThat(header.path("MTO_TOTL_HNR").asInt()).isEqualTo(8000);
            assertThat(lines).hasSize(1);
            var line = lines.get(0);
            assertThat(line.path("NUM_LIN_DOCHON").asInt()).isEqualTo(1);
            assertThat(line.path("GLS_LINEA").asText()).isEqualTo("BHE/9001 PROVEEDOR SINTETICO 1");
            assertThat(line.path("NUM_CANTDD").isIntegralNumber()).isTrue();
            assertThat(line.path("NUM_CANTDD").asInt()).isZero();
            assertThat(line.path("MTO_TOT_ITEM").asInt()).isEqualTo(8000);
            assertThat(line.path("VAL_UNIT_MNDORG").asInt()).isEqualTo(8000);
            assertThat(line.path("VAL_TIP_CAMBIO").isNumber()).isTrue();
            assertThat(line.path("VAL_TIP_CAMBIO").asInt()).isEqualTo(1);
            assertThat(line.path("A_IND_VIGE").asText()).isEqualTo("V");
            assertThat(line.path("PCT_DSCNTO").isNumber()).isTrue();
            assertThat(line.path("PCT_DSCNTO").decimalValue()).isEqualByComparingTo("0");
            assertThat(line.path("PCT_RETN").decimalValue()).isEqualByComparingTo("0");
            assertThat(line.path("GRL_COD_ITEM").asText()).isEqualTo("ITEM_HNR_EXE");
            assertThat(header.path("MTO_RETN_HNR").decimalValue()).isEqualByComparingTo("0");
            assertThat(line.path("MTO_RETN_ITEM").decimalValue()).isEqualByComparingTo("0");
        }).andRespond(withSuccess("{\"statusCode\":0,\"message\":\"OK\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(ENDPOINT)).andExpect(request -> {
            var hnr = json.readTree(((MockClientHttpRequest) request).getBodyAsBytes()).path("HNR");
            var header = hnr.path("HNR_DOCUMT");
            var lines = hnr.path("HNR_DOCUMT_DET");
            assertThat(lines).hasSize(1);
            var line = lines.get(0);
            assertSupplierAnalysis(hnr, 10000002L);
            assertThat(header.path("NUM_DOCHON").asInt()).isEqualTo(9002);
            assertThat(header.path("FEC_COMPRB").asText()).isEqualTo("2026-11-26");
            assertThat(header.path("COD_TIP_DOCUMT").asText()).isEqualTo("BHE");
            assertThat(header.path("GLS_DOCUMT").asText()).isEqualTo("BHE/9002 PROVEEDOR SINTETICO 2");
            assertThat(header.path("A_IND_VIGE").asText()).isEqualTo("V");
            assertThat(line.path("A_IND_VIGE").asText()).isEqualTo("V");
            assertThat(line.path("PCT_DSCNTO").isNumber()).isTrue();
            assertThat(line.path("PCT_DSCNTO").decimalValue()).isEqualByComparingTo("0");
            assertThat(line.path("GLS_LINEA").asText()).isEqualTo("BHE/9002 PROVEEDOR SINTETICO 2");
            assertThat(header.path("MTO_RETN_HNR").asInt()).isEqualTo(44985);
            assertThat(header.path("MTO_NETO_HNR").asInt()).isEqualTo(294985);
            assertThat(line.path("MTO_RETN_ITEM").isIntegralNumber()).isTrue();
            assertThat(line.path("MTO_RETN_ITEM").asInt()).isEqualTo(44985);
            assertThat(line.path("MTO_TOT_ITEM").asInt()).isEqualTo(294985);
            assertThat(line.path("PCT_RETN").decimalValue()).isEqualByComparingTo("15.25");
            assertThat(line.path("GRL_COD_ITEM").asText()).isEqualTo("ITEM_HNR");
        }).andRespond(withSuccess("{\"statusCode\":42,\"error\":\"Campo pendiente\"}", MediaType.APPLICATION_JSON));
        var flow = new NominaProcessingService(documentProcessing(), null,
                new NominaResultXmlService(), new ControlNominaCompanyResolver());
        var config = new ArtikosOperationConfig();
        config.setMsgCode("NOMFACTRES");

        var result = flow.process(1L, 900042L, ArtikosProfileType.VIDA, nomina, config);

        assertThat(result.totalDistribuciones()).isEqualTo(2);
        assertThat(result.totalOk()).isEqualTo(1);
        assertThat(result.totalNok()).isEqualTo(1);
        assertThat(result.documentos().get(1).message()).contains("Campo pendiente");
        assertThat(result.nomfactresXml())
                .contains("<CantidadOK>1</CantidadOK>", "<CantidadNOK>1</CantidadNOK>", "<CantidadInformados>2</CantidadInformados>")
                .contains("<DocFolio>9000421</DocFolio><DocRutProveedor>10000001-K</DocRutProveedor>"
                        + "<DocTipoDoc>885</DocTipoDoc><Monto>8000</Monto><DocEstado>OK</DocEstado>")
                .contains("<DocFolio>9000422</DocFolio><DocRutProveedor>10000002-8</DocRutProveedor>"
                        + "<DocTipoDoc>886</DocTipoDoc><Monto>294985</Monto><DocEstado>NOK</DocEstado>");
        verify(setup.lookup).resolveItemForDistribution("001", "HO", 6123004000L, "EXE");
        verify(setup.lookup).resolveItemForDistribution("001", "HO", 6123004000L, "RET");
        verify(setup.lookup).resolveHnrRetentionRate();
        server.verify();
    }

    @Test
    void keepsIdempotentDuplicateAndTechnicalErrorPolicy() {
        server.expect(requestTo(ENDPOINT)).andRespond(withSuccess(
                "{\"statusCode\":-20,\"error\":\"El documento ya existe\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(ENDPOINT)).andRespond(withServerError());

        var result = documentProcessing().processDocuments(ArtikosProfileType.VIDA, setup.parser().parseSampleFile());

        assertThat(result.get(0).status()).isEqualTo("OK");
        assertThat(result.get(0).message()).isEqualTo(ProcurementResultMapper.IDEMPOTENT_OK_MESSAGE);
        assertThat(result.get(1).status()).isEqualTo("NOK");
        assertThat(result.get(1).message()).startsWith("PROCUREMENT_TECHNICAL_ERROR").contains("httpStatus=500");
        server.verify();
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "SUCCESS, SUCCESS, 2, 0, OK, BHE",
            "SUCCESS, REJECTED, 1, 1, NOK, 885",
            "DUPLICATE, SUCCESS, 2, 0, OK, 885",
            "REJECTED, SUCCESS, 1, 1, NOK, 885",
            "MAPPING_ERROR, SUCCESS, 1, 1, NOK, 885",
            "TECHNICAL_ERROR, SUCCESS, 1, 1, NOK, 885",
            "SUCCESS, DUPLICATE, 2, 0, OK, 885",
            "DUPLICATE, DUPLICATE, 2, 0, OK, 885",
            "REJECTED, REJECTED, 0, 2, NOK, 885"
    })
    void processesBothDocumentsAndWritesOneNomfactres(
            DocumentOutcome first, DocumentOutcome second, int totalOk, int totalNok, ControlNominaStatus status,
            String firstResultType) throws Exception {
        String input = new ClassPathResource(HnrQaTestSetup.HNR_SAMPLE).getContentAsString(StandardCharsets.UTF_8)
                .replaceFirst("<Monto_Neto>294985</Monto_Neto>", "<Monto_Neto>250000</Monto_Neto>");
        if ("BHE".equals(firstResultType)) {
            input = input.replaceFirst("<Tipo_ERP\\s*/>", "<Tipo_ERP>BHE</Tipo_ERP>");
        }
        var nomina = setup.parser().parseFromString(input);
        var profile = ArtikosProfileType.VIDA;
        long jobId = 1L;
        long payroll = nomina.cabecera().numeroNomina();
        assertThat(nomina.documentos()).hasSize(2);
        assertThat(nomina.documentos().get(1).montoNeto()).isEqualByComparingTo("250000");
        if (first == DocumentOutcome.MAPPING_ERROR) {
            when(setup.lookup.resolveItemForDistribution("001", "HO", 6123004000L, "EXE"))
                    .thenThrow(new ProcurementMappingException("ITEM_DET sin homologar"));
        } else {
            expectPost(9001, first);
        }
        expectPost(9002, second);

        var repository = mock(ControlNominaJpaRepository.class);
        var savedControl = new AtomicReference<ControlNominaEntity>();
        when(repository.findByIdJobExecutionIdAndIdNumeroNomina(jobId, payroll))
                .thenAnswer(invocation -> Optional.ofNullable(savedControl.get()));
        when(repository.save(any(ControlNominaEntity.class))).thenAnswer(invocation -> {
            ControlNominaEntity entity = invocation.getArgument(0);
            savedControl.set(entity);
            return entity;
        });
        var control = new ControlNominaService(repository);
        var company = new ControlNominaCompanyResolver();
        var errors = new NominaErrorPolicyService();
        var resultStore = new BatchResultStore();
        var soap = mock(ArtikosSoapClient.class);
        var responseParser = mock(ArtikosGenericSoapResponseParser.class);
        var config = new ArtikosOperationConfig();
        config.setMsgCode("NOMFACTRES");
        when(soap.resultadoNominaConfig(profile)).thenReturn(config);
        var processing = new NominaProcessingService(documentProcessing(), null, new NominaResultXmlService(), company);
        var processor = new ArtikosNominaItemProcessor(control, company, soap, responseParser, processing, errors,
                new NominaReprocessingPolicyService(control), setup.source, setup.outbound, jobId, "false");
        var diagnostics = new ArtikosDiagnosticsProperties();
        diagnostics.setCaptureEnabled(true);
        diagnostics.setCaptureDirectory(captureDirectory.toString());
        var capture = new ArtikosPayloadCaptureService(diagnostics, setup.environment, json);
        var writer = new ArtikosNominaResultItemWriter(soap, responseParser, control, company, errors,
                resultStore, setup.source, setup.outbound, capture, profile.name(), "false", jobId);

        var result = processor.process(new ArtikosFetchedNomina(
                profile, nomina, payroll, nomina.cabecera().tipoNomina(), 2, null, false));

        assertThat(savedControl.get().getStatus()).isEqualTo(ControlNominaStatus.PROCESSING);
        assertThat(nomina.documentos().get(0).tipoDocumento()).isEqualTo("885");
        assertThat(nomina.documentos().get(1).tipoErp()).isEmpty();
        assertThat(result.documentos()).satisfiesExactly(
                document -> assertDocument(document, first, "9000421", "10000001-K", firstResultType, "8000"),
                document -> assertDocument(document, second, "9000422", "10000002-8", "886", "294985"));
        assertThat(result.totalDocuments()).isEqualTo(2);
        assertThat(result.totalOk()).isEqualTo(totalOk);
        assertThat(result.totalNok()).isEqualTo(totalNok);
        assertThat(result.status()).isEqualTo(status.name());
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var xml = factory.newDocumentBuilder().parse(new InputSource(new StringReader(result.nomfactresXml())));
        var xpath = XPathFactory.newInstance().newXPath();
        assertThat(xpath.evaluate("/Message/MessageId/MsgCode", xml)).isEqualTo("NOMFACTRES");
        String header = "/Message/Respuesta/Cabecera/";
        assertThat(xpath.evaluate(header + "NumeroNomina", xml)).isEqualTo("900042");
        assertThat(xpath.evaluate(header + "CantidadOK", xml)).isEqualTo(Integer.toString(totalOk));
        assertThat(xpath.evaluate(header + "CantidadNOK", xml)).isEqualTo(Integer.toString(totalNok));
        assertThat(xpath.evaluate(header + "CantidadInformados", xml)).isEqualTo("2");
        NodeList docs = (NodeList) xpath.evaluate("/Message/Respuesta/Documentos/Doc", xml, XPathConstants.NODESET);
        assertThat(docs.getLength()).isEqualTo(2);
        assertXmlDocument(xpath, docs.item(0), first, "9000421", "10000001-K", firstResultType, "8000",
                result.documentos().get(0).message());
        assertXmlDocument(xpath, docs.item(1), second, "9000422", "10000002-8", "886", "294985",
                result.documentos().get(1).message());

        writer.write(new Chunk<>(result));

        try (var paths = Files.walk(captureDirectory)) {
            var files = paths.filter(Files::isRegularFile).toList();
            assertThat(files).hasSize(2);
            var captureXml = files.stream().filter(path -> path.toString().endsWith("-nomfactres.xml"))
                    .findFirst().orElseThrow();
            var metadata = files.stream().filter(path -> path.toString().endsWith("-metadata.json"))
                    .findFirst().orElseThrow();
            assertThat(Files.readString(captureXml)).isEqualTo(result.nomfactresXml());
            var record = json.readTree(Files.readString(metadata));
            assertThat(record.path("jobExecutionId").asLong()).isEqualTo(jobId);
            assertThat(record.path("numeroNomina").asLong()).isEqualTo(payroll);
            assertThat(record.path("resultStatus").asText()).isEqualTo(status.name());
            assertThat(record.path("totalOk").asInt()).isEqualTo(totalOk);
            assertThat(record.path("totalNok").asInt()).isEqualTo(totalNok);
            assertThat(record.path("outcome").asText()).isEqualTo("LOCAL_ONLY");
            assertThat(record.path("attempts").asInt()).isZero();
        }
        assertThat(resultStore.getNominaResults(jobId)).containsExactly(result);
        assertThat(resultStore.getSummary(jobId).nomfactresGenerated()).isEqualTo(1);
        assertThat(savedControl.get()).satisfies(entity -> {
            assertThat(entity.getStatus()).isEqualTo(status);
            assertThat(entity.getTotalDocuments()).isEqualTo(2);
            assertThat(entity.getTotalOk()).isEqualTo(totalOk);
            assertThat(entity.getTotalNok()).isEqualTo(totalNok);
            assertThat(entity.getTotalConciliaciones()).isEqualTo(result.totalConciliaciones());
            assertThat(entity.getTotalDistribuciones()).isEqualTo(result.totalDistribuciones());
            assertThat(entity.getErrorMessage()).isEqualTo(result.errorMessage());
        });
        verify(repository, times(2)).save(any(ControlNominaEntity.class));
        verify(soap, never()).confirmNominaRawXml(any(), any(), any());
        verify(soap, never()).sendNominaResultRawXml(any(), any());
        verify(setup.lookup).resolveItemForDistribution("001", "HO", 6123004000L, "EXE");
        verify(setup.lookup).resolveItemForDistribution("001", "HO", 6123004000L, "RET");
        server.verify();
    }

    @Test
    void usesOneInstitutionalRatePerPayrollAndRefreshesItForTheNext() throws Exception {
        var first = setup.parser().parseFromString(sampleXml()
                .replaceFirst("<Monto_IVA>0</Monto_IVA>", "<Monto_IVA>500</Monto_IVA>"));
        var next = setup.parser().parseFromString(sampleXml().replace("<Numero_Nomina>900042</Numero_Nomina>",
                "<Numero_Nomina>900043</Numero_Nomina>"));
        when(setup.lookup.resolveHnrRetentionRate()).thenReturn(new BigDecimal("15.25"), new BigDecimal("13.75"));
        expectWithholdingPost(9001, "ITEM_HNR", "15.25");
        expectWithholdingPost(9002, "ITEM_HNR", "15.25");
        expectWithholdingPost(9001, "ITEM_HNR_EXE", "0");
        expectWithholdingPost(9002, "ITEM_HNR", "13.75");
        var service = documentProcessing();

        assertThat(service.processDocuments(ArtikosProfileType.VIDA, first)).allMatch(ResultadoDocumento::isOk);
        verify(setup.lookup).resolveHnrRetentionRate();
        assertThat(service.processDocuments(ArtikosProfileType.VIDA, next)).allMatch(ResultadoDocumento::isOk);

        verify(setup.lookup, times(2)).resolveHnrRetentionRate();
        verify(setup.lookup, times(3)).resolveItemForDistribution("001", "HO", 6123004000L, "RET");
        verify(setup.lookup).resolveItemForDistribution("001", "HO", 6123004000L, "EXE");
        server.verify();
    }

    @Test
    void remembersInstitutionalLookupFailureAndStillSendsTheExemptDocument() throws Exception {
        var parsed = setup.parser().parseFromString(sampleXml()
                .replaceFirst("<Monto_IVA>0</Monto_IVA>", "<Monto_IVA>500</Monto_IVA>"));
        var exempt = setup.parser().parseSampleFile().documentos().get(0);
        var payroll = new Nomina(parsed.msgCode(), parsed.msgStatus(), parsed.msgFromAddress(), parsed.cabecera(),
                List.of(parsed.documentos().get(0), parsed.documentos().get(1), exempt));
        when(setup.lookup.resolveHnrRetentionRate())
                .thenThrow(new ProcurementMappingException("Unable to query ASI institutional HNR withholding rate (TSA_HNRR)"));
        expectWithholdingPost(9001, "ITEM_HNR_EXE", "0");

        var results = documentProcessing().processDocuments(ArtikosProfileType.VIDA, payroll);

        assertThat(results).extracting(ResultadoDocumento::status).containsExactly("NOK", "NOK", "OK");
        assertThat(results.subList(0, 2)).extracting(ResultadoDocumento::message)
                .allMatch(message -> message.contains("PROCUREMENT_MAPPING_ERROR") && message.contains("TSA_HNRR"));
        verify(setup.lookup).resolveHnrRetentionRate();
        verify(setup.lookup, never()).resolveItemForDistribution("001", "HO", 6123004000L, "RET");
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({"<Monto_IVA/>, null", "<Monto_IVA>-1</Monto_IVA>, negative"})
    void marksUndefinedRetentionAsNokBeforeSendingAndContinues(String source, String reason) throws Exception {
        var payroll = setup.parser().parseFromString(sampleXml().replaceFirst("<Monto_IVA>0</Monto_IVA>", source));
        expectWithholdingPost(9002, "ITEM_HNR", "15.25");

        var results = documentProcessing().processDocuments(ArtikosProfileType.VIDA, payroll);

        assertThat(results).extracting(ResultadoDocumento::status).containsExactly("NOK", "OK");
        assertThat(results.get(0).message()).contains("PROCUREMENT_MAPPING_ERROR", "Monto_IVA is " + reason);
        verify(setup.lookup, never()).resolveItemForDistribution("001", "HO", 6123004000L, "EXE");
        verify(setup.lookup).resolveHnrRetentionRate();
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({"false, 0", "true, 2"})
    void marksInvalidDistributionCountAsNokAndOnlyPostsTheNextDocument(boolean duplicate, int count) throws Exception {
        String xml = duplicate ? setup.hnrWithExtraDistribution()
                : sampleXml().replaceFirst("(?s)<Distribucion>.*?</Distribucion>", "");
        var payroll = setup.parser().parseFromString(xml);
        expectWithholdingPost(9002, "ITEM_HNR", "15.25");

        var results = documentProcessing().processDocuments(ArtikosProfileType.VIDA, payroll);

        assertThat(results).extracting(ResultadoDocumento::status).containsExactly("NOK", "OK");
        assertThat(results.get(0).message()).contains("PROCUREMENT_MAPPING_ERROR",
                "exactly one accounting distribution (found %d)".formatted(count));
        verify(setup.lookup, never()).resolveItemForDistribution("001", "HO", 6123004000L, "EXE");
        verify(setup.lookup).resolveHnrRetentionRate();
        server.verify();
    }

    private String sampleXml() throws IOException {
        return new ClassPathResource(HnrQaTestSetup.HNR_SAMPLE).getContentAsString(StandardCharsets.UTF_8);
    }

    private void expectWithholdingPost(int folio, String item, String rate) {
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST)).andExpect(request -> {
            var hnr = json.readTree(((MockClientHttpRequest) request).getBodyAsBytes()).path("HNR");
            assertThat(hnr.path("HNR_DOCUMT").path("NUM_DOCHON").asInt()).isEqualTo(folio);
            var lines = hnr.path("HNR_DOCUMT_DET");
            assertThat(lines).singleElement().satisfies(line -> {
                assertThat(line.path("GRL_COD_ITEM").asText()).isEqualTo(item);
                assertThat(line.path("PCT_RETN").isNumber()).isTrue();
                assertThat(line.path("PCT_RETN").decimalValue()).isEqualByComparingTo(rate);
            });
        }).andRespond(DocumentOutcome.SUCCESS.response);
    }

    private void expectPost(int folio, DocumentOutcome outcome) {
        server.expect(requestTo(ENDPOINT)).andExpect(method(HttpMethod.POST)).andExpect(request -> {
            var root = json.readTree(((MockClientHttpRequest) request).getBodyAsBytes());
            assertThat(root.path("COD_TIP_DOCUMT").asText()).isEqualTo("HNR");
            assertThat(root.at("/HNR/HNR_DOCUMT/NUM_DOCHON").asInt()).isEqualTo(folio);
        }).andRespond(outcome.response);
    }

    private void assertDocument(ResultadoDocumento document, DocumentOutcome outcome,
            String folio, String rut, String type, String amount) {
        assertThat(document.resolvedDocFolio()).isEqualTo(folio);
        assertThat(document.resolvedDocRutProveedor()).isEqualTo(rut);
        assertThat(document.resolvedDocTipoDoc()).isEqualTo(type);
        assertThat(document.resolvedMonto()).isEqualByComparingTo(amount);
        assertThat(document.status()).isEqualTo(outcome.status);
        assertThat(document.message()).startsWith(outcome.message);
        if (outcome == DocumentOutcome.TECHNICAL_ERROR) {
            assertThat(document.message()).contains("httpStatus=500");
        }
    }

    private void assertXmlDocument(XPath xpath, Node doc, DocumentOutcome outcome,
            String folio, String rut, String type, String amount, String expectedMessage) throws Exception {
        assertThat(xpath.evaluate("DocFolio", doc)).isEqualTo(folio);
        assertThat(xpath.evaluate("DocRutProveedor", doc)).isEqualTo(rut);
        assertThat(xpath.evaluate("DocTipoDoc", doc)).isEqualTo(type);
        assertThat(xpath.evaluate("Monto", doc)).isEqualTo(amount);
        assertThat(xpath.evaluate("DocEstado", doc)).isEqualTo(outcome.status);
        assertThat(xpath.evaluate("DocDescEstado", doc)).isEqualTo(expectedMessage).startsWith(outcome.message);
    }

    private enum DocumentOutcome {
        DUPLICATE("OK", ProcurementResultMapper.IDEMPOTENT_OK_MESSAGE, withStatus(HttpStatus.BAD_REQUEST).body("""
                {"payload":null,"statusCode":-20,"message":null,"error":"El registro que intenta crear ya existe en la base de datos"}
                """).contentType(MediaType.APPLICATION_JSON)),
        SUCCESS("OK", "Documento procesado correctamente en Procurement", withStatus(HttpStatus.CREATED).body("""
                {"payload":null,"statusCode":0,"message":"success","error":null}
                """).contentType(MediaType.APPLICATION_JSON)),
        REJECTED("NOK", REJECTION, withStatus(HttpStatus.BAD_REQUEST).body("""
                {"payload":null,"statusCode":42,"message":"Campo inválido: A & B < C > D \\"comillas\\" 'apóstrofo'","error":null}
                """).contentType(MediaType.APPLICATION_JSON)),
        MAPPING_ERROR("NOK", "PROCUREMENT_MAPPING_ERROR: ITEM_DET sin homologar", null),
        TECHNICAL_ERROR("NOK", "PROCUREMENT_TECHNICAL_ERROR", withServerError());

        private final String status;
        private final String message;
        private final ResponseCreator response;

        DocumentOutcome(String status, String message, ResponseCreator response) {
            this.status = status;
            this.message = message;
            this.response = response;
        }
    }

    private void assertSupplierAnalysis(JsonNode hnr, long expectedRut) {
        var analysis = hnr.path("HNR_DOCUMT_DET_RUT");
        assertThat(analysis.isObject()).isTrue();
        assertThat(analysis.path("HNR_NUM_RUT").isIntegralNumber()).isTrue();
        assertThat(analysis.path("HNR_NUM_RUT")).isEqualTo(hnr.path("HNR_DOCUMT").path("NUM_RUT"));
        assertThat(analysis.path("NUM_RUT").isIntegralNumber()).isTrue();
        assertThat(analysis.path("NUM_RUT").longValue()).isEqualTo(expectedRut);
        assertThat(analysis.path("A_IND_VIGE").asText()).isEqualTo("V");
    }

    private ProcurementDocumentProcessingService documentProcessing() {
        var properties = new ProcurementClientProperties();
        properties.setEnabled(true);
        properties.setBaseUrl(BASE_URL);
        var client = new ProcurementClient(properties, json, builder.build(), mock(ProcurementPayloadCaptureService.class));
        return new ProcurementDocumentProcessingService(new ProcurementIntegrationService(
                setup.mapper(), client, new ProcurementResultMapper(new ProcurementDuplicateDetector())), setup.lookup);
    }
}
