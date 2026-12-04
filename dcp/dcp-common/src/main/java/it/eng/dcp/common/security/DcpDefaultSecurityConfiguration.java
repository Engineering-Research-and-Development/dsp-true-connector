package it.eng.dcp.common.security;

import it.eng.dcp.common.config.DcpProperties;
import it.eng.dcp.common.participant.ParticipantContextProvider;
import it.eng.dcp.common.participant.ParticipantContextResolver;
import it.eng.dcp.common.security.DcpEndpointGroups.AdministrationEndpoint;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.www.BasicAuthenticationEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Default security of a standalone DCP application, registered only when the host defines no
 * {@link SecurityFilterChain}.
 *
 * <p>A host with its own security, such as the connector, gets none of these beans. Otherwise four ordered
 * chains are registered, all stateless, over the endpoint groups of {@link DcpEndpointGroups}:
 * <ol>
 *   <li>The public chain permits the public endpoints (the DID documents, the status lists), {@code /actuator/health}
 *       and the {@code /error} dispatch. It comes first because a public endpoint can sit below a protocol or
 *       administration path.</li>
 *   <li>The administration chain requires HTTP Basic authentication of a user from {@code dcp.admin.users[n]}
 *       with the authority of the endpoint ({@link DcpAuthorities}). No credentials or wrong ones answer 401, a
 *       user without the authority 403. With no user configured every administration request gets 401
 *       (fail closed).</li>
 *   <li>The protocol chain authenticates a Self-Issued ID Token with the {@link DcpAuthenticationFilter}, through
 *       the host's {@link DcpCallerVerifier}, when {@code dcp.security.protocol-authentication.enabled=true}: a
 *       missing or invalid token gets 401. By default the chain lets protocol requests through and each endpoint
 *       validates the token itself, as the standalone Issuer and the Credential Service do.</li>
 *   <li>Every other path is denied.</li>
 * </ol>
 */
@Slf4j
@AutoConfiguration(
        before = {SecurityAutoConfiguration.class, UserDetailsServiceAutoConfiguration.class},
        beforeName = "org.springframework.boot.actuate.autoconfigure.security.servlet.ManagementWebSecurityAutoConfiguration")
@ConditionalOnClass(SecurityFilterChain.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnMissingBean(SecurityFilterChain.class)
@EnableWebSecurity
@EnableConfigurationProperties({DcpProperties.class, DcpAdminProperties.class, DcpSecurityProperties.class})
public class DcpDefaultSecurityConfiguration {

    private static final String BASIC_REALM = "dcp-admin";

    private static final String HEALTH_PATH = "/actuator/health";

    private static final String HEALTH_PATTERN = HEALTH_PATH + "/**";

    private static final String ERROR_PATH = "/error";

    private static final String ADMINISTRATION_NAMESPACE = "/api/**";

    /**
     * Password encoder of the administration users, accepting every {@code DelegatingPasswordEncoder} format.
     *
     * @return the delegating password encoder
     */
    @Bean
    public PasswordEncoder dcpAdminPasswordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /**
     * In-memory store of the administration users from {@code dcp.admin.users[n]}.
     *
     * <p>Defining this bean also stops Spring Boot from creating its default user with a generated password.
     *
     * @param adminProperties the configured administration users
     * @param dcpAdminPasswordEncoder encoder used to check the configured password format
     * @return the user details service of the administration chain
     */
    @Bean
    public UserDetailsService dcpAdminUserDetailsService(DcpAdminProperties adminProperties,
                                                         PasswordEncoder dcpAdminPasswordEncoder) {
        List<DcpAdminProperties.AdminUser> users = Objects.requireNonNullElse(adminProperties.getUsers(), List.of());
        if (users.isEmpty()) {
            log.warn("No DCP administration user configured (dcp.admin.users): every administration request is denied");
        } else {
            log.info("DCP administration API: {} user(s) configured", users.size());
        }
        return DcpAdminUsers.buildUserDetailsManager(users, dcpAdminPasswordEncoder);
    }

    /**
     * Chain of the public endpoints: permitted without credentials.
     *
     * @param http the HTTP security builder
     * @param properties the DCP properties holding the base paths
     * @return the public filter chain
     * @throws Exception when the chain cannot be built
     */
    @Bean
    @Order(1)
    public SecurityFilterChain dcpPublicSecurityFilterChain(HttpSecurity http, DcpProperties properties)
            throws Exception {
        List<String> patterns = new ArrayList<>(DcpEndpointGroups.from(properties).publicPaths());
        patterns.add(HEALTH_PATH);
        patterns.add(HEALTH_PATTERN);
        patterns.add(ERROR_PATH);
        List<RequestMatcher> matchers = new ArrayList<>();
        for (String pattern : patterns) {
            // A participant-prefixed pattern must not claim the administration namespace: "api" is a reserved
            // participant ID, so /api/issuer/status/** stays an administration path
            matchers.add(pattern.startsWith("/*/") ? new AndRequestMatcher(pathMatcher(pattern), notAdministrationNamespace())
                    : pathMatcher(pattern));
        }
        matchers.add(didDocumentRequestMatcher());

        applyStatelessDefaults(http.securityMatcher(new OrRequestMatcher(matchers))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                .httpBasic(AbstractHttpConfigurer::disable));
        return http.build();
    }

    /**
     * Chain of the administration endpoints: HTTP Basic and the authority of each endpoint.
     *
     * @param http the HTTP security builder
     * @param properties the DCP properties holding the base paths
     * @param dcpAdminUserDetailsService the administration users
     * @param dcpAdminPasswordEncoder the password encoder of the administration users
     * @return the administration filter chain
     * @throws Exception when the chain cannot be built
     */
    @Bean
    @Order(2)
    public SecurityFilterChain dcpAdminSecurityFilterChain(HttpSecurity http, DcpProperties properties,
                                                           UserDetailsService dcpAdminUserDetailsService,
                                                           PasswordEncoder dcpAdminPasswordEncoder) throws Exception {
        DcpEndpointGroups groups = DcpEndpointGroups.from(properties);
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(dcpAdminUserDetailsService);
        provider.setPasswordEncoder(dcpAdminPasswordEncoder);
        AuthenticationManager authenticationManager = new ProviderManager(provider);

        BasicAuthenticationEntryPoint entryPoint = new BasicAuthenticationEntryPoint();
        entryPoint.setRealmName(BASIC_REALM);
        entryPoint.afterPropertiesSet();

        http.securityMatcher(new OrRequestMatcher(pathMatchers(groups.administrationPaths())))
                .authenticationManager(authenticationManager)
                .authorizeHttpRequests(authorize -> {
                    for (AdministrationEndpoint endpoint : groups.administrationEndpoints()) {
                        authorize.requestMatchers(pathMatcher(endpoint.pathPattern())).hasAuthority(endpoint.authority());
                    }
                    authorize.anyRequest().denyAll();
                })
                .httpBasic(basic -> basic.realmName(BASIC_REALM).authenticationEntryPoint(entryPoint))
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entryPoint));
        applyStatelessDefaults(http);
        return http.build();
    }

    /**
     * Chain of the DCP protocol endpoints. With {@code dcp.security.protocol-authentication.enabled=true} every
     * request needs a valid Self-Issued ID Token addressed to the routed participant, checked by the
     * {@link DcpAuthenticationFilter} through the host's {@link DcpCallerVerifier}; a missing or invalid token
     * gets 401. Otherwise the chain lets requests through and each endpoint validates the token itself.
     *
     * @param http the HTTP security builder
     * @param properties the DCP properties holding the base paths
     * @param securityProperties the switches of the default chains
     * @param callerVerifier verifier of Self-Issued ID Tokens, required when protocol authentication is enabled
     * @param participantResolver resolver of the participant a request is routed to
     * @param participantProvider provider of participant contexts
     * @return the protocol filter chain
     * @throws Exception when the chain cannot be built
     * @throws IllegalStateException when protocol authentication is enabled and no verifier is available
     */
    @Bean
    @Order(3)
    public SecurityFilterChain dcpProtocolSecurityFilterChain(HttpSecurity http, DcpProperties properties,
                                                              DcpSecurityProperties securityProperties,
                                                              ObjectProvider<DcpCallerVerifier> callerVerifier,
                                                              ObjectProvider<ParticipantContextResolver> participantResolver,
                                                              ObjectProvider<ParticipantContextProvider> participantProvider)
            throws Exception {
        DcpEndpointGroups groups = DcpEndpointGroups.from(properties);
        http.securityMatcher(new OrRequestMatcher(pathMatchers(groups.protocolPaths())));

        if (securityProperties.getProtocolAuthentication().isEnabled()) {
            DcpCallerVerifier verifier = callerVerifier.getIfAvailable();
            if (verifier == null) {
                throw new IllegalStateException("dcp.security.protocol-authentication.enabled=true needs a "
                        + "DcpCallerVerifier bean");
            }
            AuthenticationEntryPoint entryPoint = new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED);
            // Created here, not as a bean, so it is not also registered as a servlet filter
            DcpAuthenticationFilter filter = new DcpAuthenticationFilter(
                    new ProviderManager(new DcpAuthenticationProvider(verifier)),
                    participantResolver.getObject(), participantProvider.getObject(), entryPoint);
            http.addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class)
                    .anonymous(AbstractHttpConfigurer::disable)
                    .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
                    .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entryPoint));
        } else {
            log.info("DCP protocol endpoints {} are not authenticated by the security chain; each endpoint "
                    + "validates the Self-Issued ID Token itself (dcp.security.protocol-authentication.enabled=false)",
                    groups.protocolPaths());
            http.authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
        }
        applyStatelessDefaults(http.httpBasic(AbstractHttpConfigurer::disable));
        return http.build();
    }

    /**
     * Chain of every other path: denied.
     *
     * @param http the HTTP security builder
     * @return the catch-all filter chain
     * @throws Exception when the chain cannot be built
     */
    @Bean
    @Order(4)
    public SecurityFilterChain dcpDefaultSecurityFilterChain(HttpSecurity http) throws Exception {
        applyStatelessDefaults(http.authorizeHttpRequests(authorize -> authorize.anyRequest().denyAll())
                .httpBasic(AbstractHttpConfigurer::disable));
        return http.build();
    }

    /**
     * Matches {@code GET} and {@code HEAD} requests for a DID document at any depth ({@code /<path>/did.json}),
     * except below {@code /actuator/}.
     *
     * @return the DID document request matcher
     */
    static RequestMatcher didDocumentRequestMatcher() {
        return request -> {
            if (!HttpMethod.GET.matches(request.getMethod()) && !HttpMethod.HEAD.matches(request.getMethod())) {
                return false;
            }
            return DcpEndpointGroups.isDidDocumentPath(pathWithinApplication(request));
        };
    }

    private static RequestMatcher notAdministrationNamespace() {
        return new NegatedRequestMatcher(pathMatcher(ADMINISTRATION_NAMESPACE));
    }

    private static void applyStatelessDefaults(HttpSecurity http) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
    }

    private static List<RequestMatcher> pathMatchers(List<String> patterns) {
        return patterns.stream().map(DcpDefaultSecurityConfiguration::pathMatcher).toList();
    }

    private static RequestMatcher pathMatcher(String pattern) {
        return PathPatternRequestMatcher.withDefaults().matcher(pattern);
    }

    private static String pathWithinApplication(HttpServletRequest request) {
        String uri = Objects.requireNonNullElse(request.getRequestURI(), "");
        String contextPath = Objects.requireNonNullElse(request.getContextPath(), "");
        return uri.startsWith(contextPath) ? uri.substring(contextPath.length()) : uri;
    }
}
