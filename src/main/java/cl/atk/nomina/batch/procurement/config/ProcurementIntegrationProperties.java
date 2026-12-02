package cl.atk.nomina.batch.procurement.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "procurement.integration")
public class ProcurementIntegrationProperties {

    private Boolean enabled = false;
    private boolean hnrEnabled;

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
}
