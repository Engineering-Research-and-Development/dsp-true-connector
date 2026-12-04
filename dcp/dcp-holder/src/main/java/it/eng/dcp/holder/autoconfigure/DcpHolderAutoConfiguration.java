package it.eng.dcp.holder.autoconfigure;

import it.eng.dcp.common.audit.DcpAuditProperties;
import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.config.ParticipantContextConfiguration;
import it.eng.dcp.holder.config.DCPMongoConfig;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Auto-configuration for the DCP Holder module.
 *
 * This configuration is registered using the Spring Boot auto-configuration discovery
 * mechanism. It enables the DCP properties binding, imports the Mongo configuration
 * and component-scans both `it.eng.dcp` and `it.eng.dcp.common` packages to include
 * shared services from dcp-common module.
 *
 * It is conditional on the property `dcp.enabled` (defaults to enabled).
 */
@Configuration
@ConditionalOnProperty(prefix = "dcp.holder", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties({DcpProperties.class, DcpAuditProperties.class})
@EnableAsync
@Import({DCPMongoConfig.class, ParticipantContextConfiguration.class})
@ComponentScan(basePackages = {
    "it.eng.dcp.holder",
    "it.eng.dcp.common"
}, excludeFilters = @ComponentScan.Filter(type = FilterType.CUSTOM, classes = AutoConfigurationExcludeFilter.class))
public class DcpHolderAutoConfiguration {

}

