package cl.atk.nomina.batch.procurement.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import cl.atk.nomina.batch.domain.DocumentoContable;
import org.junit.jupiter.api.Test;

class ProcurementDocumentGlossMapperTest {

    private final ProcurementDocumentGlossMapper mapper = new ProcurementDocumentGlossMapper();

    @Test
    void preservesCmpNullHandlingAndUsesTheProvidedTypeForLineGloss() {
        assertThat(mapper.toLineGloss("BHE", document("4", null))).isEqualTo("BHE/4");
        assertThat(mapper.toLineGloss("BHE", document(null, "PROVEEDOR EJEMPLO"))).isEqualTo("BHE/ PROVEEDOR EJEMPLO");
        assertThat(mapper.toLineGloss(null, document(null, null))).isEqualTo("/");
    }

    @Test
    void truncatesLineGlossAtThirtyCharactersAndStripsTrailingSpace() {
        assertThat(mapper.toLineGloss("BHE", document("37503", "ABCDEFGHIJKLMNOPQRSTUV")))
                .isEqualTo("BHE/37503 ABCDEFGHIJKLMNOPQRST").hasSize(30);
        assertThat(mapper.toLineGloss("BHE", document("37503", "ABCDEFGHIJKLMNOPQRS M")))
                .isEqualTo("BHE/37503 ABCDEFGHIJKLMNOPQRS");
    }

    @Test
    void truncatesDocumentGlossAtFortyCharactersAndStripsTrailingSpace() {
        assertThat(mapper.toDocumentGloss("BHE", document("37503", "ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890")))
                .isEqualTo("BHE/37503 ABCDEFGHIJKLMNOPQRSTUVWXYZ1234").hasSize(40);
        assertThat(mapper.toDocumentGloss("BHE", document("37503", "ABCDEFGHIJKLMNOPQRSTUVWXYZ123 4")))
                .isEqualTo("BHE/37503 ABCDEFGHIJKLMNOPQRSTUVWXYZ123");
        assertThat(mapper.toDocumentGloss("BHE", document("4", null))).isEqualTo("BHE/4");
    }

    private DocumentoContable document(String number, String supplier) {
        return new DocumentoContable(null, null, supplier, null, null, null, number, null, null,
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }
}
