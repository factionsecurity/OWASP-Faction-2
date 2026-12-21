package com.faction.clientportal.service;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.AppOwner;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationStatus;
import com.faction.clientportal.model.ApplicationUrl;
import com.faction.clientportal.model.Stakeholder;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.SubOrganizationRepository;
import com.faction.clientportal.model.FieldScope;
import com.faction.clientportal.model.FieldType;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.UserDefinedField;
import com.faction.clientportal.repository.EntityFieldConfigRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.dto.ApplicationImportPlanDto;
import com.faction.clientportal.exception.ImportPlanChangedException;
import com.faction.clientportal.exception.ImportRefusedException;
import com.faction.clientportal.service.lifecycle.ApplicationLockCheck;
import com.faction.clientportal.service.lifecycle.ApplicationStatusHook;
import com.faction.clientportal.service.lifecycle.UnmatchedApplications;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The CSV application sync: upsert matching, on-demand organizations and divisions, and the
 * per-row error reporting that keeps one bad line from discarding the rest of the file.
 */
@SpringBootTest
@ActiveProfiles("test")
class ApplicationCsvImportServiceTest extends TestContainersConfig {

    @Autowired private ApplicationCsvImportService service;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private SubOrganizationRepository subOrganizationRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityFieldConfigRepository entityFieldConfigRepository;
    @Autowired private EntityFieldConfigService entityFieldConfigService;
    @Autowired private SubOrganizationService subOrganizationService;
    @Autowired private PlatformTransactionManager transactionManager;

    private static final String USER_PREFIX = "csvsync-";

    /**
     * An alternate layout for the format hook: "Legacy_Name" and "Legacy_Tier" become the name and
     * a {@code legacy_tier} custom field, and every row gets a fixed region. Wired by hand rather
     * than as a test bean, so this class shares the cached application context.
     */
    private ApplicationCsvImportService withLegacyFormat() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("legacyFormat", legacyFormat());
        return new ApplicationCsvImportService(applicationRepository, organizationRepository,
                subOrganizationRepository, subOrganizationService, entityFieldConfigService, userRepository,
                beans.getBeanProvider(ApplicationCsvFormat.class),
                beans.getBeanProvider(ApplicationStatusHook.class), transactionManager);
    }

    private static ApplicationCsvFormat legacyFormat() {
        return new ApplicationCsvFormat() {
            @Override public String name() { return "Legacy export"; }

            @Override public boolean recognizes(List<String> header) {
                return header.contains("Legacy_Name");
            }

            @Override public List<UserDefinedField> customFields() {
                return List.of(UserDefinedField.builder()
                        .variableName("legacy_tier").displayName("Legacy Tier")
                        .fieldType(FieldType.STRING).build());
            }

            @Override public List<List<String>> toTemplate(List<List<String>> rows) {
                List<List<String>> out = new ArrayList<>();
                out.add(List.of("name", FIELD_COLUMN_PREFIX + "legacy_tier", "region"));
                for (List<String> row : rows.subList(1, rows.size())) {
                    out.add(List.of(row.get(0), row.get(1), "LATAM"));
                }
                return out;
            }
        };
    }

    @BeforeEach
    void setUp() {
        applicationRepository.deleteAll();
        subOrganizationRepository.deleteAll();
        organizationRepository.deleteAll();
        entityFieldConfigRepository.findByScope(FieldScope.APPLICATION)
                .ifPresent(entityFieldConfigRepository::delete);
        userRepository.deleteAll(userRepository.findAll().stream()
                .filter(u -> u.getUsername().startsWith(USER_PREFIX)).toList());
    }

    private User user(String username, String first, String last, boolean internal) {
        return userRepository.save(User.builder()
                .username(USER_PREFIX + username)
                .email(username + "@csvsync.test")
                .firstName(first)
                .lastName(last)
                .password("hashed")
                .loginOption(LoginOption.NATIVE)
                .roleIds(List.of())
                .isInternal(internal)
                .build());
    }

    private UserDefinedField field(String variable, FieldType type, String... options) {
        return UserDefinedField.builder()
                .variableName(variable).displayName(variable).fieldType(type)
                .dropdownOptions(new ArrayList<>(List.of(options))).build();
    }

    private com.faction.clientportal.dto.ApplicationImportResultDto upload(String csv) throws IOException {
        return service.importCsv(new MockMultipartFile(
                "file", "apps.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)), "admin");
    }

    @Test
    void insertsNewApplicationsWithEveryColumn() throws IOException {
        var result = upload("""
                appId,name,description,organization,subOrganization,status,region,applicationType,assessmentFrequency,ownerName,ownerEmail
                APP-1,Checkout,Customer checkout,Acme,Payments,PRODUCTION,EMEA,Web Application,Yearly,Jane Doe,jane@example.com
                """);

        assertThat(result.getProcessed()).isEqualTo(1);
        assertThat(result.getCreated()).isEqualTo(1);
        assertThat(result.getUpdated()).isZero();
        assertThat(result.getErrors()).isEmpty();

        Application app = applicationRepository.findByAppId("APP-1").orElseThrow();
        assertThat(app.getName()).isEqualTo("Checkout");
        assertThat(app.getDescription()).isEqualTo("Customer checkout");
        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.PRODUCTION);
        assertThat(app.getRegion()).isEqualTo("EMEA");
        assertThat(app.getApplicationType()).isEqualTo("Web Application");
        assertThat(app.getAssessmentFrequency()).isEqualTo("Yearly");
        assertThat(app.getOwnerName()).isEqualTo("Jane Doe");
        assertThat(app.getOwnerEmail()).isEqualTo("jane@example.com");

        Organization org = organizationRepository.findByNameIgnoreCase("Acme").orElseThrow();
        assertThat(app.getOrganizationId()).isEqualTo(org.getId());
        var division = subOrganizationRepository
                .findByOrganizationIdAndNameIgnoreCase(org.getId(), "Payments").orElseThrow();
        assertThat(app.getSubOrganizationId()).isEqualTo(division.getId());
        assertThat(result.getCreatedOrganizations()).containsExactly("Acme");
        assertThat(result.getCreatedSubOrganizations()).containsExactly("Acme / Payments");
    }

    @Test
    void updatesByAppIdEvenWhenTheNameChanged() throws IOException {
        applicationRepository.save(Application.builder()
                .appId("APP-1").name("Old Name").status(ApplicationStatus.DEVELOPMENT).build());

        var result = upload("""
                appId,name,status
                app-1,New Name,PRODUCTION
                """);

        assertThat(result.getCreated()).isZero();
        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(applicationRepository.findAll()).singleElement()
                .satisfies(app -> {
                    assertThat(app.getName()).isEqualTo("New Name");        // matched case-insensitively
                    assertThat(app.getStatus()).isEqualTo(ApplicationStatus.PRODUCTION);
                });
    }

    @Test
    void updatesByNameWhenThereIsNoAppId() throws IOException {
        applicationRepository.save(Application.builder().name("Checkout").build());

        var result = upload("""
                name,region
                checkout,APAC
                """);

        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(applicationRepository.findAll()).singleElement()
                .satisfies(app -> assertThat(app.getRegion()).isEqualTo("APAC"));
    }

    @Test
    void columnsMissingFromTheFileAreLeftAlone() throws IOException {
        applicationRepository.save(Application.builder()
                .name("Checkout").description("Keep me").region("EMEA")
                .status(ApplicationStatus.PRODUCTION).build());

        upload("""
                name,region
                Checkout,APAC
                """);

        Application app = applicationRepository.findByName("Checkout").orElseThrow();
        assertThat(app.getRegion()).isEqualTo("APAC");
        // A three-column sync file must not blank out everything it doesn't mention.
        assertThat(app.getDescription()).isEqualTo("Keep me");
        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.PRODUCTION);
    }

    @Test
    void ownerColumnsReplaceTheAppOwner() throws IOException {
        applicationRepository.save(Application.builder()
                .name("Payments").appOwner(new AppOwner("Old Owner", "old@x.test")).build());

        upload("""
                name,ownerName,ownerEmail
                Payments,Jane Doe,jane.doe@x.test
                """);

        Application app = applicationRepository.findByName("Payments").orElseThrow();
        assertThat(app.getAppOwner().getFullName()).isEqualTo("Jane Doe");
        assertThat(app.getAppOwner().getEmail()).isEqualTo("jane.doe@x.test");
        assertThat(app.getOwnerEmail()).isEqualTo("jane.doe@x.test");
    }

    @Test
    void reusesOrganizationsAndDivisionsAcrossRowsAndRuns() throws IOException {
        var first = upload("""
                name,organization,subOrganization
                Checkout,Acme,Payments
                Refunds,Acme,Payments
                Ledger,acme,payments
                """);

        assertThat(first.getCreated()).isEqualTo(3);
        assertThat(first.getCreatedOrganizations()).containsExactly("Acme");
        assertThat(first.getCreatedSubOrganizations()).containsExactly("Acme / Payments");
        assertThat(organizationRepository.findAll()).hasSize(1);
        assertThat(subOrganizationRepository.findAll()).hasSize(1);

        // A second run of the same file changes nothing structural.
        var second = upload("""
                name,organization,subOrganization
                Checkout,Acme,Payments
                """);
        assertThat(second.getUpdated()).isEqualTo(1);
        assertThat(second.getCreatedOrganizations()).isEmpty();
        assertThat(organizationRepository.findAll()).hasSize(1);
    }

    @Test
    void movingAnApplicationToAnotherOrganizationDropsTheOldDivision() throws IOException {
        upload("""
                name,organization,subOrganization
                Checkout,Acme,Payments
                """);

        upload("""
                name,organization
                Checkout,Globex
                """);

        Application app = applicationRepository.findByName("Checkout").orElseThrow();
        Organization globex = organizationRepository.findByNameIgnoreCase("Globex").orElseThrow();
        assertThat(app.getOrganizationId()).isEqualTo(globex.getId());
        // The old division belonged to Acme, so keeping it would tag Globex with Acme's structure.
        assertThat(app.getSubOrganizationId()).isNull();
    }

    @Test
    void badRowsAreReportedByLineWhileTheRestStillApply() throws IOException {
        var result = upload("""
                appId,name,status
                APP-1,Checkout,PRODUCTION
                APP-2,Broken,RETIRED
                ,,
                APP-3,Ledger,TESTING
                """);

        assertThat(result.getCreated()).isEqualTo(2);
        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getLine()).isEqualTo(3);          // header is line 1
            assertThat(error.getIdentifier()).isEqualTo("Broken");
            assertThat(error.getMessage()).contains("Unknown status 'RETIRED'");
        });
        assertThat(applicationRepository.findAll()).extracting(Application::getName)
                .containsExactlyInAnyOrder("Checkout", "Ledger");
    }

    @Test
    void aDivisionWithoutAnOrganizationIsRejected() throws IOException {
        var result = upload("""
                name,subOrganization
                Checkout,Payments
                """);

        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getErrors().get(0).getMessage()).contains("needs an organization");
        assertThat(applicationRepository.findAll()).isEmpty();
    }

    @Test
    void appIdWinsOverNameWhenBothWouldMatchDifferentApplications() throws IOException {
        applicationRepository.save(Application.builder().appId("APP-1").name("Checkout").build());
        applicationRepository.save(Application.builder().name("Refunds").build());

        var result = upload("""
                name,appId,region
                Refunds,APP-1,EMEA
                """);

        // appId is the stable identifier, so the row updates (and renames) APP-1 rather than the
        // application that merely shares the row's name.
        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(result.getCreated()).isZero();
        assertThat(applicationRepository.findByAppId("APP-1").orElseThrow())
                .satisfies(app -> {
                    assertThat(app.getName()).isEqualTo("Refunds");
                    assertThat(app.getRegion()).isEqualTo("EMEA");
                });
        assertThat(applicationRepository.findAll()).hasSize(2);
    }

    @Test
    void aNewAppIdDoesNotTakeOverAnApplicationKnownByAnotherAppId() throws IOException {
        applicationRepository.save(Application.builder().appId("APP-1").name("Payroll").region("APAC").build());

        var result = upload("""
                appId,name,region
                APP-99,Payroll,EMEA
                """);

        assertThat(result.getCreated()).isEqualTo(1);
        assertThat(result.getUpdated()).isZero();
        assertThat(applicationRepository.findByAppId("APP-1").orElseThrow().getRegion()).isEqualTo("APAC");
        assertThat(applicationRepository.findByAppId("APP-99").orElseThrow().getName()).isEqualTo("Payroll");
    }

    @Test
    void anAppIdClaimsASameNamedApplicationThatHasNoAppIdYet() throws IOException {
        applicationRepository.save(Application.builder().name("Payroll").build());

        var result = upload("""
                appId,name
                APP-7,payroll
                """);

        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(applicationRepository.findAll()).singleElement()
                .satisfies(app -> assertThat(app.getAppId()).isEqualTo("APP-7"));
    }

    @Test
    void anAmbiguousNameFailsOnlyThatRow() throws IOException {
        applicationRepository.save(Application.builder().name("Payroll").build());
        applicationRepository.save(Application.builder().name("Payroll").build());

        var result = upload("""
                name,region
                Payroll,EMEA
                Ledger,APAC
                """);

        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getCreated()).isEqualTo(1);
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getLine()).isEqualTo(2);
            assertThat(error.getMessage()).contains("matches 2 applications");
        });
    }

    @Test
    void importsTechnologiesUrlsAndStakeholders() throws IOException {
        upload("""
                name,technologies,urls,stakeholders
                Checkout,"Java; React ;PostgreSQL","https://checkout.example.com|Production Site;https://staging.example.com|Staging","Jane Doe|jane@example.com|Product Owner;Sam Lee|sam@example.com|Security Champion"
                """);

        Application app = applicationRepository.findByName("Checkout").orElseThrow();
        assertThat(app.getTechnologies()).containsExactly("Java", "React", "PostgreSQL");
        assertThat(app.getUrls()).extracting(ApplicationUrl::getUrl, ApplicationUrl::getTitle)
                .containsExactly(
                        tuple("https://checkout.example.com", "Production Site"),
                        tuple("https://staging.example.com", "Staging"));
        assertThat(app.getStakeHolders())
                .extracting(Stakeholder::getName, Stakeholder::getEmail, Stakeholder::getRole)
                .containsExactly(
                        tuple("Jane Doe", "jane@example.com", "Product Owner"),
                        tuple("Sam Lee", "sam@example.com", "Security Champion"));
    }

    @Test
    void aUrlWithoutATitleKeepsNoTitleAndPartialStakeholdersAreAllowed() throws IOException {
        upload("""
                name,urls,stakeholders
                Checkout,https://checkout.example.com,Jane Doe
                """);

        Application app = applicationRepository.findByName("Checkout").orElseThrow();
        assertThat(app.getUrls()).singleElement()
                .satisfies(url -> assertThat(url.getTitle()).isNull());
        assertThat(app.getStakeHolders()).singleElement().satisfies(person -> {
            assertThat(person.getName()).isEqualTo("Jane Doe");
            assertThat(person.getEmail()).isNull();
            assertThat(person.getRole()).isNull();
        });
    }

    @Test
    void urls_EntryWithoutATitleIsAccepted() throws IOException {
        upload("""
                name,urls
                Checkout,billing01;https://a.example.com|Site
                """);

        Application app = applicationRepository.findByName("Checkout").orElseThrow();
        assertThat(app.getUrls()).extracting(ApplicationUrl::getUrl, ApplicationUrl::getTitle)
                .containsExactly(tuple("billing01", null), tuple("https://a.example.com", "Site"));
    }

    @Test
    void urls_FirstEntryInTheCellIsThePrimary() throws IOException {
        upload("""
                name,urls
                Checkout,billing01;https://a.example.com|Site
                """);

        Application app = applicationRepository.findByName("Checkout").orElseThrow();
        assertThat(app.getUrls()).extracting(ApplicationUrl::getUrl, ApplicationUrl::isPrimary)
                .containsExactly(tuple("billing01", true), tuple("https://a.example.com", false));
    }

    @Test
    void urls_ReuploadInADifferentOrderMovesThePrimary() throws IOException {
        upload("""
                name,urls
                Checkout,billing01;https://a.example.com|Site
                """);
        upload("""
                name,urls
                Checkout,https://a.example.com|Site;billing01
                """);

        Application app = applicationRepository.findByName("Checkout").orElseThrow();
        assertThat(app.getUrls()).extracting(ApplicationUrl::getUrl, ApplicationUrl::isPrimary)
                .containsExactly(tuple("https://a.example.com", true), tuple("billing01", false));
    }

    @Test
    void urls_AnInvalidEntryIsARowError() throws IOException {
        upload("""
                name,urls
                Checkout,billing01
                """);

        var result = upload("""
                name,urls
                Checkout,ftp://x
                """);

        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getErrors().get(0).getMessage()).contains("ftp://x");
        assertThat(applicationRepository.findByName("Checkout").orElseThrow().getUrls())
                .extracting(ApplicationUrl::getUrl).containsExactly("billing01");
    }

    @Test
    void urls_AnEntryAlreadyStoredPassesButANewInvalidOneFails() throws IOException {
        upload("""
                name,urls
                Checkout,billing01
                """);
        Application stored = applicationRepository.findByName("Checkout").orElseThrow();
        // As an entry saved under an older rule would be held.
        stored.setUrls(new ArrayList<>(List.of(new ApplicationUrl("ssh://old", null, true))));
        applicationRepository.save(stored);

        var kept = upload("""
                name,urls
                Checkout,ssh://old;billing01
                """);
        assertThat(kept.getFailed()).isZero();
        assertThat(applicationRepository.findByName("Checkout").orElseThrow().getUrls())
                .extracting(ApplicationUrl::getUrl).containsExactly("ssh://old", "billing01");

        var rejected = upload("""
                name,urls
                Checkout,ssh://old;ssh://new
                """);
        assertThat(rejected.getFailed()).isEqualTo(1);
        assertThat(rejected.getErrors().get(0).getMessage()).contains("ssh://new");
    }

    @Test
    void listCellsReplaceTheWholeListAndAreLeftAloneWhenAbsent() throws IOException {
        upload("""
                name,technologies
                Checkout,Java;React
                """);

        // Present and filled: the cell is the list, so React is gone.
        upload("""
                name,technologies
                Checkout,Go
                """);
        assertThat(applicationRepository.findByName("Checkout").orElseThrow().getTechnologies())
                .containsExactly("Go");

        // Column absent entirely: untouched.
        upload("""
                name,region
                Checkout,EMEA
                """);
        assertThat(applicationRepository.findByName("Checkout").orElseThrow().getTechnologies())
                .containsExactly("Go");
    }

    @Test
    void anEntryMissingItsRequiredPartIsRejected() throws IOException {
        var result = upload("""
                name,urls
                Checkout,|Production Site
                """);
        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getErrors().get(0).getMessage()).contains("has no address");

        result = upload("""
                name,stakeholders
                Checkout,|jane@example.com|Product Owner
                """);
        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getErrors().get(0).getMessage()).contains("has no name");
    }

    @Test
    void quotedFieldsKeepTheirCommasAndQuotes() throws IOException {
        upload("""
                name,description
                "Checkout, EU","He said ""hello"", loudly"
                """);

        assertThat(applicationRepository.findAll()).singleElement().satisfies(app -> {
            assertThat(app.getName()).isEqualTo("Checkout, EU");
            assertThat(app.getDescription()).isEqualTo("He said \"hello\", loudly");
        });
    }

    @Test
    void headersAreCaseInsensitiveAndUnknownColumnsAreRejected() throws IOException {
        upload("""
                Name,ORGANIZATION
                Checkout,Acme
                """);
        assertThat(applicationRepository.findByName("Checkout")).isPresent();

        assertThatThrownBy(() -> upload("""
                name,widgets
                Checkout,3
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown column(s): widgets");
    }

    @Test
    void aFileWithNothingToMatchOnIsRejected() throws IOException {
        assertThatThrownBy(() -> upload("""
                description,region
                Something,EMEA
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("needs a 'name' or 'appId' column");

        assertThatThrownBy(() -> upload(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No CSV file was uploaded");
    }

    @Test
    void theTemplateRoundTripsThroughTheImporter() throws IOException {
        var result = upload(service.template());

        assertThat(result.getProcessed()).isEqualTo(1);
        assertThat(result.getCreated()).isEqualTo(1);
        assertThat(result.getErrors()).isEmpty();
        assertThat(applicationRepository.findByAppId("APP-001")).isPresent();
    }
    // ── Remediation owner ────────────────────────────────────────────────────

    @Test
    void remediationOwnerMatchesInternalUserByEmailUsernameOrName() throws IOException {
        User priya = user("priya", "Priya", "Raman", true);
        User tom = user("tom", "Tom", "Okafor", true);
        User ana = user("ana", "Ana", "Silva", true);

        var result = upload("""
                name,remediationOwner
                By Email,PRIYA@csvsync.test
                By Username,csvsync-tom
                By Name,"Silva, Ana"
                """);

        assertThat(result.getWarnings()).isEmpty();
        assertThat(applicationRepository.findByNameIgnoreCase("By Email").orElseThrow().getRemediationOwnerId())
                .isEqualTo(priya.getId());
        assertThat(applicationRepository.findByNameIgnoreCase("By Username").orElseThrow().getRemediationOwnerId())
                .isEqualTo(tom.getId());
        assertThat(applicationRepository.findByNameIgnoreCase("By Name").orElseThrow().getRemediationOwnerId())
                .isEqualTo(ana.getId());
    }

    @Test
    void unmatchedOrExternalRemediationOwnerIsAWarningNotAFailure() throws IOException {
        user("client", "Casey", "Client", false);
        user("twin1", "Sam", "Lee", true);
        user("twin2", "Sam", "Lee", true);

        var result = upload("""
                name,remediationOwner
                External,client@csvsync.test
                Nobody,ghost@csvsync.test
                Ambiguous,Sam Lee
                """);

        // Every row is still written; the owner is just left unset.
        assertThat(result.getCreated()).isEqualTo(3);
        assertThat(result.getFailed()).isZero();
        assertThat(result.getWarnings())
                .extracting(e -> e.getLine(), e -> e.getIdentifier())
                .containsExactly(tuple(2, "External"), tuple(3, "Nobody"), tuple(4, "Ambiguous"));
        assertThat(result.getWarnings().get(2).getMessage()).contains("matches 2 internal users");
        assertThat(applicationRepository.findByNameIgnoreCase("External").orElseThrow().getRemediationOwnerId())
                .isNull();
    }

    // ── Custom field columns ─────────────────────────────────────────────────

    @Test
    void fieldColumnsSetCustomFieldsAndDropdownsTakeTheOptionSpelling() throws IOException {
        List<UserDefinedField> defs = entityFieldConfigService.ensureFields(FieldScope.APPLICATION,
                List.of(field("tier", FieldType.STRING),
                        field("lifecycle", FieldType.DROPDOWN, "Operational", "Draft")), "admin");
        String tierId = defs.get(0).getId();
        String lifecycleId = defs.get(1).getId();

        var result = upload("""
                name,field:tier,field:lifecycle
                Checkout,Tier 1,OPERATIONAL
                Billing,Tier 2,Retired
                """);

        assertThat(result.getCreated()).isEqualTo(1);
        assertThat(result.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getLine()).isEqualTo(3);
            assertThat(e.getMessage()).contains("'Retired' is not an option for lifecycle");
        });
        Application app = applicationRepository.findByNameIgnoreCase("Checkout").orElseThrow();
        assertThat(app.getFieldValues())
                .containsEntry(tierId, "Tier 1")
                .containsEntry(lifecycleId, "Operational");
    }

    @Test
    void unknownCustomFieldColumnRejectsTheFile() {
        assertThatThrownBy(() -> upload("""
                name,field:nope
                Checkout,x
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown application custom field(s): nope");
    }

    // ── Alternate formats ────────────────────────────────────────────────────

    private com.faction.clientportal.dto.ApplicationImportResultDto uploadLegacy(String csv) throws IOException {
        return withLegacyFormat().importCsv(new MockMultipartFile(
                "file", "apps.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)), "admin");
    }

    @Test
    void recognizedFormatIsTranslatedAndCreatesItsCustomFields() throws IOException {
        var result = uploadLegacy("""
                Legacy_Name,Legacy_Tier
                Payroll,Gold
                """);

        assertThat(result.getFormat()).isEqualTo("Legacy export");
        assertThat(result.getCreated()).isEqualTo(1);
        UserDefinedField tier = entityFieldConfigService.getFieldDefinitions(FieldScope.APPLICATION).stream()
                .filter(f -> f.getVariableName().equals("legacy_tier")).findFirst().orElseThrow();
        Application app = applicationRepository.findByNameIgnoreCase("Payroll").orElseThrow();
        assertThat(app.getRegion()).isEqualTo("LATAM");
        assertThat(app.getFieldValues()).containsEntry(tier.getId(), "Gold");

        // A second upload reuses the field rather than adding another.
        uploadLegacy("""
                Legacy_Name,Legacy_Tier
                Payroll,Silver
                """);
        assertThat(entityFieldConfigService.getFieldDefinitions(FieldScope.APPLICATION)).hasSize(1);
    }

    @Test
    void templateUploadReportsNoFormat() throws IOException {
        var result = upload("""
                name
                Checkout
                """);
        assertThat(result.getFormat()).isNull();
    }

    /** A format whose rows are "name,status" and whose hook resolves the owner itself. */
    private ApplicationCsvImportService withProvisioningFormat(AtomicInteger calls, String ownerId) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("provisioningFormat", new ApplicationCsvFormat() {
            @Override public String name() { return "Provisioning export"; }

            @Override public boolean recognizes(List<String> header) {
                return header.contains("Prov_Name");
            }

            @Override public List<List<String>> toTemplate(List<List<String>> rows) {
                List<List<String>> out = new ArrayList<>();
                out.add(List.of("name", "status"));
                for (List<String> row : rows.subList(1, rows.size())) {
                    out.add(List.of(row.get(0), row.get(1)));
                }
                return out;
            }

            @Override public String provisionOwners(RowValues row, int line,
                    com.faction.clientportal.dto.ApplicationImportResultDto result) {
                calls.incrementAndGet();
                result.addCreatedInternalUser("x");
                return ownerId;
            }
        });
        return new ApplicationCsvImportService(applicationRepository, organizationRepository,
                subOrganizationRepository, subOrganizationService, entityFieldConfigService, userRepository,
                beans.getBeanProvider(ApplicationCsvFormat.class),
                beans.getBeanProvider(ApplicationStatusHook.class), transactionManager);
    }

    private com.faction.clientportal.dto.ApplicationImportResultDto uploadProvisioning(
            ApplicationCsvImportService svc, String csv) throws IOException {
        return svc.importCsv(new MockMultipartFile(
                "file", "apps.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)), "admin");
    }

    @Test
    void aFormatCanResolveTheRemediationOwnerItself() throws IOException {
        User owner = user("provowner", "Pro", "Vowner", true);
        AtomicInteger calls = new AtomicInteger();

        var result = uploadProvisioning(withProvisioningFormat(calls, owner.getId()), """
                Prov_Name,Prov_Status
                Payroll,PRODUCTION
                """);

        assertThat(result.getCreated()).isEqualTo(1);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(applicationRepository.findByNameIgnoreCase("Payroll").orElseThrow().getRemediationOwnerId())
                .isEqualTo(owner.getId());
        assertThat(result.getCreatedInternalUsers()).containsExactly("x");
    }

    @Test
    void provisioningIsSkippedForARowThatFails() throws IOException {
        User owner = user("provowner", "Pro", "Vowner", true);
        AtomicInteger calls = new AtomicInteger();

        var result = uploadProvisioning(withProvisioningFormat(calls, owner.getId()), """
                Prov_Name,Prov_Status
                Payroll,NOPE
                """);

        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(calls.get()).isZero();
        assertThat(result.getCreatedInternalUsers()).isEmpty();
    }

    /** Rows are "name,tier[,status]"; the format declares Application Tier as an open dropdown. */
    private ApplicationCsvImportService withOpenDropdownFormat() {
        return withOpenDropdownFormat(false);
    }

    /** With {@code failAfterFields}, provisioning throws: after custom fields are applied, before save. */
    private ApplicationCsvImportService withOpenDropdownFormat(boolean failAfterFields) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("openFormat", new ApplicationCsvFormat() {
            @Override public String name() { return "Open dropdown export"; }

            @Override public boolean recognizes(List<String> header) {
                return header.contains("Open_Name");
            }

            @Override public List<UserDefinedField> openDropdowns() {
                return List.of(UserDefinedField.builder()
                        .variableName("application_tier").displayName("Application Tier")
                        .fieldType(FieldType.DROPDOWN).build());
            }

            @Override public List<List<String>> toTemplate(List<List<String>> rows) {
                List<List<String>> out = new ArrayList<>();
                out.add(List.of("name", FIELD_COLUMN_PREFIX + "application_tier", "status"));
                for (List<String> row : rows.subList(1, rows.size())) {
                    out.add(List.of(row.get(0), row.get(1), row.size() > 2 ? row.get(2) : ""));
                }
                return out;
            }

            @Override public String provisionOwners(RowValues row, int line,
                    com.faction.clientportal.dto.ApplicationImportResultDto result) {
                if (failAfterFields) {
                    throw new IllegalArgumentException("owner provisioning failed");
                }
                return null;
            }
        });
        return new ApplicationCsvImportService(applicationRepository, organizationRepository,
                subOrganizationRepository, subOrganizationService, entityFieldConfigService, userRepository,
                beans.getBeanProvider(ApplicationCsvFormat.class),
                beans.getBeanProvider(ApplicationStatusHook.class), transactionManager);
    }

    private com.faction.clientportal.dto.ApplicationImportResultDto uploadOpen(String csv) throws IOException {
        return withOpenDropdownFormat().importCsv(new MockMultipartFile(
                "file", "apps.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)), "admin");
    }

    private UserDefinedField storedField(String displayName) {
        return entityFieldConfigService.getFieldDefinitions(FieldScope.APPLICATION).stream()
                .filter(f -> f.getDisplayName().equalsIgnoreCase(displayName)).findFirst().orElseThrow();
    }

    private UserDefinedField addField(UserDefinedField field) {
        return entityFieldConfigService.ensureFields(FieldScope.APPLICATION, List.of(field), "admin").stream()
                .filter(f -> f.getVariableName().equals(field.getVariableName())).findFirst().orElseThrow();
    }

    @Test
    void titleCaseCapitalizesEveryWord() {
        assertThat(ApplicationCsvImportService.titleCase("  gold   TIER ")).isEqualTo("Gold Tier");
    }

    @Test
    void anOpenDropdownIsCreatedWhenMissing() throws IOException {
        uploadOpen("""
                Open_Name,Open_Tier
                Payroll,tier 1
                """);

        UserDefinedField tier = storedField("Application Tier");
        assertThat(tier.getFieldType()).isEqualTo(FieldType.DROPDOWN);
        assertThat(tier.getDropdownOptions()).containsExactly("Tier 1");
        assertThat(applicationRepository.findByNameIgnoreCase("Payroll").orElseThrow().getFieldValues())
                .containsEntry(tier.getId(), "Tier 1");
    }

    @Test
    void anOpenDropdownIsFoundByDisplayName() throws IOException {
        UserDefinedField made = addField(UserDefinedField.builder()
                .variableName("apptier").displayName("application tier")
                .fieldType(FieldType.DROPDOWN).dropdownOptions(new ArrayList<>()).build());

        uploadOpen("""
                Open_Name,Open_Tier
                Payroll,gold
                """);

        assertThat(entityFieldConfigService.getFieldDefinitions(FieldScope.APPLICATION)).hasSize(1);
        assertThat(applicationRepository.findByNameIgnoreCase("Payroll").orElseThrow().getFieldValues())
                .containsEntry(made.getId(), "Gold");
    }

    @Test
    void existingOptionsMatchIgnoringCase() throws IOException {
        UserDefinedField made = addField(field("application_tier", FieldType.DROPDOWN, "Gold"));

        uploadOpen("""
                Open_Name,Open_Tier
                Payroll,gold
                Billing,GOLD
                """);

        UserDefinedField tier = storedField("application_tier");
        assertThat(tier.getDropdownOptions()).containsExactly("Gold");
        assertThat(applicationRepository.findByNameIgnoreCase("Payroll").orElseThrow().getFieldValues())
                .containsEntry(made.getId(), "Gold");
        assertThat(applicationRepository.findByNameIgnoreCase("Billing").orElseThrow().getFieldValues())
                .containsEntry(made.getId(), "Gold");
    }

    @Test
    void twoRowsAddingTheSameNewValueAddOneOption() throws IOException {
        uploadOpen("""
                Open_Name,Open_Tier
                Payroll,silver
                Billing,SILVER
                """);

        assertThat(storedField("Application Tier").getDropdownOptions()).containsExactly("Silver");
    }

    @Test
    void aTextFieldIsConvertedOnce() throws IOException {
        UserDefinedField text = addField(UserDefinedField.builder()
                .variableName("application_tier").displayName("Application Tier")
                .fieldType(FieldType.STRING).build());
        for (String[] app : new String[][] {{"One", "tier 2"}, {"Two", "Tier 2"}}) {
            applicationRepository.save(Application.builder().name(app[0])
                    .fieldValues(new java.util.HashMap<>(java.util.Map.of(text.getId(), app[1]))).build());
        }

        uploadOpen("""
                Open_Name,Open_Tier
                Three,tier 2
                """);

        UserDefinedField tier = storedField("Application Tier");
        assertThat(tier.getFieldType()).isEqualTo(FieldType.DROPDOWN);
        assertThat(tier.getDropdownOptions()).containsExactly("Tier 2");
        for (String name : List.of("One", "Two", "Three")) {
            assertThat(applicationRepository.findByNameIgnoreCase(name).orElseThrow().getFieldValues())
                    .containsEntry(text.getId(), "Tier 2");
        }
    }

    @Test
    void aFailingRowAddsNoOption() throws IOException {
        var result = withOpenDropdownFormat(true).importCsv(new MockMultipartFile(
                "file", "apps.csv", "text/csv", """
                Open_Name,Open_Tier
                Payroll,platinum
                """.getBytes(StandardCharsets.UTF_8)), "admin");

        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getErrors()).hasSize(1);
        assertThat(storedField("Application Tier").getDropdownOptions()).isEmpty();
        assertThat(applicationRepository.findByNameIgnoreCase("Payroll")).isEmpty();
    }

    @Test
    void otherDropdownsStayStrict() throws IOException {
        UserDefinedField strict = addField(field("risk", FieldType.DROPDOWN, "Low"));

        var result = upload("""
                name,field:risk
                Payroll,Extreme
                """);

        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(storedField(strict.getDisplayName()).getDropdownOptions()).containsExactly("Low");
    }

    // ── Preview, confirmation and lifecycle rules ────────────────────────────

    /** Records every call; {@code confirm} answers {@code requiresConfirmation}. */
    private static class RecordingHook implements ApplicationStatusHook {
        final List<String> calls = new ArrayList<>();
        boolean confirm = true;

        @Override public void beforeStatusChange(Application application, ApplicationStatus from,
                ApplicationStatus to, Authentication authentication, StatusChangeSource source) {
            calls.add("before:" + application.getName() + ":" + from + ">" + to + ":" + source);
        }
        @Override public void csvDecommission(Application application, Authentication authentication) {
            calls.add("decommission:" + application.getName());
        }
        @Override public void csvRestore(Application application, Authentication authentication) {
            calls.add("restore:" + application.getName());
        }
        @Override public boolean requiresConfirmation(ApplicationStatus from, ApplicationStatus to) {
            return confirm;
        }
    }

    /** Lifecycle rules: a row is retired when its {@code field:lifecycle} says "retired". */
    private static ApplicationCsvFormat rulesFormat() {
        return new ApplicationCsvFormat() {
            @Override public String name() { return "Rules export"; }
            @Override public boolean recognizes(List<String> header) { return header.contains("Rules_Name"); }
            @Override public boolean hasLifecycleRules() { return true; }
            @Override public boolean decommissions(RowValues row) {
                return "retired".equalsIgnoreCase(row.get("region"));
            }
            @Override public boolean mayCreate(RowValues row) {
                return !"retired".equalsIgnoreCase(row.get("region"));
            }
            @Override public String statusLabel(RowValues row) { return row.get("region"); }
            @Override public List<List<String>> toTemplate(List<List<String>> rows) {
                List<List<String>> out = new ArrayList<>();
                out.add(List.of("name", "region", "status"));
                for (List<String> row : rows.subList(1, rows.size())) {
                    out.add(List.of(row.get(0), row.get(1), "TESTING"));
                }
                return out;
            }
        };
    }

    @Test
    void blankCellClearsOnlyDeclaredFields() throws IOException {
        // "cleared" is declared: a blank cell removes it. "kept" is not: a blank cell leaves it alone.
        ApplicationCsvFormat format = new ApplicationCsvFormat() {
            @Override public String name() { return "Clearing export"; }
            @Override public boolean recognizes(List<String> header) { return header.contains("Clear_Name"); }
            @Override public List<UserDefinedField> customFields() {
                return List.of(
                        UserDefinedField.builder().variableName("cleared").displayName("Cleared")
                                .fieldType(FieldType.STRING).build(),
                        UserDefinedField.builder().variableName("kept").displayName("Kept")
                                .fieldType(FieldType.STRING).build());
            }
            @Override public java.util.Set<String> clearedWhenBlank() { return java.util.Set.of("cleared"); }
            @Override public List<List<String>> toTemplate(List<List<String>> rows) {
                List<List<String>> out = new ArrayList<>();
                out.add(List.of("name", FIELD_COLUMN_PREFIX + "cleared", FIELD_COLUMN_PREFIX + "kept"));
                for (List<String> row : rows.subList(1, rows.size())) {
                    out.add(List.of(row.get(0), row.size() > 1 ? row.get(1) : "", row.size() > 2 ? row.get(2) : ""));
                }
                return out;
            }
        };
        ApplicationCsvImportService clearing = with(format, null);
        clearing.importCsv(file("Clear_Name,Clear_A,Clear_B\nPayroll,Draft,Gold\n"), "admin", null, null);
        java.util.Map<String, String> ids = new java.util.HashMap<>();
        entityFieldConfigService.getFieldDefinitions(FieldScope.APPLICATION)
                .forEach(f -> ids.put(f.getVariableName(), f.getId()));
        assertThat(applicationRepository.findByNameIgnoreCase("Payroll").orElseThrow().getFieldValues())
                .containsEntry(ids.get("cleared"), "Draft").containsEntry(ids.get("kept"), "Gold");

        var result = clearing.importCsv(file("Clear_Name,Clear_A,Clear_B\nPayroll,  ,\n"), "admin", null, null);

        assertThat(result.getErrors()).isEmpty();
        Application app = applicationRepository.findByNameIgnoreCase("Payroll").orElseThrow();
        assertThat(app.getFieldValues()).doesNotContainKey(ids.get("cleared"));
        assertThat(app.getFieldValues()).containsEntry(ids.get("kept"), "Gold");
    }

    private ApplicationCsvImportService with(ApplicationCsvFormat format, ApplicationStatusHook hook) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (format != null) beans.addBean("format", format);
        if (hook != null) beans.addBean("hook", hook);
        return new ApplicationCsvImportService(applicationRepository, organizationRepository,
                subOrganizationRepository, subOrganizationService, entityFieldConfigService, userRepository,
                beans.getBeanProvider(ApplicationCsvFormat.class),
                beans.getBeanProvider(ApplicationStatusHook.class), transactionManager);
    }

    private static MockMultipartFile file(String csv) {
        return new MockMultipartFile("file", "apps.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
    }

    private static Authentication auth(String... authorities) {
        return new TestingAuthenticationToken("admin", "x", authorities);
    }

    private Application app(String name, ApplicationStatus status) {
        return applicationRepository.save(Application.builder().name(name).appId("ID-" + name)
                .status(status).createdAt(java.time.LocalDateTime.now()).build());
    }

    /** A format that would create a custom field, an open dropdown, an organization and an account. */
    private static ApplicationCsvFormat creatingFormat() {
        return new ApplicationCsvFormat() {
            @Override public String name() { return "Creating export"; }
            @Override public boolean recognizes(List<String> header) { return header.contains("Cr_Name"); }
            @Override public List<UserDefinedField> customFields() {
                return List.of(UserDefinedField.builder().variableName("cr_tier").displayName("Cr Tier")
                        .fieldType(FieldType.STRING).build());
            }
            @Override public List<UserDefinedField> openDropdowns() {
                return List.of(UserDefinedField.builder().variableName("cr_kind").displayName("Cr Kind")
                        .fieldType(FieldType.DROPDOWN).dropdownOptions(new ArrayList<>()).build());
            }
            @Override public String provisionOwners(RowValues row, int line,
                    com.faction.clientportal.dto.ApplicationImportResultDto result) {
                throw new IllegalStateException("a preview must not provision owners");
            }
            @Override public List<List<String>> toTemplate(List<List<String>> rows) {
                List<List<String>> out = new ArrayList<>();
                out.add(List.of("name", "organization", "status", FIELD_COLUMN_PREFIX + "cr_tier",
                        FIELD_COLUMN_PREFIX + "cr_kind"));
                for (List<String> row : rows.subList(1, rows.size())) {
                    out.add(List.of(row.get(0), "Brand New Org", "PRODUCTION", "gold", "weird"));
                }
                return out;
            }
        };
    }

    @Test
    void previewWritesNothing() throws IOException {
        app("Existing", ApplicationStatus.PRODUCTION);
        long apps = applicationRepository.count();
        long orgs = organizationRepository.count();
        long users = userRepository.count();

        ApplicationImportPlanDto plan = with(creatingFormat(), new RecordingHook()).preview(file(
                "Cr_Name\nExisting\nFresh\n"));

        assertThat(plan.getToCreate()).isEqualTo(1);
        assertThat(plan.getToUpdate()).isEqualTo(1);
        assertThat(applicationRepository.count()).isEqualTo(apps);
        assertThat(organizationRepository.count()).isEqualTo(orgs);
        assertThat(userRepository.count()).isEqualTo(users);
        assertThat(applicationRepository.findByName("Existing").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.PRODUCTION);
        assertThat(entityFieldConfigRepository.findByScope(FieldScope.APPLICATION)).isEmpty();
    }

    @Test
    void aSecondRowMatchingTheSameApplicationIsAnError() throws IOException {
        app("Twice", ApplicationStatus.PRODUCTION);
        var hook = new RecordingHook();
        var svc = with(null, hook);
        String csv = "name,status\nTwice,DECOMMISSIONED\nTwice,PRODUCTION\n";

        var plan = svc.preview(file(csv));
        assertThat(plan.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getLine()).isEqualTo(3);
            assertThat(e.getMessage()).isEqualTo("Application already matched by line 2 in this file");
        });
        assertThat(plan.getDecommissions()).hasSize(1);

        var result = svc.importCsv(file(csv), "admin", auth("super_admin"), plan.getFingerprint());
        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getErrors().get(0).getMessage())
                .isEqualTo("Application already matched by line 2 in this file");
        assertThat(applicationRepository.findByName("Twice").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
    }

    @Test
    void aRowDuplicatingAnApplicationCreatedEarlierInTheFileIsAnError() throws IOException {
        var hook = new RecordingHook();
        var svc = with(null, hook);
        String csv = "name,status\nNew,DECOMMISSIONED\nNew,PRODUCTION\n";

        var plan = svc.preview(file(csv));
        assertThat(plan.getToCreate()).isEqualTo(1);
        assertThat(plan.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getLine()).isEqualTo(3);
            assertThat(e.getMessage()).isEqualTo("Application already matched by line 2 in this file");
        });

        var result = svc.importCsv(file(csv), "admin", auth("super_admin"), plan.getFingerprint());
        assertThat(result.getCreated()).isEqualTo(1);
        assertThat(result.getUpdated()).isZero();
        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getErrors().get(0).getMessage())
                .isEqualTo("Application already matched by line 2 in this file");
        assertThat(applicationRepository.findByName("New").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
    }

    @Test
    void aRowMatchingTheAppIdAnEarlierRowGaveAnApplicationIsAnError() throws IOException {
        applicationRepository.save(Application.builder().name("Foo")
                .status(ApplicationStatus.PRODUCTION).createdAt(java.time.LocalDateTime.now()).build());
        var svc = with(null, new RecordingHook());
        String csv = "appId,name,status\nX-1,Foo,TESTING\nX-1,,DECOMMISSIONED\n";

        var plan = svc.preview(file(csv));
        assertThat(plan.getToUpdate()).isEqualTo(1);
        assertThat(plan.getToCreate()).isZero();
        assertThat(plan.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getLine()).isEqualTo(3);
            assertThat(e.getMessage()).isEqualTo("Application already matched by line 2 in this file");
        });
        assertThat(plan.getDecommissions()).isEmpty();

        var result = svc.importCsv(file(csv), "admin", auth("super_admin"), plan.getFingerprint());
        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getErrors().get(0).getMessage())
                .isEqualTo("Application already matched by line 2 in this file");
        assertThat(applicationRepository.findByName("Foo").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.TESTING);
    }

    @Test
    void aCreatedRowThatFailsInApplyStillConsumesItsName() throws IOException {
        ApplicationStatusHook refusing = (application, from, to, authentication, source) -> {
            if (from == null && "Dup".equals(application.getName()) && to == ApplicationStatus.TESTING) {
                throw new AccessDeniedException("refused");
            }
        };
        var svc = with(null, refusing);
        String csv = "name,status\nDup,TESTING\nDup,PRODUCTION\n";

        var plan = svc.preview(file(csv));
        assertThat(plan.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getLine()).isEqualTo(3);
            assertThat(e.getMessage()).isEqualTo("Application already matched by line 2 in this file");
        });

        var result = svc.importCsv(file(csv), "admin", auth("super_admin"), plan.getFingerprint());
        assertThat(result.getCreated()).isZero();
        assertThat(result.getFailed()).isEqualTo(2);
        assertThat(result.getErrors()).extracting(e -> e.getLine() + ":" + e.getMessage())
                .containsExactly("2:refused", "3:Application already matched by line 2 in this file");
        assertThat(applicationRepository.findByName("Dup")).isEmpty();
    }

    @Test
    void onlyACreateIntoDecommissionedIsListed() throws IOException {
        var plan = with(null, new RecordingHook()).preview(file("name,status\nA,PRODUCTION\nB,DECOMMISSIONED\n"));
        assertThat(plan.getDecommissions()).singleElement()
                .satisfies(d -> assertThat(d.name()).isEqualTo("B"));
    }

    @Test
    void aHookExceptionFailsOnlyThatRow() throws IOException {
        app("Refused", ApplicationStatus.PRODUCTION);
        app("Allowed", ApplicationStatus.PRODUCTION);
        ApplicationStatusHook hook = (application, from, to, authentication, source) -> {
            if ("Refused".equals(application.getName())) {
                throw new AccessDeniedException("no way");
            }
        };
        var result = with(null, hook).importCsv(file("name,description,status\nRefused,x,TESTING\nAllowed,y,TESTING\n"),
                "admin", auth("super_admin"), null);

        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(result.getFailed()).isEqualTo(1);
        assertThat(result.getErrors().get(0).getMessage()).isEqualTo("no way");
        assertThat(applicationRepository.findByName("Refused").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.PRODUCTION);
        assertThat(applicationRepository.findByName("Allowed").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.TESTING);
    }

    @Test
    void previewListsDecommissionsWithFileAndFactionStatus() throws IOException {
        Application a = app("Retiring", ApplicationStatus.PRODUCTION);
        app("Stays", ApplicationStatus.PRODUCTION);
        var svc = with(rulesFormat(), new RecordingHook());

        ApplicationImportPlanDto plan = svc.preview(file("""
                Rules_Name,Region
                Retiring,retired
                Stays,EMEA
                Gone Already,retired
                """));

        assertThat(plan.getToUpdate()).isEqualTo(2);
        assertThat(plan.getSkipped()).isEqualTo(1);
        assertThat(plan.getDecommissions()).singleElement().satisfies(d -> {
            assertThat(d.applicationId()).isEqualTo(a.getId());
            assertThat(d.name()).isEqualTo("Retiring");
            assertThat(d.appId()).isEqualTo("ID-Retiring");
            assertThat(d.fileStatus()).isEqualTo("retired");
            assertThat(d.factionStatus()).isEqualTo("PRODUCTION");
            assertThat(d.action()).isEqualTo("DECOMMISSION");
        });
        assertThat(plan.getFingerprint()).hasSize(64);
    }

    @Test
    void restoreIsListedForADecommissionedApplicationTheFileNoLongerRetires() throws IOException {
        app("Back", ApplicationStatus.DECOMMISSIONED);
        var plan = with(rulesFormat(), new RecordingHook()).preview(file("Rules_Name,Region\nBack,EMEA\n"));
        assertThat(plan.getDecommissions()).singleElement()
                .satisfies(d -> assertThat(d.action()).isEqualTo("RESTORE"));
    }

    @Test
    void confirmRefusesWhenPlanChanged() throws IOException {
        app("Retiring", ApplicationStatus.PRODUCTION);
        var hook = new RecordingHook();
        var svc = with(rulesFormat(), hook);
        String csv = "Rules_Name,Region\nRetiring,retired\n";
        String fingerprint = svc.preview(file(csv)).getFingerprint();

        assertThatThrownBy(() -> svc.importCsv(file(csv), "admin", auth("super_admin"), null))
                .isInstanceOf(ImportPlanChangedException.class);
        assertThatThrownBy(() -> svc.importCsv(file(csv), "admin", auth("super_admin"), "stale"))
                .isInstanceOf(ImportPlanChangedException.class);
        assertThat(hook.calls).isEmpty();

        var result = svc.importCsv(file(csv), "admin", auth("super_admin"), fingerprint);
        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(hook.calls).containsExactly("decommission:Retiring");
        // Core never writes the status for a rule row itself.
        assertThat(applicationRepository.findByName("Retiring").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.PRODUCTION);
    }

    @Test
    void confirmWithoutDecommissionPermissionIs403() throws IOException {
        app("Retiring", ApplicationStatus.PRODUCTION);
        var svc = with(rulesFormat(), new RecordingHook());
        String csv = "Rules_Name,Region\nRetiring,retired\n";
        String fingerprint = svc.preview(file(csv)).getFingerprint();

        assertThatThrownBy(() -> svc.importCsv(file(csv), "admin", auth("applications:edit:all"), fingerprint))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(svc.importCsv(file(csv), "admin", auth("applications:decommission"), fingerprint)
                .getUpdated()).isEqualTo(1);
    }

    @Test
    void restoreRowsCallTheHookAndLeaveTheStatusAlone() throws IOException {
        app("Back", ApplicationStatus.DECOMMISSIONED);
        app("Plain", ApplicationStatus.PRODUCTION);
        var hook = new RecordingHook();
        var svc = with(rulesFormat(), hook);
        String csv = "Rules_Name,Region\nBack,EMEA\nPlain,EMEA\n";

        svc.importCsv(file(csv), "admin", auth("super_admin"), svc.preview(file(csv)).getFingerprint());

        assertThat(hook.calls).contains("restore:Back");
        assertThat(applicationRepository.findByName("Back").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
        // A row the rules don't touch still goes through the ordinary status column.
        assertThat(hook.calls).contains("before:Plain:PRODUCTION>TESTING:CSV_SYNC");
        assertThat(applicationRepository.findByName("Plain").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.TESTING);
    }

    @Test
    void lifecycleHooksRunBeforeTheRowIsSavedAndWhatTheySetIsSaved() throws IOException {
        app("Retiring", ApplicationStatus.PRODUCTION);
        app("Back", ApplicationStatus.DECOMMISSIONED);
        List<String> seen = new ArrayList<>();
        ApplicationStatusHook hook = new ApplicationStatusHook() {
            @Override public void beforeStatusChange(Application application, ApplicationStatus from,
                    ApplicationStatus to, Authentication authentication, StatusChangeSource source) {
            }
            @Override public void csvDecommission(Application application, Authentication authentication) {
                // The row's values are on the application, but nothing of the row is stored yet: a hook
                // that keeps applications read-only can still refuse or allow this row's write.
                seen.add(application.getRegion() + "/" + storedRegion("Retiring"));
                application.setStatus(ApplicationStatus.DECOMMISSIONED);
            }
            @Override public void csvRestore(Application application, Authentication authentication) {
                seen.add(application.getRegion() + "/" + storedRegion("Back"));
                application.setStatus(ApplicationStatus.STAGING);
            }
            @Override public boolean requiresConfirmation(ApplicationStatus from, ApplicationStatus to) {
                return false;
            }
        };
        var svc = with(rulesFormat(), hook);

        svc.importCsv(file("Rules_Name,Region\nRetiring,retired\nBack,EMEA\n"), "admin", auth("super_admin"), null);

        assertThat(seen).containsExactly("retired/Global", "EMEA/Global");
        assertThat(applicationRepository.findByName("Retiring").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
        assertThat(applicationRepository.findByName("Back").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.STAGING);
        assertThat(applicationRepository.findByName("Back").orElseThrow().getRegion()).isEqualTo("EMEA");
    }

    @Test
    void aReadOnlyApplicationTakesOnlyAStatusChangeAwayFromDecommissioned() throws IOException {
        Application locked = app("Locked", ApplicationStatus.DECOMMISSIONED);
        var hook = new RecordingHook();
        hook.confirm = false;
        var svc = with(null, hook);
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("lock", (com.faction.clientportal.service.lifecycle.ApplicationLockCheck)
                id -> id.equals(locked.getId()));
        svc.setLockCheck(beans.getBeanProvider(com.faction.clientportal.service.lifecycle.ApplicationLockCheck.class));

        // Metadata only, or the status it already has: nothing is written and the hook is not called.
        for (String csv : List.of("name,description\nLocked,changed\n", "name,status\nLocked,DECOMMISSIONED\n")) {
            var plan = svc.preview(file(csv));
            assertThat(plan.getSkipped()).as(csv).isEqualTo(1);
            assertThat(plan.getToUpdate()).as(csv).isZero();
            assertThat(plan.getDecommissions()).as(csv).isEmpty();

            var result = svc.importCsv(file(csv), "admin", auth("super_admin"), plan.getFingerprint());
            assertThat(result.getSkipped()).as(csv).isEqualTo(1);
            assertThat(result.getUpdated()).as(csv).isZero();
            assertThat(result.getFailed()).as(csv).isZero();
            assertThat(result.getWarnings()).as(csv).singleElement()
                    .satisfies(w -> assertThat(w.getMessage()).isEqualTo("Locked: read-only application; row not applied"));
        }
        assertThat(hook.calls).isEmpty();
        assertThat(applicationRepository.findById(locked.getId()).orElseThrow().getDescription()).isNull();

        // Leaving Decommissioned is the one write it takes.
        var result = svc.importCsv(file("name,status\nLocked,PRODUCTION\n"), "admin", auth("super_admin"), null);
        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(hook.calls).containsExactly("before:Locked:DECOMMISSIONED>PRODUCTION:CSV_SYNC");
        assertThat(applicationRepository.findById(locked.getId()).orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.PRODUCTION);
    }

    private String storedRegion(String name) {
        return applicationRepository.findByName(name).orElseThrow().getRegion();
    }

    @Test
    void rulesWithoutAHookDoNothing() throws IOException {
        app("Retiring", ApplicationStatus.PRODUCTION);
        var svc = with(rulesFormat(), null);
        String csv = "Rules_Name,Region\nRetiring,retired\n";

        assertThat(svc.preview(file(csv)).getDecommissions()).isEmpty();
        var result = svc.importCsv(file(csv), "admin", auth("super_admin"), null);
        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(applicationRepository.findByName("Retiring").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.PRODUCTION);
    }

    @Test
    void importWithoutFormatRulesUnchanged() throws IOException {
        app("Existing", ApplicationStatus.PRODUCTION);
        var result = with(null, null).importCsv(file("name,status\nExisting,TESTING\nNew,PRODUCTION\n"),
                "admin", null, null);
        assertThat(result.getCreated()).isEqualTo(1);
        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(applicationRepository.findByName("Existing").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.TESTING);
        assertThat(applicationRepository.findByName("New").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.PRODUCTION);
    }

    @Test
    void skippedRowsAreReported() throws IOException {
        var quiet = new RecordingHook();
        quiet.confirm = false;
        var result = with(rulesFormat(), quiet).importCsv(
                file("Rules_Name,Region\nGone,retired\nNew One,EMEA\n"), "admin", auth("super_admin"), null);

        assertThat(result.getCreated()).isEqualTo(1);
        assertThat(result.getSkipped()).isEqualTo(1);
        assertThat(result.getWarnings()).singleElement().satisfies(w -> {
            assertThat(w.getLine()).isEqualTo(2);
            assertThat(w.getMessage()).isEqualTo("Not created: status is \"retired\"");
        });
        assertThat(applicationRepository.findByName("Gone")).isEmpty();
    }

    @Test
    void templateStatusColumnDecommissionAppearsInPreview() throws IOException {
        app("Retiring", ApplicationStatus.PRODUCTION);
        app("Returning", ApplicationStatus.DECOMMISSIONED);
        app("Ordinary", ApplicationStatus.PRODUCTION);
        var hook = new RecordingHook();
        var svc = with(null, hook);
        String csv = "name,status\nRetiring,DECOMMISSIONED\nReturning,PRODUCTION\nOrdinary,TESTING\n";

        var plan = svc.preview(file(csv));
        assertThat(plan.getDecommissions()).extracting(d -> d.name() + ":" + d.action() + ":" + d.fileStatus())
                .containsExactlyInAnyOrder("Retiring:DECOMMISSION:DECOMMISSIONED", "Returning:RESTORE:PRODUCTION");

        assertThatThrownBy(() -> svc.importCsv(file(csv), "admin", auth("super_admin"), null))
                .isInstanceOf(ImportPlanChangedException.class);
        svc.importCsv(file(csv), "admin", auth("super_admin"), plan.getFingerprint());
        assertThat(hook.calls).containsExactlyInAnyOrder(
                "before:Retiring:PRODUCTION>DECOMMISSIONED:CSV_SYNC",
                "before:Returning:DECOMMISSIONED>PRODUCTION:CSV_SYNC",
                "before:Ordinary:PRODUCTION>TESTING:CSV_SYNC");
        assertThat(applicationRepository.findByName("Retiring").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
    }

    @Test
    void templateStatusColumnWithoutHookIsPlainLabel() throws IOException {
        app("Retiring", ApplicationStatus.PRODUCTION);
        String csv = "name,status\nRetiring,DECOMMISSIONED\n";
        assertThat(with(null, null).preview(file(csv)).getDecommissions()).isEmpty();

        var hook = new RecordingHook();
        hook.confirm = false;
        assertThat(with(null, hook).preview(file(csv)).getDecommissions()).isEmpty();

        with(null, hook).importCsv(file(csv), "admin", null, null);
        assertThat(applicationRepository.findByName("Retiring").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
    }

    @Test
    void aHookThatRefusesLeavesTheRowUnwritten() throws IOException {
        app("Locked", ApplicationStatus.PRODUCTION);
        ApplicationStatusHook refusing = (application, from, to, authentication, source) -> {
            throw new IllegalArgumentException("not allowed");
        };
        var result = with(null, refusing).importCsv(file("name,description,status\nLocked,changed,TESTING\n"),
                "admin", null, null);
        assertThat(result.getFailed()).isEqualTo(1);
        var stored = applicationRepository.findByName("Locked").orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(ApplicationStatus.PRODUCTION);
        assertThat(stored.getDescription()).isNull();
    }

    @Test
    void ruleRowsNeedNoConfirmationWhenTheHookDoesNotAskForIt() throws IOException {
        app("Retiring", ApplicationStatus.PRODUCTION);
        app("Back", ApplicationStatus.DECOMMISSIONED);
        var hook = new RecordingHook();
        hook.confirm = false;
        var svc = with(rulesFormat(), hook);
        String csv = "Rules_Name,Region\nRetiring,retired\nBack,EMEA\n";

        assertThat(svc.preview(file(csv)).getDecommissions()).isEmpty();
        svc.importCsv(file(csv), "admin", auth("applications:edit:all"), null);
        assertThat(hook.calls).contains("decommission:Retiring", "restore:Back");
    }

    @Test
    void aTemplateRowThatCreatesWithAStatusGoesThroughTheHook() throws IOException {
        var hook = new RecordingHook();
        var svc = with(null, hook);
        String csv = "appId,name,status\nN-1,Newcomer,DECOMMISSIONED\n";

        var plan = svc.preview(file(csv));
        assertThat(plan.getDecommissions()).singleElement().satisfies(d -> {
            assertThat(d.applicationId()).isEmpty();
            assertThat(d.name()).isEqualTo("Newcomer");
            assertThat(d.appId()).isEqualTo("N-1");
            assertThat(d.action()).isEqualTo("DECOMMISSION");
        });
        assertThat(applicationRepository.findByName("Newcomer")).isEmpty();

        assertThatThrownBy(() -> svc.importCsv(file(csv), "admin", auth("super_admin"), null))
                .isInstanceOf(ImportPlanChangedException.class);
        svc.importCsv(file(csv), "admin", auth("super_admin"), plan.getFingerprint());
        assertThat(hook.calls).containsExactly("before:Newcomer:null>DECOMMISSIONED:CSV_SYNC");
        assertThat(applicationRepository.findByName("Newcomer").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
    }

    // ── Unmatched applications, rule exemptions, applied rows ───────────────

    /** What {@code csvUnmatched} was given. */
    private record UnmatchedCall(String formatName, Set<String> matched, Set<String> namesToCreate,
                                 boolean rowErrors, boolean acknowledgeRetired, Authentication authentication) {}

    /** A {@link RecordingHook} that also answers {@code csvUnmatched} and records the revision-2 calls. */
    private static class SweepHook extends RecordingHook {
        final List<UnmatchedCall> unmatchedCalls = new ArrayList<>();
        Function<UnmatchedCall, UnmatchedApplications> unmatched = call -> UnmatchedApplications.NONE;
        Predicate<Application> rulesApply = application -> true;
        Predicate<Application> mayRestore = null;
        final List<String> applied = new ArrayList<>();

        @Override public UnmatchedApplications csvUnmatched(String formatName, Set<String> matchedApplicationIds,
                Set<String> namesToCreate, boolean rowErrors, boolean acknowledgeRetired,
                Authentication authentication) {
            UnmatchedCall call = new UnmatchedCall(formatName, Set.copyOf(matchedApplicationIds),
                    Set.copyOf(namesToCreate), rowErrors, acknowledgeRetired, authentication);
            unmatchedCalls.add(call);
            return unmatched.apply(call);
        }
        @Override public void csvDecommissionUnmatched(Application application, Authentication authentication) {
            calls.add("unmatched:" + application.getName());
            application.setStatus(ApplicationStatus.DECOMMISSIONED);
        }
        @Override public boolean csvRulesApply(Application application) {
            return rulesApply.test(application);
        }
        @Override public boolean csvMayRestore(Application application) {
            return mayRestore == null ? csvRulesApply(application) // the interface default
                    : mayRestore.test(application);
        }
        @Override public void csvApplied(Application application, String formatName) {
            applied.add(application.getName() + ":" + formatName + ":" + (application.getId() != null));
        }
    }

    private static UnmatchedApplications sweep(String note, Application... applications) {
        List<UnmatchedApplications.Entry> entries = new ArrayList<>();
        for (Application a : applications) {
            entries.add(new UnmatchedApplications.Entry(a.getId(), "Not in file", "Hint " + a.getName()));
        }
        return new UnmatchedApplications(entries, note, null);
    }

    @Test
    void unmatchedEntriesAppearInPreviewAndApplyOnConfirm() throws IOException {
        app("Listed", ApplicationStatus.PRODUCTION);
        Application gone = app("Gone", ApplicationStatus.PRODUCTION);
        var hook = new SweepHook();
        hook.confirm = false;
        hook.unmatched = call -> sweep("Swept because absent", gone);
        var svc = with(null, hook);
        String csv = "name,description\nListed,still here\n";

        ApplicationImportPlanDto plan = svc.preview(file(csv), auth("super_admin"), false);
        assertThat(plan.getNote()).isEqualTo("Swept because absent");
        assertThat(plan.getRefusal()).isNull();
        assertThat(plan.getDecommissions()).singleElement().satisfies(d -> {
            assertThat(d.applicationId()).isEqualTo(gone.getId());
            assertThat(d.name()).isEqualTo("Gone");
            assertThat(d.appId()).isEqualTo("ID-Gone");
            assertThat(d.fileStatus()).isEqualTo("Not in file");
            assertThat(d.factionStatus()).isEqualTo("PRODUCTION");
            assertThat(d.action()).isEqualTo("DECOMMISSION");
            assertThat(d.hint()).isEqualTo("Hint Gone");
        });
        assertThat(plan.getFingerprint()).isNotEqualTo(with(null, null).preview(file(csv)).getFingerprint());

        // The sweep counts toward the fingerprint like any other confirmed change.
        assertThatThrownBy(() -> svc.importCsv(file(csv), "admin", auth("super_admin"), null, false))
                .isInstanceOf(ImportPlanChangedException.class);
        assertThat(hook.calls).isEmpty();

        var result = svc.importCsv(file(csv), "admin", auth("super_admin"), plan.getFingerprint(), false);
        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(result.getRetired()).isEqualTo(1);
        assertThat(result.getFailed()).isZero();
        assertThat(result.getErrors()).isEmpty();
        assertThat(hook.calls).containsExactly("unmatched:Gone");
        assertThat(applicationRepository.findByName("Gone").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
        assertThat(applicationRepository.findByName("Listed").orElseThrow().getDescription()).isEqualTo("still here");
    }

    @Test
    void unmatchedFailuresAreResultErrorsAndTheRestContinue() throws IOException {
        Application refused = app("Refused", ApplicationStatus.PRODUCTION);
        Application vanishing = app("Vanishing", ApplicationStatus.PRODUCTION);
        Application fine = app("Fine", ApplicationStatus.PRODUCTION);
        var hook = new SweepHook() {
            @Override public void csvApplied(Application application, String formatName) {
                // Deleted after the plan, before its turn: reported, not fatal.
                applicationRepository.deleteById(vanishing.getId());
            }
            @Override public void csvDecommissionUnmatched(Application application, Authentication authentication) {
                if (application.getName().equals("Refused")) {
                    throw new IllegalStateException("not today");
                }
                super.csvDecommissionUnmatched(application, authentication);
            }
        };
        hook.unmatched = call -> sweep(null, refused, vanishing, fine);
        var svc = with(null, hook);
        String csv = "name\nSomething New\n";

        String fingerprint = svc.preview(file(csv), auth("super_admin"), false).getFingerprint();
        var result = svc.importCsv(file(csv), "admin", auth("super_admin"), fingerprint, false);

        assertThat(result.getCreated()).isEqualTo(1);
        assertThat(result.getUpdated()).isZero();
        // Each retirement counts: the two that failed as failed, the one that ran as retired.
        assertThat(result.getFailed()).isEqualTo(2);
        assertThat(result.getRetired()).isEqualTo(1);
        assertThat(result.getErrors()).extracting(e -> e.getIdentifier() + ":" + e.getMessage())
                .containsExactly("Refused:not today", "Vanishing:Application no longer exists");
        assertThat(hook.calls).containsExactly("unmatched:Fine");
        assertThat(applicationRepository.findByName("Refused").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.PRODUCTION);
        assertThat(applicationRepository.findByName("Fine").orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
    }

    @Test
    void hookReceivesMatchedIdsNamesToCreateAndRowErrors() throws IOException {
        Application plain = app("Plain", ApplicationStatus.PRODUCTION);
        Application locked = app("Locked", ApplicationStatus.PRODUCTION);
        app("Unlisted", ApplicationStatus.PRODUCTION);
        var hook = new SweepHook();
        hook.confirm = false;
        var svc = with(null, hook);
        StaticListableBeanFactory lockBeans = new StaticListableBeanFactory();
        lockBeans.addBean("lock", (ApplicationLockCheck) id -> id.equals(locked.getId()));
        svc.setLockCheck(lockBeans.getBeanProvider(ApplicationLockCheck.class));
        String csv = "name,status\nPlain,TESTING\nLocked,TESTING\nNewbie,PRODUCTION\nBroken,NO_SUCH_STATUS\n";
        Authentication auth = auth("super_admin");

        svc.preview(file(csv), auth, false);
        svc.importCsv(file(csv), "admin", auth, null, false);

        assertThat(hook.unmatchedCalls).hasSize(2).allSatisfy(call -> {
            assertThat(call.formatName()).isNull();
            assertThat(call.matched()).containsExactlyInAnyOrder(plain.getId(), locked.getId());
            assertThat(call.namesToCreate()).containsExactly("Newbie");
            assertThat(call.rowErrors()).isTrue();
            assertThat(call.authentication()).isSameAs(auth);
        });
        assertThat(hook.unmatchedCalls.get(0)).isEqualTo(hook.unmatchedCalls.get(1));

        // A format passes its name; a clean file reports no errors.
        var formatHook = new SweepHook();
        formatHook.confirm = false;
        with(rulesFormat(), formatHook).preview(file("Rules_Name,Region\nPlain,EMEA\n"), auth, false);
        assertThat(formatHook.unmatchedCalls).singleElement().satisfies(call -> {
            assertThat(call.formatName()).isEqualTo("Rules export");
            assertThat(call.rowErrors()).isFalse();
            assertThat(call.namesToCreate()).isEmpty();
        });
    }

    @Test
    void refusalIsReturnedInPreviewAndApplyIs422WritingNothing() throws IOException {
        Application existing = app("Existing", ApplicationStatus.PRODUCTION);
        var hook = new SweepHook();
        hook.confirm = false;
        hook.unmatched = call -> new UnmatchedApplications(List.of(), "A note",
                new UnmatchedApplications.Refusal("Too many would be retired", true, List.of(
                        new UnmatchedApplications.Listed(existing.getId(), "Existing", "ID-Existing", "Acme")),
                        "These are retired"));
        var svc = with(creatingFormat(), hook);
        String csv = "Cr_Name\nExisting\nBrand New\n";

        ApplicationImportPlanDto plan = svc.preview(file(csv), auth("super_admin"), false);
        assertThat(plan.getNote()).isEqualTo("A note");
        assertThat(plan.getRefusal()).isNotNull();
        assertThat(plan.getRefusal().message()).isEqualTo("Too many would be retired");
        assertThat(plan.getRefusal().overridable()).isTrue();
        assertThat(plan.getRefusal().overrideLabel()).isEqualTo("These are retired");
        assertThat(plan.getRefusal().applications()).singleElement().satisfies(l -> {
            assertThat(l.applicationId()).isEqualTo(existing.getId());
            assertThat(l.name()).isEqualTo("Existing");
            assertThat(l.appId()).isEqualTo("ID-Existing");
            assertThat(l.organization()).isEqualTo("Acme");
        });

        assertThatThrownBy(() -> svc.importCsv(file(csv), "admin", auth("super_admin"),
                plan.getFingerprint(), false))
                .isInstanceOf(ImportRefusedException.class)
                .hasMessage("Too many would be retired");
        assertThat(applicationRepository.findByName("Brand New")).isEmpty();
        assertThat(applicationRepository.findByName("Existing").orElseThrow().getOrganizationId()).isNull();
        assertThat(organizationRepository.findAll()).isEmpty();
        assertThat(entityFieldConfigRepository.findByScope(FieldScope.APPLICATION)).isEmpty();
        assertThat(hook.calls).isEmpty();
        assertThat(hook.applied).isEmpty();
    }

    @Test
    void acknowledgeRetiredIsPassedThrough() throws IOException {
        var hook = new SweepHook();
        hook.confirm = false;
        var svc = with(null, hook);
        String csv = "name\nAnything\n";

        svc.preview(file(csv), auth("super_admin"), true);
        svc.preview(file(csv));
        svc.importCsv(file(csv), "admin", auth("super_admin"), null, true);
        svc.importCsv(file(csv), "admin", auth("super_admin"), null);

        assertThat(hook.unmatchedCalls).extracting(UnmatchedCall::acknowledgeRetired)
                .containsExactly(true, false, true, false);
    }

    @Test
    void csvRulesApplyFalseIsPlainUpdate() throws IOException {
        app("Exempt", ApplicationStatus.PRODUCTION);
        app("Retiring", ApplicationStatus.PRODUCTION);
        var hook = new SweepHook();
        hook.rulesApply = application -> !application.getName().equals("Exempt");
        var svc = with(rulesFormat(), hook);
        String csv = "Rules_Name,Region\nExempt,retired\nRetiring,retired\n";

        ApplicationImportPlanDto plan = svc.preview(file(csv), auth("super_admin"), false);
        assertThat(plan.getDecommissions()).extracting(ApplicationImportPlanDto.Decommission::name)
                .containsExactly("Retiring");

        svc.importCsv(file(csv), "admin", auth("super_admin"), plan.getFingerprint(), false);
        assertThat(hook.calls).contains("decommission:Retiring").doesNotContain("decommission:Exempt");
        // Its fields still update, and the ordinary status column applies to it.
        Application exempt = applicationRepository.findByName("Exempt").orElseThrow();
        assertThat(exempt.getRegion()).isEqualTo("retired");
        assertThat(exempt.getStatus()).isEqualTo(ApplicationStatus.TESTING);
    }

    @Test
    void csvMayRestoreLetsTheRestoreRuleApplyWhenTheRetireRuleDoesNot() throws IOException {
        app("Held", ApplicationStatus.DECOMMISSIONED);
        app("Live", ApplicationStatus.PRODUCTION);
        var hook = new SweepHook();
        hook.confirm = false;
        hook.rulesApply = application -> false;
        hook.mayRestore = application -> true;
        var svc = with(rulesFormat(), hook);

        svc.importCsv(file("Rules_Name,Region\nHeld,EMEA\nLive,retired\n"), "admin", auth("super_admin"), null, false);

        // Restored by the rule; never retired by it, the row is a plain update.
        assertThat(hook.calls).contains("restore:Held").doesNotContain("decommission:Live");
        assertThat(applicationRepository.findByName("Live").orElseThrow().getRegion()).isEqualTo("retired");
    }

    @Test
    void csvMayRestoreDefaultsToCsvRulesApply() throws IOException {
        app("Held", ApplicationStatus.DECOMMISSIONED);
        // Overrides only csvRulesApply, so csvMayRestore is the interface's default.
        var hook = new RecordingHook() {
            @Override public boolean csvRulesApply(Application application) {
                return false;
            }
        };
        hook.confirm = false;
        var svc = with(rulesFormat(), hook);

        svc.importCsv(file("Rules_Name,Region\nHeld,EMEA\n"), "admin", auth("super_admin"), null, false);

        assertThat(hook.calls).doesNotContain("restore:Held");
    }

    /** A hook that lets the import update a locked application and records the save it is told about. */
    private static class LockedUpdateHook extends RecordingHook {
        boolean updatesLocked = true;
        @Override public boolean csvUpdatesLocked(Application application) {
            return updatesLocked;
        }
        @Override public void csvBeforeSave(Application application, Authentication authentication) {
            calls.add("beforeSave:" + application.getName() + ":" + application.getDescription());
        }
    }

    @Test
    void csvUpdatesLockedAppliesTheRowToAReadOnlyApplication() throws IOException {
        Application locked = app("Locked", ApplicationStatus.DECOMMISSIONED);
        var hook = new LockedUpdateHook();
        hook.confirm = false;
        var svc = with(null, hook);
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("lock", (com.faction.clientportal.service.lifecycle.ApplicationLockCheck)
                id -> id.equals(locked.getId()));
        svc.setLockCheck(beans.getBeanProvider(com.faction.clientportal.service.lifecycle.ApplicationLockCheck.class));
        String csv = "name,description\nLocked,changed\n";

        var plan = svc.preview(file(csv));
        assertThat(plan.getSkipped()).isZero();
        assertThat(plan.getToUpdate()).isEqualTo(1);

        var result = svc.importCsv(file(csv), "admin", auth("super_admin"), plan.getFingerprint());
        assertThat(result.getUpdated()).isEqualTo(1);
        assertThat(result.getWarnings()).isEmpty();
        // Told before the save, with the row's values applied.
        assertThat(hook.calls).containsExactly("beforeSave:Locked:changed");
        Application stored = applicationRepository.findById(locked.getId()).orElseThrow();
        assertThat(stored.getDescription()).isEqualTo("changed");
        assertThat(stored.getStatus()).isEqualTo(ApplicationStatus.DECOMMISSIONED);

        // Without it, the row is skipped as before.
        hook.updatesLocked = false;
        hook.calls.clear();
        var skipped = svc.importCsv(file("name,description\nLocked,again\n"), "admin", auth("super_admin"), null);
        assertThat(skipped.getSkipped()).isEqualTo(1);
        assertThat(hook.calls).isEmpty();
    }

    @Test
    void csvAppliedCalledForCreatedAndUpdatedRows() throws IOException {
        app("Existing", ApplicationStatus.PRODUCTION);
        app("Untouched", ApplicationStatus.PRODUCTION);
        var hook = new SweepHook();
        hook.confirm = false;
        var svc = with(rulesFormat(), hook);

        svc.importCsv(file("Rules_Name,Region\nExisting,EMEA\nNew One,APAC\nNever Made,retired\n"),
                "admin", auth("super_admin"), null, false);

        assertThat(hook.applied).containsExactly("Existing:Rules export:true", "New One:Rules export:true");

        var templateHook = new SweepHook();
        templateHook.confirm = false;
        with(null, templateHook).importCsv(file("name\nTemplate Row\n"), "admin", auth("super_admin"), null, false);
        assertThat(templateHook.applied).containsExactly("Template Row:null:true");
    }
}
