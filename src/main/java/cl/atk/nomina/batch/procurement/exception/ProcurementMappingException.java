package cl.atk.nomina.batch.procurement.exception;

public class ProcurementMappingException extends RuntimeException {

    public ProcurementMappingException(String message) {
        super(message);
    }

    public ProcurementMappingException(String message, Throwable cause) {
        super(message, cause);
    }
}
