package com.qflow.identity;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.type;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** Enforces the dependency rules in docs/architecture/java-service-structure.md, section 2. */
class ArchitectureTest {

    private static final String ROOT = "com.qflow.identity";
    private static final String API = ROOT + ".api..";
    private static final String API_ERROR = ROOT + ".api.error..";
    private static final String APPLICATION = ROOT + ".application..";
    private static final String DOMAIN = ROOT + ".domain..";
    private static final String INFRASTRUCTURE = ROOT + ".infrastructure..";
    private static final String CONFIG = ROOT + ".config..";

    private static final JavaClasses CLASSES =
            new ClassFileImporter()
                    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                    .importPackages(ROOT);

    @Test
    void domainDependsOnNoFrameworkOrOtherLayer() {
        noClasses()
                .that()
                .resideInAPackage(DOMAIN)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework..",
                        "jakarta.persistence..",
                        "tools.jackson..",
                        "com.fasterxml..",
                        API,
                        APPLICATION,
                        INFRASTRUCTURE,
                        CONFIG)
                .check(CLASSES);
    }

    @Test
    void applicationDoesNotDependOnApiOrInfrastructure() {
        noClasses()
                .that()
                .resideInAPackage(APPLICATION)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(API, INFRASTRUCTURE)
                .check(CLASSES);
    }

    @Test
    void infrastructureDoesNotDependOnApi() {
        noClasses()
                .that()
                .resideInAPackage(INFRASTRUCTURE)
                .should()
                .dependOnClassesThat()
                .resideInAPackage(API)
                .check(CLASSES);
    }

    @Test
    void apiDoesNotDependOnInfrastructure() {
        noClasses()
                .that()
                .resideInAPackage(API)
                .and()
                .resideOutsideOfPackage(API_ERROR)
                .should()
                .dependOnClassesThat()
                .resideInAPackage(INFRASTRUCTURE)
                .check(CLASSES);
    }

    @Test
    void apiErrorMayOnlyUseRequestCorrelationFromInfrastructure() {
        noClasses()
                .that()
                .resideInAPackage(API_ERROR)
                .should()
                .dependOnClassesThat(
                        resideInAPackage(INFRASTRUCTURE).and(not(type(RequestCorrelation.class))))
                .check(CLASSES);
    }

    @Test
    void apiDoesNotUseRepositories() {
        noClasses()
                .that()
                .resideInAPackage(API)
                .should()
                .dependOnClassesThat()
                .haveSimpleNameEndingWith("Repository")
                .check(CLASSES);
    }
}
