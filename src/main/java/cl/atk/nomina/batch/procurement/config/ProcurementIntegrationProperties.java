package cl.atk.nomina.batch.procurement.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "procurement.integration")
public class ProcurementIntegrationProperties {

    private Boolean enabled = false;
    private boolean hnrEnabled;
    private String hnrQaProcurementBaseUrl;
    private String hnrQaAppJdbcUrl;
    private String hnrQaBatchJdbcUrl;

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return Boolean.TRUE.equals(enabled);
    }

    public boolean isHnrEnabled() {
        return hnrEnabled;
    }

    public void setHnrEnabled(boolean hnrEnabled) {
        this.hnrEnabled = hnrEnabled;
    }

    public String getHnrQaProcurementBaseUrl() {
        return hnrQaProcurementBaseUrl;
    }

    public void setHnrQaProcurementBaseUrl(String hnrQaProcurementBaseUrl) {
        this.hnrQaProcurementBaseUrl = hnrQaProcurementBaseUrl;
    }

    public String getHnrQaAppJdbcUrl() {
        return hnrQaAppJdbcUrl;
    }

    public void setHnrQaAppJdbcUrl(String hnrQaAppJdbcUrl) {
        this.hnrQaAppJdbcUrl = hnrQaAppJdbcUrl;
    }

    public String getHnrQaBatchJdbcUrl() {
        return hnrQaBatchJdbcUrl;
    }

    public void setHnrQaBatchJdbcUrl(String hnrQaBatchJdbcUrl) {
        this.hnrQaBatchJdbcUrl = hnrQaBatchJdbcUrl;
    }
}
