package cl.atk.nomina.batch.procurement.lookup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cl.atk.nomina.batch.procurement.exception.ProcurementMappingException;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class ProcurementMappingLookupServiceTest {

    private final GrlMaeItemDetRepository detailRepository = mock(GrlMaeItemDetRepository.class);
    private final GrlMaeItemRepository itemRepository = mock(GrlMaeItemRepository.class);
    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final ProcurementMappingLookupService service =
            new ProcurementMappingLookupService(detailRepository, itemRepository, jdbcTemplate);

    @ParameterizedTest
    @CsvSource({
            "'(15.25, ''V'', ''V'')',",
            "'(12.00, ''I'', ''V'')', 'no active'",
            "'(15.25, ''V'', ''V''), (15.25, ''V'', ''V'')', 'multiple active'",
            "'(NULL, ''V'', ''V'')', 'is null'"
    })
    void readsDecimalRateAndRequiresExactlyOneActiveNonNullValue(String rows, String failure) throws SQLException {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:;MODE=Oracle")) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("CREATE SCHEMA ASI");
            jdbc.execute("""
                    CREATE TABLE ASI.GRL_PARMTRS_INST (
                        TSA_HNRR DECIMAL(8, 2), VIG_PRMTRS_INST CHAR(1), A_IND_VIGE CHAR(1))
                    """);
            jdbc.execute("INSERT INTO ASI.GRL_PARMTRS_INST VALUES (99, 'V', 'I'), (98, 'I', 'V')");
            jdbc.execute("INSERT INTO ASI.GRL_PARMTRS_INST VALUES " + rows);
            var lookup = new ProcurementMappingLookupService(detailRepository, itemRepository, jdbc);

            if (failure == null) {
                assertThat(lookup.resolveHnrRetentionRate()).isEqualTo(new BigDecimal("15.25"));
            } else {
                assertThatThrownBy(lookup::resolveHnrRetentionRate)
                        .isInstanceOf(ProcurementMappingException.class).hasMessageContaining(failure);
            }
        }
    }

    @Test
    void reportsConnectivityFailureWithoutExposingDriverDetailsInMappingMessage() {
        var failure = new CannotGetJdbcConnectionException("driver details");
        when(jdbcTemplate.query(anyString(), ArgumentMatchers.<RowMapper<BigDecimal>>any()))
                .thenThrow(failure);

        assertThatThrownBy(service::resolveHnrRetentionRate)
                .isInstanceOf(ProcurementMappingException.class)
                .hasMessageContaining("Unable to query ASI")
                .hasMessageNotContaining("driver details")
                .hasCause(failure);
    }

    @Test
    void returnsItemMappingWhenDetailAndMasterAreActive() {
        when(detailRepository.findActiveMappingsByAccount("002", 6131311000L, "CM", "IVA", "V"))
                .thenReturn(List.of(detail("6131311", "UNI", "3")));
        when(itemRepository.existsActiveItem(
                "002", 202606, "6131311", "V"))
                .thenReturn(true);

        ProcurementItemLookupResult result = service.resolveItemForDistribution(
                "002", "CM", 6131311000L, "IVA");

        assertThat(result.grlCodItem()).isEqualTo("6131311");
        assertThat(result.codTipUnid()).isEqualTo("UNI");
        assertThat(result.codTipCuenta()).isEqualTo("2");
        assertThat(result.codContbl()).isEqualTo("3");
        assertThat(result.codSistem()).isEqualTo("CM");
        assertThat(result.numPeriodo()).isEqualTo(202606);
        assertThat(result.codImpsto()).isEqualTo("IVA");
        assertThat(result.codMoneda()).isEqualTo("$");
        assertThat(result.codCuenta()).isEqualTo(6131311000L);
    }

    @Test
    void rejectsMissingDetailMapping() {
        when(detailRepository.findActiveMappingsByAccount("002", 6131311000L, "CM", "IVA", "V"))
                .thenReturn(List.of());
        when(detailRepository.findActiveMappingsByAccount("002", 6131311000L, "V"))
                .thenReturn(List.of(detail("6131311", "UNI", "3", "EXE")));

        assertThatThrownBy(() -> service.resolveItemForDistribution("002", "CM", 6131311000L, "IVA"))
                .isInstanceOf(ProcurementMappingException.class)
                .hasMessageContaining("No ASI item mapping found")
                .hasMessageContaining("codEmpres=002")
                .hasMessageContaining("availableMappings=[002/202606/CM/EXE/$/6131311]");
    }

    @Test
    void rejectsAmbiguousDetailMapping() {
        when(detailRepository.findActiveMappingsByAccount("002", 6131311000L, "CM", "IVA", "V"))
                .thenReturn(List.of(detail("6131311", "UNI", "3"), detail("6131312", "UNI", "3")));

        assertThatThrownBy(() -> service.resolveItemForDistribution("002", "CM", 6131311000L, "IVA"))
                .isInstanceOf(ProcurementMappingException.class)
                .hasMessageContaining("Ambiguous ASI item mapping")
                .hasMessageContaining("codEmpres=002")
                .hasMessageContaining("resultCount=2")
                .hasMessageContaining("002/202606/CM/IVA/$/6131311")
                .hasMessageContaining("002/202606/CM/IVA/$/6131312");
    }

    private GrlMaeItemDetEntity detail(String grlCodItem, String codTipUnid, String codContbl) {
        return detail(grlCodItem, codTipUnid, codContbl, "IVA");
    }

    private GrlMaeItemDetEntity detail(String grlCodItem, String codTipUnid, String codContbl, String codImpsto) {
        GrlMaeItemDetId id = new GrlMaeItemDetId();
        id.setCodEmpres("002");
        id.setNumPeriodo(202606);
        id.setCodSistem("CM");
        id.setCodMoneda("$");
        id.setCodCuenta(6131311000L);
        id.setCodImpsto(codImpsto);
        id.setGrlCodItem(grlCodItem);

        GrlMaeItemDetEntity entity = new GrlMaeItemDetEntity();
        entity.setId(id);
        entity.setCodTipUnid(codTipUnid);
        entity.setCodTipCntaItems("2");
        entity.setCodContbl(codContbl);
        entity.setAIndVige("V");
        return entity;
    }
}
