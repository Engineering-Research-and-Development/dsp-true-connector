package it.eng.dcp.common.security;

import it.eng.dcp.common.participant.FixedParticipantContextResolver;
import it.eng.dcp.common.participant.ParticipantContext;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantContextResolver;
import it.eng.dcp.common.participant.ParticipantState;
import it.eng.dcp.common.participant.SigningKeyReference;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.error.ErrorMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Minimal host for the default security tests: web MVC, Spring Security auto-configuration and the DCP default
 * security configuration, with one endpoint answering 200 on every path so that only security decides.
 *
 * <p>The Self-Issued ID Token verifier is registered only with {@code test.verifier.enabled=true}.
 */
@SpringBootConfiguration
@ImportAutoConfiguration({
        DispatcherServletAutoConfiguration.class,
        WebMvcAutoConfiguration.class,
        HttpMessageConvertersAutoConfiguration.class,
        ErrorMvcAutoConfiguration.class,
        SecurityAutoConfiguration.class,
        UserDetailsServiceAutoConfiguration.class,
        SecurityFilterAutoConfiguration.class,
        DcpDefaultSecurityConfiguration.class})
@Import(DcpSecurityTestHost.EverythingController.class)
class DcpSecurityTestHost {

    static final String VALID_TOKEN = "valid-self-issued-id-token";

    private static final ParticipantContext PARTICIPANT = new ParticipantContext("default", "did:web:host",
            new SigningKeyReference("eckey.p12", "alias"), List.of(), Map.of(), null, ParticipantState.ENABLED);

    @Bean
    ParticipantContextResolver testParticipantResolver() {
        return new FixedParticipantContextResolver("default");
    }

    @Bean
    ParticipantContextProvider testParticipantProvider() {
        return id -> "default".equals(id) ? Optional.of(PARTICIPANT) : Optional.empty();
    }

    @Bean
    @ConditionalOnProperty(name = "test.verifier.enabled", havingValue = "true")
    DcpCallerVerifier testCallerVerifier() {
        return (token, participant) -> {
            if (!VALID_TOKEN.equals(token)) {
                throw new SecurityException("invalid token");
            }
            return new DcpCaller("did:web:caller", participant, Map.of(), List.of());
        };
    }

    @RestController
    @RequestMapping("/**")
    static class EverythingController {

        @RequestMapping
        String ok() {
            return "ok";
        }
    }
}
