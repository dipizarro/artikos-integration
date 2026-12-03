package cl.atk.nomina.batch.procurement.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cl.atk.nomina.batch.procurement.exception.ProcurementMappingException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ArtikosDocumentTypeMapperTest {

    private final ArtikosDocumentTypeMapper mapper = new ArtikosDocumentTypeMapper();

    @Test
    void mapsNumericAndCanonicalDocumentTypes() {
        assertThat(mapper.toProcurementDocumentType("33")).isEqualTo("FEC");
        assertThat(mapper.toProcurementDocumentType("34")).isEqualTo("FCE");
        assertThat(mapper.toProcurementDocumentType("56")).isEqualTo("NDC");
        assertThat(mapper.toProcurementDocumentType("61")).isEqualTo("ECC");
        assertThat(mapper.toProcurementDocumentType("NCC")).isEqualTo("NCC");
        assertThat(mapper.toProcurementDocumentType("FEC")).isEqualTo("FEC");
        assertThat(mapper.toProcurementDocumentType("FCE")).isEqualTo("FCE");
        assertThat(mapper.toProcurementDocumentType("FC ")).isEqualTo("FC");
        assertThat(mapper.toProcurementDocumentType("FCP")).isEqualTo("FCP");
        assertThat(mapper.toProcurementDocumentType("EFE")).isEqualTo("EFE");
        assertThat(mapper.toProcurementDocumentType("END")).isEqualTo("END");
        assertThat(mapper.toProcurementDocumentType("OC ")).isEqualTo("OC");
        assertThat(mapper.toProcurementDocumentType("NDC")).isEqualTo("NDC");
        assertThat(mapper.toProcurementDocumentType("ECC")).isEqualTo("ECC");
        assertThat(mapper.toProcurementDocumentType("efe")).isEqualTo("EFE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"XX", "885", "886"})
    void rejectsUnsupportedErpType(String tipoErp) {
        assertThatThrownBy(() -> mapper.toProcurementDocumentType(tipoErp))
                .isInstanceOf(ProcurementMappingException.class)
                .hasMessageContaining("Unsupported Artikos Tipo_ERP");
    }

    @ParameterizedTest
    @ValueSource(strings = {"885", "886"})
    void mapsHnrDocumentTypesToBhe(String tipoDocumento) {
        assertThat(mapper.toProcurementHnrDocumentType(tipoDocumento)).isEqualTo("BHE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"999", "33"})
    void rejectsUnsupportedHnrDocumentType(String tipoDocumento) {
        assertThatThrownBy(() -> mapper.toProcurementHnrDocumentType(tipoDocumento))
                .isInstanceOf(ProcurementMappingException.class)
                .hasMessageContaining("Unsupported Artikos Tipo_Documento");
    }
}
