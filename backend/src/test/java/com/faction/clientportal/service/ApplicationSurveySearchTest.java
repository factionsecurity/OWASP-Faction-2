package com.faction.clientportal.service;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.dto.ApplicationDto;
import com.faction.clientportal.dto.GlobalSearchResultDto;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationStatus;
import com.faction.clientportal.model.ApplicationSurvey;
import com.faction.clientportal.model.AssignedUser;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.SurveyFieldType;
import com.faction.clientportal.model.SurveyResponse;
import com.faction.clientportal.model.SurveyStatus;
import com.faction.clientportal.model.SurveyTemplate;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.ApplicationSurveyRepository;
import com.faction.clientportal.repository.AssessmentSurveyRequestRepository;
import com.faction.clientportal.repository.SurveyTemplateRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.security.RequiresPermissionAuthorizationManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Searching survey answers: the Applications list {@code surveyText} filter and the global search group. */
@SpringBootTest
@ActiveProfiles("test")
class ApplicationSurveySearchTest extends TestContainersConfig {

    @Autowired private ApplicationService applicationService;
    @Autowired private ApplicationSurveyService applicationSurveyService;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private ApplicationSurveyRepository surveyRepository;
    @Autowired private AssessmentSurveyRequestRepository requestRepository;
    @Autowired private SurveyTemplateRepository templateRepository;
    @Autowired private UserRepository userRepository;

    private static final PageRequest PAGE = PageRequest.of(0, 20, Sort.by("name"));
    private static final Authentication ADMIN = new UsernamePasswordAuthenticationToken("search-admin", null,
            List.of(new SimpleGrantedAuthority(RequiresPermissionAuthorizationManager.SUPER_ADMIN)));

    private SurveyTemplate activeTemplate;
    private SurveyTemplate retiredTemplate;

    @BeforeEach
    void setUp() {
        requestRepository.deleteAll();
        surveyRepository.deleteAll();
        applicationRepository.deleteAll();
        templateRepository.deleteAll();
        userRepository.findByUsername("survey-owner").ifPresent(userRepository::delete);

        activeTemplate = templateRepository.save(SurveyTemplate.builder().name("Tech Survey").active(true)
                .createdAt(Instant.now()).build());
        retiredTemplate = templateRepository.save(SurveyTemplate.builder().name("Old Survey").active(false)
                .createdAt(Instant.now()).build());
    }

    // ---------- Applications list: surveyText ----------

    @Test
    void surveyText_findsApplicationsByAnswer() {
        Application struts = app("Struts App", ApplicationStatus.PRODUCTION);
        Application spring = app("Spring App", ApplicationStatus.PRODUCTION);
        survey(struts, activeTemplate, Instant.now(), response("Tech stack", "Struts 2.5"));
        survey(spring, activeTemplate, Instant.now(), response("Tech stack", "Spring Boot"));

        assertThat(names(search(null, null, "struts", ADMIN))).containsExactly("Struts App");
        assertThat(names(search(null, null, "  STRUTS ", ADMIN))).containsExactly("Struts App");
        assertThat(names(search(null, null, "   ", ADMIN))).containsExactly("Spring App", "Struts App");
    }

    @Test
    void surveyText_ignoresQuestionText() {
        Application a = app("Question App", ApplicationStatus.PRODUCTION);
        survey(a, activeTemplate, Instant.now(), response("Do you use Struts?", "No"));

        assertThat(search(null, null, "struts", ADMIN).getContent()).isEmpty();
        assertThat(search(null, null, "struts", ADMIN).getTotalElements()).isZero();
    }

    @Test
    void surveyText_includesRetiredTemplates() {
        Application a = app("Legacy App", ApplicationStatus.PRODUCTION);
        survey(a, retiredTemplate, Instant.now(), response("Framework", "Struts 1"));
        Application b = app("Orphan App", ApplicationStatus.PRODUCTION);
        survey(b, null, Instant.now(), response("Framework", "Struts 2"));

        assertThat(names(search(null, null, "struts", ADMIN))).containsExactly("Legacy App", "Orphan App");
    }

    @Test
    void surveyText_escapesLikeWildcards() {
        Application uptime = app("Uptime App", ApplicationStatus.PRODUCTION);
        Application users = app("Users App", ApplicationStatus.PRODUCTION);
        Application underscore = app("Underscore App", ApplicationStatus.PRODUCTION);
        Application plain = app("Plain App", ApplicationStatus.PRODUCTION);
        survey(uptime, activeTemplate, Instant.now(), response("SLA", "100% uptime"));
        survey(users, activeTemplate, Instant.now(), response("SLA", "1000 users"));
        survey(underscore, activeTemplate, Instant.now(), response("Var", "app_id"));
        survey(plain, activeTemplate, Instant.now(), response("Var", "appXid"));

        assertThat(names(search(null, null, "100%", ADMIN))).containsExactly("Uptime App");
        assertThat(names(search(null, null, "app_id", ADMIN))).containsExactly("Underscore App");
    }

    @Test
    void surveyText_scopedUserSeesOnlyOwnedApplications() {
        Application mine = app("Mine App", ApplicationStatus.PRODUCTION);
        Application theirs = app("Theirs App", ApplicationStatus.PRODUCTION);
        Application mineNoMatch = app("Mine Other App", ApplicationStatus.PRODUCTION);
        survey(mine, activeTemplate, Instant.now(), response("Tech", "Struts"));
        survey(theirs, activeTemplate, Instant.now(), response("Tech", "Struts"));
        survey(mineNoMatch, activeTemplate, Instant.now(), response("Tech", "Rails"));

        User owner = userRepository.save(User.builder().username("survey-owner").email("survey-owner@client.com")
                .password("n/a").loginOption(LoginOption.NATIVE).isInternal(false)
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
        for (Application a : List.of(mine, mineNoMatch)) {
            a.setAssignedUsers(List.of(AssignedUser.builder().userId(owner.getId()).displayName("Owner")
                    .email(owner.getEmail()).accessLevel("READ").build()));
            applicationRepository.save(a);
        }
        Authentication scoped = new UsernamePasswordAuthenticationToken("survey-owner", null,
                List.of(new SimpleGrantedAuthority(Permission.APPLICATIONS_READ_OWNED.getPermission())));

        Page<ApplicationDto> result = search(null, null, "struts", scoped);
        assertThat(names(result)).containsExactly("Mine App");
        assertThat(result.getTotalElements()).isEqualTo(1);
        assertThat(names(search(null, null, "nothing-matches", scoped))).isEmpty();
    }

    @Test
    void surveyText_combinesWithSearchAndStatus() {
        Application prodAlpha = app("Alpha Prod", ApplicationStatus.PRODUCTION);
        Application devAlpha = app("Alpha Dev", ApplicationStatus.DEVELOPMENT);
        Application prodBeta = app("Beta Prod", ApplicationStatus.PRODUCTION);
        for (Application a : List.of(prodAlpha, devAlpha, prodBeta)) {
            survey(a, activeTemplate, Instant.now(), response("Tech", "Struts"));
        }

        assertThat(names(search("alpha", List.of(ApplicationStatus.PRODUCTION), "struts", ADMIN)))
                .containsExactly("Alpha Prod");
        assertThat(names(search("alpha", null, "struts", ADMIN))).containsExactly("Alpha Dev", "Alpha Prod");
        assertThat(names(search("alpha", null, "rails", ADMIN))).isEmpty();
    }

    // ---------- global search group ----------

    @Test
    void searchByAnswer_oneItemPerApplication_withSnippetAndRetiredBadge() {
        Application current = app("Current App", ApplicationStatus.PRODUCTION);
        Application legacy = app("Legacy App", ApplicationStatus.PRODUCTION);
        Instant older = Instant.parse("2026-01-01T00:00:00Z");
        Instant newer = Instant.parse("2026-06-01T00:00:00Z");
        // Two matching surveys on one application: the newest-updated one supplies the item.
        survey(current, retiredTemplate, older, response("Old stack", "Struts 1"));
        survey(current, activeTemplate, newer, response("Hosting", "AWS"), response("Tech stack", "<p>Struts 2.5</p>"));
        survey(legacy, retiredTemplate, newer, response("Framework", "Apache Struts"));

        Page<GlobalSearchResultDto.Item> page = applicationSurveyService.searchByAnswer("struts", 5, ADMIN);

        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).extracting(GlobalSearchResultDto.Item::getTitle)
                .containsExactly("Current App", "Legacy App");
        GlobalSearchResultDto.Item first = page.getContent().get(0);
        assertThat(first.getId()).isEqualTo(current.getId());
        assertThat(first.getSubtitle()).isEqualTo("Tech Survey · Tech stack: Struts 2.5");
        assertThat(first.getBadge()).isNull();
        GlobalSearchResultDto.Item second = page.getContent().get(1);
        assertThat(second.getSubtitle()).isEqualTo("Old Survey · Framework: Apache Struts");
        assertThat(second.getBadge()).isEqualTo("Retired");

        assertThat(applicationSurveyService.searchByAnswer("struts", 1, ADMIN).getTotalElements()).isEqualTo(2);
        assertThat(applicationSurveyService.searchByAnswer("struts", 1, ADMIN).getContent()).hasSize(1);
    }

    @Test
    void searchByAnswer_missingTemplateIsRetired() {
        Application a = app("Orphan App", ApplicationStatus.PRODUCTION);
        survey(a, null, Instant.now(), response("Framework", "Struts"));

        GlobalSearchResultDto.Item item = applicationSurveyService.searchByAnswer("struts", 5, ADMIN).getContent().get(0);
        assertThat(item.getBadge()).isEqualTo("Retired");
        assertThat(item.getSubtitle()).isEqualTo("Gone Survey · Framework: Struts");
    }

    @Test
    void snippet_stripsHtmlAndCentresOnMatch() {
        assertThat(ApplicationSurveyService.snippet("<p>We use <b>Struts</b>\n  2.5</p>", "struts"))
                .isEqualTo("We use Struts 2.5");

        String longText = "a".repeat(200) + " STRUTS " + "b".repeat(200);
        String s = ApplicationSurveyService.snippet(longText, "struts");
        assertThat(s).startsWith("…").endsWith("…").contains("STRUTS");
        assertThat(s.length()).isBetween(78, 84);
        int at = s.indexOf("STRUTS");
        // Centred: about as much text on each side of the match.
        assertThat(Math.abs(at - (s.length() - at - "STRUTS".length()))).isLessThanOrEqualTo(4);

        String head = "Struts " + "x".repeat(200);
        assertThat(ApplicationSurveyService.snippet(head, "struts")).startsWith("Struts").endsWith("…");
        String tail = "x".repeat(200) + " Struts";
        assertThat(ApplicationSurveyService.snippet(tail, "struts")).startsWith("…").endsWith("Struts");
    }

    // ---------- helpers ----------

    private Page<ApplicationDto> search(String text, List<ApplicationStatus> statuses, String surveyText,
                                        Authentication auth) {
        return applicationService.searchApplications(text, null, null, statuses, surveyText, PAGE, auth);
    }

    private static List<String> names(Page<ApplicationDto> page) {
        return page.getContent().stream().map(ApplicationDto::getName).toList();
    }

    private Application app(String name, ApplicationStatus status) {
        return applicationRepository.save(Application.builder().name(name)
                .appId("APP-" + name.replace(' ', '-')).status(status).build());
    }

    private void survey(Application app, SurveyTemplate template, Instant updatedAt, SurveyResponse... responses) {
        surveyRepository.save(ApplicationSurvey.builder()
                .applicationId(app.getId())
                .templateId(template == null ? "missing-template-" + app.getId() : template.getId())
                .templateName(template == null ? "Gone Survey" : template.getName())
                .status(SurveyStatus.INCOMPLETE)
                .responses(new ArrayList<>(List.of(responses)))
                .createdAt(updatedAt).updatedAt(updatedAt)
                .build());
    }

    private static int order = 0;

    private static SurveyResponse response(String question, String answer) {
        return SurveyResponse.builder().questionId("q" + (order++)).questionText(question)
                .fieldType(SurveyFieldType.TEXTAREA).answer(answer).order(order).build();
    }
}
