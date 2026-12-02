package it.eng.connector.dcp;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when either connector DCP module is enabled.
 */
public class DcpModuleEnabledCondition implements Condition {

    /**
     * Evaluates whether the Holder or Verifier module is enabled.
     *
     * @param context the condition context
     * @param metadata the annotated type metadata
     * @return {@code true} when at least one DCP module is enabled
     */
    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        Environment environment = context.getEnvironment();
        boolean holderEnabled = environment.getProperty("dcp.holder.enabled", Boolean.class, true);
        boolean verifierEnabled = environment.getProperty("dcp.verifier.enabled", Boolean.class, true);
        return holderEnabled || verifierEnabled;
    }
}
