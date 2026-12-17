package cl.atk.nomina.batch.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.assertArg;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import cl.atk.nomina.batch.domain.ControlNominaStatus;
import cl.atk.nomina.batch.domain.ResultadoDocumento;
import cl.atk.nomina.batch.domain.artikos.ArtikosOperationConfig;
import cl.atk.nomina.batch.domain.artikos.ArtikosProfileType;
import cl.atk.nomina.batch.procurement.client.ProcurementClient;
import cl.atk.nomina.batch.procurement.diagnostics.ProcurementCaptureContext;
import cl.atk.nomina.batch.procurement.dto.ProcurementDocumentPostResult;
import cl.atk.nomina.batch.service.BatchResultStore;
import cl.atk.nomina.batch.service.ControlNominaService;
import cl.atk.nomina.batch.service.artikos.ArtikosSoapClient;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.support.TaskExecutorJobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = {
        "spring.profiles.active=local",
        "app.datasource.url=jdbc:h2:mem:atk_hnr_mapping_failure_app;MODE=Oracle;DB_CLOSE_DELAY=-1",
        "batch.datasource.url=jdbc:h2:mem:atk_hnr_mapping_failure_batch;MODE=Oracle;DB_CLOSE_DELAY=-1",
        "artikos.source.mode=local-xml",
        "artikos.source.local-xml-path=classpath:samples/hnr-synthetic-v2.xml",
        "artikos.confirm.enabled=false",
        "artikos.result.enabled=false",
        "procurement.integration.enabled=true"
})
class ArtikosBatchMappingFailureTest {

    @Autowired
    private Job nominaDocumentosContablesJob;
    @Autowired
    private JobRepository jobRepository;
    @Autowired
    private JobExplorer jobExplorer;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private ControlNominaService controlNominaService;
    @Autowired
    private BatchResultStore batchResultStore;

    @MockBean
    private ProcurementClient procurementClient;
    @MockBean
    private ArtikosSoapClient soapClient;

    @Test
    void commitsBatchMetadataAndContinuesWhenFirstDocumentHasNoItemMapping() throws Exception {
        // Both documents use this account, but only the second has the RET tax mapping.
        jdbcTemplate.update("""
                INSERT INTO GRL_MAE_ITEM (COD_EMPRES, NUM_PERIODO, GRL_COD_ITEM, A_IND_VIGE)
                VALUES ('001', 2026, 'ITEM_RET', 'V')
                """);
        jdbcTemplate.update("""
                INSERT INTO GRL_MAE_ITEM_DET (COD_EMPRES, NUM_PERIODO, COD_SISTEM, COD_MONEDA,
                    COD_CUENTA, COD_IMPSTO, GRL_COD_ITEM, COD_TIP_UNID, COD_TIP_CNTA_ITEMS, COD_CONTBL, A_IND_VIGE)
                VALUES ('001', 2026, 'HO', 'CLP', 6123004000, 'RET', 'ITEM_RET', 'UN', '2', '1', 'V')
                """);
        jdbcTemplate.execute("""
                CREATE TABLE ASI.GRL_PARMTRS_INST (TSA_HNRR DECIMAL(8, 2), VIG_PRMTRS_INST CHAR(1), A_IND_VIGE CHAR(1))
                """);
        jdbcTemplate.update("INSERT INTO ASI.GRL_PARMTRS_INST VALUES (15.25, 'V', 'V')");
        var resultConfig = new ArtikosOperationConfig();
        resultConfig.setMsgCode("NOMFACTRES");
        when(soapClient.resultadoNominaConfig(ArtikosProfileType.VIDA)).thenReturn(resultConfig);
        when(procurementClient.postDocument(any(), any())).thenReturn(
                new ProcurementDocumentPostResult(true, 0, "OK", null, null, "{}"));

        var launcher = new TaskExecutorJobLauncher();
        launcher.setJobRepository(jobRepository);
        launcher.afterPropertiesSet();
        var execution = launcher.run(nominaDocumentosContablesJob, new JobParametersBuilder()
                .addString("profile", "VIDA")
                .addString("dryRun", "false")
                .addLong("maxNominas", 1L)
                .toJobParameters());

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        var persisted = jobExplorer.getJobExecution(execution.getId());
        assertThat(persisted.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(persisted.getExitStatus().getExitCode()).isEqualTo(ExitStatus.COMPLETED.getExitCode());
        assertThat(persisted.getStepExecutions()).singleElement().satisfies(step -> {
            assertThat(step.getStatus()).isEqualTo(BatchStatus.COMPLETED);
            assertThat(step.getReadCount()).isEqualTo(1);
            assertThat(step.getWriteCount()).isEqualTo(1);
            assertThat(step.getRollbackCount()).isZero();
        });
        var control = controlNominaService.findByJobExecutionIdAndNumeroNomina(execution.getId(), 900042L)
                .orElseThrow();
        assertThat(control.getStatus()).isEqualTo(ControlNominaStatus.NOK);
        assertThat(control.getTotalDocuments()).isEqualTo(2);
        assertThat(control.getTotalOk()).isEqualTo(1);
        assertThat(control.getTotalNok()).isEqualTo(1);
        var result = batchResultStore.getNominaResult(execution.getId(), 900042L).orElseThrow();
        assertThat(result.documentos()).extracting(ResultadoDocumento::status).containsExactly("NOK", "OK");
        assertThat(result.documentos().get(0).message()).contains("No ASI item mapping found", "codImpsto=EXE");
        assertThat(result.nomfactresXml()).contains("<CantidadOK>1</CantidadOK>", "<CantidadNOK>1</CantidadNOK>");
        verify(procurementClient).postDocument(
                assertArg(request -> assertThat(request.hnr().hnrDocumt().numDochon()).isEqualTo(9002L)),
                eq(new ProcurementCaptureContext(900042L, 9000422L)));
        verifyNoMoreInteractions(procurementClient);
        verify(soapClient, never()).confirmNominaRawXml(any(), any(), any());
        verify(soapClient, never()).sendNominaResultRawXml(any(), any());
    }
}
