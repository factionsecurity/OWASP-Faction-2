package com.faction.clientportal.audit;

import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentType;
import com.faction.clientportal.model.AssessmentWorkflow;
import com.faction.clientportal.model.Campaign;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.ReportTemplate;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.SubOrganization;
import com.faction.clientportal.model.Team;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilityCategory;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.AssessmentTypeRepository;
import com.faction.clientportal.repository.AssessmentWorkflowRepository;
import com.faction.clientportal.repository.CampaignRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.ReportTemplateRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.SubOrganizationRepository;
import com.faction.clientportal.repository.TeamRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityCategoryRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Component;

import java.util.function.Function;

/**
 * Names the records an activity row refers to by id — the assessors on an assessment, a finding's
 * category, the application a finding sits in. Called only when the row is written, after the
 * action; a record that no longer exists is shown by its id. Null in, null out.
 */
@Component
@RequiredArgsConstructor
public class ActivityNames {

    private final UserRepository users;
    private final RoleRepository roles;
    private final TeamRepository teams;
    private final OrganizationRepository organizations;
    private final SubOrganizationRepository subOrganizations;
    private final ApplicationRepository applications;
    private final AssessmentRepository assessments;
    private final AssessmentTypeRepository assessmentTypes;
    private final AssessmentWorkflowRepository workflows;
    private final CampaignRepository campaigns;
    private final VulnerabilityCategoryRepository categories;
    private final ReportTemplateRepository reportTemplates;
    private final VulnerabilityRepository vulnerabilities;

    /** A person's full name, or their username when they have none. */
    public String user(String id) {
        return name(users, id, ActivityNames::personName);
    }

    public String userByUsername(String username) {
        if (username == null) return null;
        return users.findByUsername(username).map(ActivityNames::personName).orElse(username);
    }

    public String role(String id) {
        return name(roles, id, Role::getName);
    }

    public String team(String id) {
        return name(teams, id, Team::getName);
    }

    public String organization(String id) {
        return name(organizations, id, Organization::getName);
    }

    public String subOrganization(String id) {
        return name(subOrganizations, id, SubOrganization::getName);
    }

    public String application(String id) {
        return name(applications, id, Application::getName);
    }

    public String assessment(String id) {
        return name(assessments, id, Assessment::getName);
    }

    public String vulnerability(String id) {
        return name(vulnerabilities, id, Vulnerability::getName);
    }

    /** The name of the application an assessment belongs to. */
    public String applicationOfAssessment(String assessmentId) {
        if (assessmentId == null) return null;
        return assessments.findById(assessmentId).map(assessment -> application(assessment.getApplicationId()))
                .orElse(null);
    }

    public String assessmentType(String id) {
        return name(assessmentTypes, id, AssessmentType::getName);
    }

    public String workflow(String id) {
        return name(workflows, id, AssessmentWorkflow::getName);
    }

    public String campaign(String id) {
        return name(campaigns, id, Campaign::getName);
    }

    public String category(String id) {
        return name(categories, id, VulnerabilityCategory::getName);
    }

    public String reportTemplate(String id) {
        return name(reportTemplates, id, ReportTemplate::getName);
    }

    /** A person on an access list as the log shows them: {@code Alice Smith (Write)}. */
    public static String withAccess(String person, String accessLevel) {
        if (accessLevel == null || accessLevel.isBlank()) return person;
        String level = accessLevel.toLowerCase(java.util.Locale.ROOT);
        return person + " (" + Character.toUpperCase(level.charAt(0)) + level.substring(1) + ")";
    }

    /** {@code <application> / <assessment>}, or whichever of the two can be found. */
    public String applicationAndAssessment(String assessmentId) {
        if (assessmentId == null) return null;
        return assessments.findById(assessmentId)
                .map(assessment -> {
                    String application = application(assessment.getApplicationId());
                    return application == null ? assessment.getName() : application + " / " + assessment.getName();
                })
                .orElse(null);
    }

    /** A person's full name, or their username when they have none. */
    public static String personName(User user) {
        String full = ((user.getFirstName() == null ? "" : user.getFirstName()) + " "
                + (user.getLastName() == null ? "" : user.getLastName())).trim();
        return full.isEmpty() ? user.getUsername() : full;
    }

    private static <E> String name(CrudRepository<E, String> repository, String id, Function<E, String> name) {
        if (id == null || id.isBlank()) return null;
        return repository.findById(id).map(name).orElse(id);
    }
}
