package com.qflow.gateway;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.server.WebFilter;

/** Enforces the Gateway structure, dependency, and naming rules in java-service-structure.md. */
class ArchitectureTest {

    private static final String ROOT = "com.qflow.gateway";
    private static final String ROUTING = ROOT + ".routing..";
    private static final String FILTER = ROOT + ".filter..";
    private static final String SECURITY = ROOT + ".security..";
    private static final String ERROR = ROOT + ".error..";
    private static final String OBSERVABILITY = ROOT + ".observability..";
    private static final String CONFIG = ROOT + ".config..";

    private static final JavaClasses CLASSES =
            new ClassFileImporter()
                    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                    .importPackages(ROOT);

    @Test
    void classesResideInStandardPackages() {
        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .doNotHaveFullyQualifiedName(GatewayApplication.class.getName())
                .should()
                .resideInAnyPackage(ROUTING, FILTER, SECURITY, ERROR, OBSERVABILITY, CONFIG)
                .check(CLASSES);
    }

    @Test
    void observabilityDependsOnNoOtherGatewayPackage() {
        noClasses()
                .that()
                .resideInAPackage(OBSERVABILITY)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROUTING, FILTER, SECURITY, ERROR, CONFIG)
                .check(CLASSES);
    }

    @Test
    void securityDoesNotDependOnRequestHandling() {
        noClasses()
                .that()
                .resideInAPackage(SECURITY)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROUTING, FILTER, ERROR)
                .allowEmptyShould(true)
                .check(CLASSES);
    }

    @Test
    void filtersSignalErrorsInsteadOfRenderingThem() {
        noClasses()
                .that()
                .resideInAPackage(FILTER)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROUTING, ERROR)
                .check(CLASSES);
    }

    @Test
    void errorDoesNotDependOnRoutingFiltersOrConfig() {
        noClasses()
                .that()
                .resideInAPackage(ERROR)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROUTING, FILTER, CONFIG)
                .check(CLASSES);
    }

    @Test
    void filtersFollowPackageAndNaming() {
        classes()
                .that()
                .areAssignableTo(GlobalFilter.class)
                .or()
                .areAssignableTo(GatewayFilter.class)
                .should()
                .resideInAPackage(FILTER)
                .andShould()
                .haveSimpleNameEndingWith("Filter")
                .check(CLASSES);

        classes()
                .that()
                .areAssignableTo(WebFilter.class)
                .should()
                .resideInAnyPackage(FILTER, OBSERVABILITY)
                .andShould()
                .haveSimpleNameEndingWith("Filter")
                .check(CLASSES);
    }

    @Test
    void exceptionHandlersResideInErrorAndCarryServiceName() {
        classes()
                .that()
                .areAssignableTo(ErrorWebExceptionHandler.class)
                .should()
                .resideInAPackage(ERROR)
                .andShould()
                .haveNameMatching(".*\\.Gateway[^.]*ExceptionHandler")
                .check(CLASSES);
    }

    @Test
    void observabilityFiltersCarryServiceName() {
        classes()
                .that()
                .areAssignableTo(WebFilter.class)
                .and()
                .resideInAPackage(OBSERVABILITY)
                .should()
                .haveSimpleNameStartingWith("Gateway")
                .check(CLASSES);
    }

    @Test
    void configurationClassesResideInConfigAndFollowNaming() {
        classes()
                .that()
                .areAnnotatedWith(Configuration.class)
                .should()
                .resideInAPackage(CONFIG)
                .andShould()
                .haveSimpleNameEndingWith("Config")
                .allowEmptyShould(true)
                .check(CLASSES);

        classes()
                .that()
                .areAnnotatedWith(ConfigurationProperties.class)
                .should()
                .resideInAPackage(CONFIG)
                .andShould()
                .haveSimpleNameEndingWith("Properties")
                .allowEmptyShould(true)
                .check(CLASSES);
    }
}
