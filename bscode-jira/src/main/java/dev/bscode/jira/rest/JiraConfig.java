package dev.bscode.jira.rest;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.osgi.service.metatype.annotations.Option;

import dev.bscode.i18n.I18n;

@ObjectClassDefinition(localization = I18n.LOCALIZATION, name = "%jira", description = "%jira.description")
@interface JiraConfig {

    /** Factory PID; no '-' (FileInstall splits file names at it). */
    String PID = "dev.bscode.jira";

    String CLOUD = "cloud";
    String DATA_CENTER = "data-center";

    @AttributeDefinition(name = "%jira.name", description = "%jira.name.description")
    String name() default "jira";

    @AttributeDefinition(name = "%jira.enabled")
    boolean enabled() default true;

    @AttributeDefinition(name = "%jira.url", description = "%jira.url.description")
    String url() default "https://your-site.atlassian.net";

    @AttributeDefinition(name = "%jira.deployment", options = {
            @Option(value = CLOUD, label = "%jira.deployment.cloud"),
            @Option(value = DATA_CENTER, label = "%jira.deployment.dc")})
    String deployment() default CLOUD;

    @AttributeDefinition(name = "%jira.email", required = false, description = "%jira.email.description")
    String email() default "";

    @AttributeDefinition(name = "%jira.token", type = AttributeType.PASSWORD, required = false,
            description = "%jira.token.description")
    String token() default "";

    @AttributeDefinition(name = "%jira.jql", description = "%jira.jql.description")
    String jql() default "assignee = currentUser() AND statusCategory != Done ORDER BY updated DESC";

    @AttributeDefinition(name = "%jira.timeout")
    int timeoutSeconds() default 30;
}
