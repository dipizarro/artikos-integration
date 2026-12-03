package cl.atk.nomina.batch.procurement.mapper;

import cl.atk.nomina.batch.domain.DocumentoContable;
import cl.atk.nomina.batch.shared.util.StringSanitizer;
import org.springframework.stereotype.Component;

@Component
public class ProcurementDocumentGlossMapper {

    private static final int GLS_DOCUMT_MAX_LENGTH = 40;
    private static final int GLS_LINEA_MAX_LENGTH = 30;

    public String toDocumentGloss(DocumentoContable documento) {
        return toDocumentGloss(documento.tipoErp(), documento);
    }

    public String toDocumentGloss(String documentType, DocumentoContable documento) {
        return documentGloss(documentType, documento, GLS_DOCUMT_MAX_LENGTH);
    }

    public String toLineGloss(String documentType, DocumentoContable documento) {
        return documentGloss(documentType, documento, GLS_LINEA_MAX_LENGTH);
    }

    private String documentGloss(String documentType, DocumentoContable documento, int maxLength) {
        return StringSanitizer.truncate(
                "%s/%s %s".formatted(
                        safe(documentType),
                        safe(documento.numeroDocumento()),
                        safe(documento.proveedor())).trim(),
                maxLength).stripTrailing();
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
