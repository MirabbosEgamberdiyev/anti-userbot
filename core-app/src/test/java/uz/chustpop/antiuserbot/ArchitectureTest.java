package uz.chustpop.antiuserbot;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ArchitectureTest {

    private static final List<String> MODULES =
            List.of(
                    "monitoring",
                    "classification",
                    "externalsource",
                    "detection",
                    "alerting",
                    "moderation",
                    "admin");

    private static JavaClasses importedClasses;

    @BeforeAll
    static void importProductionClasses() {
        importedClasses =
                new ClassFileImporter()
                        .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("uz.chustpop.antiuserbot");
    }

    @Test
    void domainMustNotDependOnFrameworksOrOuterLayers() {
        noClasses()
                .that()
                .resideInAPackage("..domain..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework..",
                        "jakarta.persistence..",
                        "com.fasterxml.jackson..",
                        "..application..",
                        "..adapter..")
                .check(importedClasses);
    }

    @Test
    void applicationMustNotDependOnAdaptersOrJpa() {
        noClasses()
                .that()
                .resideInAPackage("..application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("..adapter..", "jakarta.persistence..")
                .check(importedClasses);
    }

    @Test
    void noForbiddenManagerHelperOrUtilClassNames() {
        noClasses()
                .should()
                .haveSimpleNameEndingWith("Manager")
                .orShould()
                .haveSimpleNameEndingWith("Helper")
                .orShould()
                .haveSimpleNameEndingWith("Util")
                .orShould()
                .haveSimpleNameEndingWith("Utils")
                .check(importedClasses);
    }

    @Test
    void noFieldInjectionAllowed() {
        noFields().should().beAnnotatedWith(Autowired.class).check(importedClasses);
    }

    @Test
    void controllersMustResideInAdapterIn() {
        classes()
                .that()
                .haveSimpleNameEndingWith("Controller")
                .should()
                .resideInAPackage("..adapter.in..")
                .check(importedClasses);
    }

    @Test
    void modulesMustBeFreeOfCycles() {
        slices().matching("uz.chustpop.antiuserbot.(*)..")
                .should()
                .beFreeOfCycles()
                .check(importedClasses);
    }

    @Test
    void modulesCommunicateOnlyViaPortsInAndDomainEvents() {
        for (String module : MODULES) {
            String[] forbidden =
                    MODULES.stream()
                            .filter(m -> !m.equals(module))
                            .flatMap(
                                    m ->
                                            java.util.stream.Stream.of(
                                                    ".." + m + ".adapter..",
                                                    ".." + m + ".application.usecase..",
                                                    ".." + m + ".application.port.out.."))
                            .toArray(String[]::new);

            noClasses()
                    .that()
                    .resideInAPackage(".." + module + "..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(forbidden)
                    .check(importedClasses);
        }
    }
}
