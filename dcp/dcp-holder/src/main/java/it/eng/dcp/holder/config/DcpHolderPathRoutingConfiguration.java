package it.eng.dcp.holder.config;

import it.eng.dcp.holder.rest.DcpController;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Adds the participant path prefix to Holder protocol routes in path-resolver mode.
 */
@Configuration
@ConditionalOnProperty(name = "dcp.participant.resolver", havingValue = "path")
public class DcpHolderPathRoutingConfiguration implements WebMvcConfigurer {

    /**
     * Prefixes Holder protocol mappings with the participant context ID.
     *
     * @param configurer the MVC path matching configuration
     */
    @Override
    public void configurePathMatch(PathMatchConfigurer configurer) {
        configurer.addPathPrefix("/{participantContextId}",
                handlerType -> DcpController.class.isAssignableFrom(handlerType));
    }
}
