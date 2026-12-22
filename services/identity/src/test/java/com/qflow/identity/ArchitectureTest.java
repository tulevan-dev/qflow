package com.qflow.identity;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.type;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.qflow.identity.application.port.JwksProvider;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

/**
 * Enforces the structure, dependency, naming, and visibility rules in java-service-structure.md.
 */
class ArchitectureTest {

    private static final String ROOT = "com.qflow.identity";
    private static final String API = ROOT + ".api..";
    private static final String API_ERROR = ROOT + ".api.error..";
    private static final String APPLICATION = ROOT + ".application..";
    private static final String APPLICATION_USECASE = ROOT + ".application.usecase..";
    private static final String APPLICATION_PORT = ROOT + ".application.port..";
    private static final String APPLICATION_RESULT = ROOT + ".application.result..";
    private static final String DOMAIN = ROOT + ".domain..";
    private static final String DOMAIN_EXCEPTION = ROOT + ".domain.exception..";
    private static final String INFRASTRUCTURE = ROOT + ".infrastructure..";
    private static final String INFRASTRUCTURE_PERSISTENCE = ROOT + ".infrastructure.persistence..";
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
                        "jakarta..",
                        "org.hibernate..",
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

    @Test
    void apiMayOnlyUseReadOnlyPorts() {
        noClasses()
                .that()
                .resideInAPackage(API)
                .should()
                .dependOnClassesThat(
                        resideInAPackage(APPLICATION_PORT).and(not(type(JwksProvider.class))))
                .check(CLASSES);
    }

    @Test
    void classesResideInStandardPackages() {
        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .doNotHaveFullyQualifiedName(IdentityApplication.class.getName())
                .should()
                .resideInAnyPackage(
                        ROOT + ".api.*..",
                        ROOT + ".application.usecase.*..",
                        APPLICATION_PORT,
                        APPLICATION_RESULT,
                        ROOT + ".domain.*..",
                        INFRASTRUCTURE_PERSISTENCE,
                        ROOT + ".infrastructure.security..",
                        ROOT + ".infrastructure.observability..",
                        ROOT + ".infrastructure.messaging..",
                        CONFIG)
                .check(CLASSES);
    }

    @Test
    void useCasePackageExposesOnlyUseCases() {
        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .resideInAPackage(APPLICATION_USECASE)
                .and()
                .arePublic()
                .should()
                .beAnnotatedWith(Service.class)
                .andShould()
                .haveSimpleNameEndingWith("UseCase")
                .check(CLASSES);

        noClasses()
                .that()
                .resideInAPackage(APPLICATION)
                .should()
                .beAnnotatedWith(Component.class)
                .check(CLASSES);
    }

    @Test
    void noFlatClassesOrSharedApiDtoPackage() {
        noClasses()
                .that()
                .areTopLevelClasses()
                .should()
                .resideInAnyPackage(
                        ROOT + ".api",
                        ROOT + ".api.dto..",
                        ROOT + ".application",
                        ROOT + ".application.usecase",
                        ROOT + ".domain")
                .check(CLASSES);
    }

    @Test
    void restControllersResideInApiAndEndWithController() {
        classes()
                .that()
                .areAnnotatedWith(RestController.class)
                .should()
                .resideInAPackage(API)
                .andShould()
                .haveSimpleNameEndingWith("Controller")
                .check(CLASSES);
    }

    @Test
    void applicationServicesFollowUseCaseAndTxConventions() {
        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .areAnnotatedWith(Service.class)
                .should()
                .resideInAPackage(APPLICATION_USECASE)
                .andShould()
                .haveNameMatching(".*(UseCase|Tx)")
                .check(CLASSES);

        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .resideInAPackage(APPLICATION_USECASE)
                .and()
                .areAnnotatedWith(Service.class)
                .and()
                .arePublic()
                .should()
                .haveSimpleNameEndingWith("UseCase")
                .check(CLASSES);

        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .resideInAPackage(APPLICATION_USECASE)
                .and()
                .haveSimpleNameEndingWith("Tx")
                .should()
                .bePackagePrivate()
                .check(CLASSES);
    }

    @Test
    void useCaseRecordsArePackagePrivateAndPublicApplicationRecordsResideInResult() {
        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .resideInAPackage(APPLICATION_USECASE)
                .and()
                .areRecords()
                .should()
                .bePackagePrivate()
                .check(CLASSES);

        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .resideInAPackage(APPLICATION)
                .and()
                .areRecords()
                .and()
                .arePublic()
                .should()
                .resideInAPackage(APPLICATION_RESULT)
                .check(CLASSES);
    }

    @Test
    void outboundPortsResideInApplicationPortWithoutIPrefix() {
        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .resideInAPackage(APPLICATION)
                .and()
                .areInterfaces()
                .should()
                .resideInAPackage(APPLICATION_PORT)
                .andShould()
                .haveNameNotMatching(".*\\.I[A-Z][^.]*")
                .check(CLASSES);
    }

    @Test
    void domainExceptionsAndRepositoriesFollowConventions() {
        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .resideInAPackage(DOMAIN)
                .and()
                .areAssignableTo(Throwable.class)
                .should()
                .resideInAPackage(DOMAIN_EXCEPTION)
                .andShould()
                .beAssignableTo(RuntimeException.class)
                .andShould()
                .haveSimpleNameEndingWith("Exception")
                .check(CLASSES);

        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .resideInAPackage(DOMAIN_EXCEPTION)
                .should()
                .beAssignableTo(RuntimeException.class)
                .andShould()
                .haveSimpleNameEndingWith("Exception")
                .check(CLASSES);

        classes()
                .that()
                .areTopLevelClasses()
                .and()
                .resideInAPackage(DOMAIN)
                .and()
                .areInterfaces()
                .should()
                .resideOutsideOfPackage(DOMAIN_EXCEPTION)
                .andShould()
                .haveSimpleNameEndingWith("Repository")
                .check(CLASSES);
    }

    @Test
    void persistenceEntitiesAndAdaptersFollowConventions() {
        classes()
                .that()
                .areAnnotatedWith(Entity.class)
                .should()
                .resideInAPackage(INFRASTRUCTURE_PERSISTENCE)
                .andShould()
                .haveSimpleNameEndingWith("Entity")
                .check(CLASSES);

        classes()
                .that()
                .areAnnotatedWith(Repository.class)
                .should()
                .resideInAPackage(INFRASTRUCTURE_PERSISTENCE)
                .andShould()
                .haveNameMatching(".*\\.(Jpa|Jdbc)[^.]*Repository")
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
                .check(CLASSES);

        classes()
                .that()
                .areAnnotatedWith(ConfigurationProperties.class)
                .should()
                .resideInAPackage(CONFIG)
                .andShould()
                .haveSimpleNameEndingWith("Properties")
                .check(CLASSES);
    }
}
